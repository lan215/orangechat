/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.plugin.imagehub

import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.resolveImageHubVisionModel
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "ImageHubAutoNamer"
private const val INTERRUPTED_NAMING = "上次识图已中断，请按需重试"

private const val IMAGE_HUB_NAMING_SYSTEM_PROMPT = """你是一个严谨的图片图库整理助手。请根据用户发来的图片，输出简洁准确的中文名称与画面描述，方便以后快速翻找。
请严格仅输出一个 JSON 对象，不要附加 markdown 代码块或其他说明：
{"name":"4到12字的直观中文短名（不含文件扩展名）","description":"20到60字的简洁客观中文画面描述，概括人物/主体特征、衣着或物品、场景与动作"}"""

internal data class ParsedHubImageMetadata(
    val name: String,
    val description: String,
)

internal fun parseImageHubNamingResponse(rawText: String): ParsedHubImageMetadata? {
    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return null

    // Strip optional ```json ... ``` fences.
    val unfenced = trimmed
        .removePrefix("```json")
        .removePrefix("```JSON")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()

    val jsonSlice = run {
        val start = unfenced.indexOf('{')
        val end = unfenced.lastIndexOf('}')
        if (start >= 0 && end > start) unfenced.substring(start, end + 1) else unfenced
    }

    val fromJson = runCatching {
        val obj = Json { isLenient = true; ignoreUnknownKeys = true }
            .parseToJsonElement(jsonSlice) as? JsonObject ?: return@runCatching null
        val name = (obj["name"] ?: obj["title"] ?: obj["名称"])
            ?.jsonPrimitive?.contentOrNull?.cleanHubText(maxLen = 32).orEmpty()
        val desc = (obj["description"] ?: obj["desc"] ?: obj["summary"] ?: obj["描述"])
            ?.jsonPrimitive?.contentOrNull?.cleanHubText(maxLen = 160).orEmpty()
        if (name.isNotBlank() || desc.isNotBlank()) {
            ParsedHubImageMetadata(
                name = name.ifBlank { desc.take(12) },
                description = desc,
            )
        } else null
    }.getOrNull()
    if (fromJson != null) return fromJson

    // Fallback: extract "名称：..." / "描述：..." lines or first two lines.
    val lines = unfenced.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.isEmpty()) return null
    val nameLine = lines.firstOrNull { it.startsWith("名称") || it.startsWith("名字") }
        ?.substringAfter('：')?.substringAfter(':')?.cleanHubText(maxLen = 32)
    val descLine = lines.firstOrNull { it.startsWith("描述") || it.startsWith("简介") }
        ?.substringAfter('：')?.substringAfter(':')?.cleanHubText(maxLen = 160)
    if (!nameLine.isNullOrBlank() || !descLine.isNullOrBlank()) {
        val resolvedDesc = descLine.orEmpty()
        return ParsedHubImageMetadata(
            name = nameLine?.ifBlank { resolvedDesc.take(12) } ?: resolvedDesc.take(12),
            description = resolvedDesc,
        )
    }

    val first = lines.first().cleanHubText(maxLen = 32)
    val rest = lines.drop(1).joinToString(" ").cleanHubText(maxLen = 160)
    return if (first.isNotBlank()) {
        ParsedHubImageMetadata(
            name = first.take(16),
            description = rest.ifBlank { first },
        )
    } else null
}

private fun String.cleanHubText(maxLen: Int): String = this
    .replace(Regex("[\\r\\n]+"), " ")
    .trim()
    .trim('"', '“', '”', '「', '」', '\'')
    .trim()
    .take(maxLen)

/**
 * 共享图池后台自动识图起名服务：
 * - 仅处理共享图池图片，绝不扫描普通聊天图片；
 * - 已有完整名称与描述、或用户手动编辑过的图片绝不重复识图或覆盖；
 * - 后台有界并发执行，不影响图片入库与正常聊天；
 * - 默认复用 OCR 模型，也支持单独配置或关闭自动识图。
 */
class ImageHubAutoNamer(
    private val imageHubService: ImageHubService,
    private val settingsStore: SettingsStore,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val appScope: CoroutineScope,
) {
    private val semaphore = Semaphore(2)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    // Only work from the previous process can be pending until this singleton starts accepting jobs.
    private val recovery = appScope.launch(Dispatchers.IO) {
        imageHubService.recoverInterruptedNaming(INTERRUPTED_NAMING)
    }

    private fun Settings.namingTarget(): Pair<Model, ProviderSetting>? {
        val model = resolveImageHubVisionModel()?.first ?: return null
        val provider = model.findProvider(providers) ?: return null
        return model to provider.copyProvider(models = emptyList())
    }

    /** 新图进入共享图池时调用：仅在开启自动识图且缺少资料时排队。 */
    fun enqueueIfNeeded(item: ImageHubItem) {
        if (!item.isAvailable) return
        if (item.userEdited || item.namingStatus == ImageHubNamingStatus.MANUAL) return
        if (item.namingStatus == ImageHubNamingStatus.DONE && item.description.isNotBlank()) return
        launchRecognition(hubImageId = item.id, manualTrigger = false)
    }

    /** 用户手动点击“重新识图 / 重试识图”时调用：忽略自动识图总开关并允许覆盖旧名称和描述。 */
    fun reanalyze(hubImageId: String) {
        launchRecognition(hubImageId = hubImageId, manualTrigger = true)
    }

    private fun launchRecognition(
        hubImageId: String,
        manualTrigger: Boolean,
    ) {
        if (!inFlight.add(hubImageId)) return
        appScope.launch(Dispatchers.IO) {
            try {
                recovery.join()
                val current = imageHubService.getSharedItem(hubImageId) ?: return@launch
                if (!current.isAvailable) return@launch
                val settings = settingsStore.settingsFlowRaw.first()
                if (!manualTrigger && !settings.imageHubAutoNamingEnabled) return@launch
                val target = settings.namingTarget()
                if (target == null && !manualTrigger && settings.imageHubVisionModelId == null) return@launch
                if (!imageHubService.markNamingPending(hubImageId, manualTrigger, current.updatedAt)) return@launch
                if (target == null) {
                    imageHubService.markNamingFailed(hubImageId, "识图模型或服务商不可用，请检查模型设置")
                    return@launch
                }

                semaphore.withPermit {
                    val thumbFile = imageHubService.thumbnailFile(hubImageId, maxEdge = 768)
                    val latest = imageHubService.getSharedItem(hubImageId) ?: return@withPermit
                    if (latest.namingStatus != ImageHubNamingStatus.PENDING) return@withPermit
                    // Check both committed settings and a switch change still being saved.
                    val saved = settingsStore.settingsFlowRaw.first()
                    val live = settingsStore.settingsFlow.value.takeUnless { it.init } ?: saved
                    if ((!manualTrigger && (!saved.imageHubAutoNamingEnabled || !live.imageHubAutoNamingEnabled)) ||
                        saved.namingTarget() != target || live.namingTarget() != target
                    ) {
                        imageHubService.markNamingFailed(hubImageId, "识图设置已更改，未发送图片，请按需重试")
                        return@withPermit
                    }
                    currentCoroutineContext().ensureActive()
                    val (model, providerSetting) = target
                    val provider = usageRecorder.wrap(
                        providerManager.getProviderByType(providerSetting),
                        UsageTag(UsageSource.OCR),
                    )
                    val response = provider.generateText(
                        providerSetting = providerSetting,
                        messages = listOf(
                            UIMessage.system(IMAGE_HUB_NAMING_SYSTEM_PROMPT),
                            UIMessage(
                                role = MessageRole.USER,
                                parts = listOf(
                                    UIMessagePart.Image(thumbFile.toUri().toString()),
                                    UIMessagePart.Text("请为这张图片起一个简短直观的中文名，并写一句简短描述。"),
                                ),
                            ),
                        ),
                        params = TextGenerationParams(
                            model = model.copy(
                                inputModalities = (model.inputModalities + Modality.IMAGE).distinct(),
                            ),
                            customHeaders = model.customHeaders,
                            customBody = model.customBodies,
                        ),
                    )
                    val rawContent = response.choices.firstOrNull()?.message?.toText().orEmpty()
                    val parsed = parseImageHubNamingResponse(rawContent)
                        ?: error("识图模型返回内容无法解析")
                    imageHubService.applyAutoNamingResult(
                        hubImageId = hubImageId,
                        generatedName = parsed.name,
                        generatedDescription = parsed.description,
                        forceOverwrite = manualTrigger,
                    )
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    runCatching { imageHubService.markNamingFailed(hubImageId, INTERRUPTED_NAMING) }
                }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Auto-naming failed for $hubImageId", e)
                val msg = e.message?.takeIf { it.isNotBlank() }?.take(120) ?: "识图请求失败，请稍后重试"
                runCatching { imageHubService.markNamingFailed(hubImageId, msg) }
            } finally {
                inFlight.remove(hubImageId)
            }
        }
    }
}
