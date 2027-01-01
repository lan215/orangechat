/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.plugin.provider

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.GENERATED_IMAGE_EXTENSIONS
import me.rerere.rikkahub.plugin.imagehub.ImageHubErrorCode
import me.rerere.rikkahub.plugin.imagehub.ImageHubException
import me.rerere.rikkahub.plugin.imagehub.ImageHubGrant
import me.rerere.rikkahub.plugin.imagehub.ImageHubItem
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.plugin.imagehub.ImageHubSourceType
import me.rerere.rikkahub.plugin.imagehub.ResolvedHubImage
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginToolParameter
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

internal data class HubChatImageCandidate(
    val attachmentId: String,
    val name: String,
    val origin: String,
    val toolName: String? = null,
    val file: File,
)

internal interface HubChatImageResolver {
    fun listChatImages(): List<HubChatImageCandidate>
    fun resolveChatImage(attachmentId: String): HubChatImageCandidate?
}

internal class BranchHubChatImageResolver(
    private val chatImages: PluginChatImages,
    private val conversationId: String?,
    private val messages: List<UIMessage>,
    private val turnImageScope: TurnImageScope?,
) : HubChatImageResolver {
    private val allowedRoots by lazy { chatImages.attachmentRootDirs() }

    private fun validLocalFile(pathOrUri: String?): File? {
        val canonicalPath = pathOrUri?.let {
            if (it.startsWith("file:")) TurnImageScope.canonicalFilePath(it)
            else runCatching { File(it).canonicalPath }.getOrNull()
        } ?: return null
        val file = runCatching { File(canonicalPath).canonicalFile }.getOrNull() ?: return null
        if (!file.isFile || file.length() <= 0L) return null
        if (file.extension.lowercase() !in GENERATED_IMAGE_EXTENSIONS) return null
        if (allowedRoots.none { root -> file.path.startsWith(root.path + File.separator) }) return null
        return file
    }

    override fun listChatImages(): List<HubChatImageCandidate> {
        val out = linkedMapOf<String, HubChatImageCandidate>()
        if (!conversationId.isNullOrBlank()) {
            val snapshot = turnImageScope?.baseMessages ?: messages
            chatImages.gallerySources(snapshot, conversationId).forEach { source ->
                val file = validLocalFile(source.uri) ?: return@forEach
                out[source.id] = HubChatImageCandidate(
                    attachmentId = source.id,
                    name = source.name,
                    origin = source.origin,
                    toolName = source.toolName,
                    file = file,
                )
            }
        }
        turnImageScope?.snapshotDynamicEntries()?.forEach { entry ->
            val file = validLocalFile(entry.canonicalPath) ?: return@forEach
            out[entry.id] = HubChatImageCandidate(
                attachmentId = entry.id,
                name = entry.name,
                origin = "tool",
                toolName = entry.toolName,
                file = file,
            )
        }
        return out.values.toList()
    }

    override fun resolveChatImage(attachmentId: String): HubChatImageCandidate? {
        val id = attachmentId.trim()
        if (id.isEmpty()) return null
        turnImageScope?.resolveDynamicEntryById(id)?.let { entry ->
            val file = validLocalFile(entry.canonicalPath) ?: return null
            return HubChatImageCandidate(
                attachmentId = entry.id,
                name = entry.name,
                origin = "tool",
                toolName = entry.toolName,
                file = file,
            )
        }
        return listChatImages().firstOrNull { it.attachmentId == id }
    }
}

/**
 * Host-managed ImageHub tool (`image_hub`) and `hub_image_*` tool parameter resolver.
 * Strictly isolated from `chat_images` / `attachment_id` and plugin-private `image_id`.
 */
internal class PluginHubImages(
    private val imageHubService: ImageHubService,
) {
    data class EncodedHubPayload(
        val base64: String,
        val mime: String,
        val width: Int,
        val height: Int,
        val originalSha256: String,
        val sha256: String,
        val item: ImageHubItem,
    )

    fun isAuthorizedForRead(plugin: PluginInfo): Boolean =
        ImageHubGrant.READ.permission in plugin.manifest.permissions &&
            imageHubService.hasGrant(plugin.manifest.id, ImageHubGrant.READ)

    fun browserTool(
        chatImageResolver: HubChatImageResolver? = null,
        authorizedPluginsProvider: () -> List<PluginInfo>,
    ): Tool = buildBrowserTool(
        allowHostAccess = false,
        authorizedPluginsProvider = authorizedPluginsProvider,
        chatImageResolver = chatImageResolver,
    )

    fun hostBrowserTool(
        chatImageResolver: HubChatImageResolver? = null,
    ): Tool = buildBrowserTool(
        allowHostAccess = true,
        authorizedPluginsProvider = { emptyList() },
        chatImageResolver = chatImageResolver,
    )

    private fun buildBrowserTool(
        allowHostAccess: Boolean,
        authorizedPluginsProvider: () -> List<PluginInfo>,
        chatImageResolver: HubChatImageResolver?,
    ): Tool = Tool(
        name = "image_hub",
        description = if (!allowHostAccess) {
            "浏览共享图池。action=list 列出共享图片，action=preview 用 hub_image_id 或 code 预览图片。"
        } else "管理与浏览共享图池（跨窗口共享图片库）。" +
            "action=list 默认只返回编号（如 001）、名称和简短描述，支持分页与关键词 query 搜索；" +
            "需要看具体画面时再用 action=preview 传 hub_image_id 或 code 打开 640px 预览图；" +
            "action=list_chat 列出当前对话分支可加入图池的图片 attachment_id；" +
            "action=add 将当前对话图片（attachment_id）加入共享图池，可选附带 name/description；" +
            "action=update 修改指定图片的名称或描述（不改变编号）；" +
            "action=delete 从共享图池移出或删除指定图片。严禁猜测或回退到最近一张。",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        putJsonArray("enum") {
                            add("list")
                            add("preview")
                            if (allowHostAccess) {
                                add("list_chat")
                                add("add")
                                add("update")
                                add("delete")
                            }
                        }
                    }
                    putJsonObject("hub_image_id") {
                        put("type", "string")
                        put("description", "共享图片的编号（hub_... 或短编号如 001），preview/update/delete 时使用。")
                    }
                    putJsonObject("code") {
                        put("type", "string")
                        put("description", "可选短编号（如 001），可替代 hub_image_id。")
                    }
                    putJsonObject("attachment_id") {
                        put("type", "string")
                        put("description", "当前对话分支的图片编号（来自 list_chat、chat_images 或本轮生图回执），action=add 时必传。")
                    }
                    putJsonObject("name") {
                        put("type", "string")
                        put("description", "图片名称（action=add 可选，action=update 可传）。")
                    }
                    putJsonObject("description") {
                        put("type", "string")
                        put("description", "图片简短描述（action=add 可选，action=update 可传）。")
                    }
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "可选关键词筛选（action=list 时按编号、名称、描述模糊搜索）。")
                    }
                    putJsonObject("cursor") {
                        put("type", "string")
                        put("description", "上一页返回的 next_cursor。")
                    }
                    putJsonObject("limit") {
                        put("type", "integer")
                        put("description", "每页条数，1..50，默认 20。")
                    }
                    putJsonObject("source_type") {
                        put("type", "string")
                        put("description", "可选来源筛选：upload / generated / plugin_asset。")
                    }
                    putJsonObject("storage_mode") {
                        put("type", "string")
                        put("description", "可选存储模式筛选：ref / copy。")
                    }
                    putJsonObject("producer_id") {
                        put("type", "string")
                        put("description", "可选来源插件 ID 筛选。")
                    }
                },
                required = listOf("action"),
            )
        },
        execute = { params -> browse(params, authorizedPluginsProvider, allowHostAccess, chatImageResolver) },
    )

    internal suspend fun browse(
        params: JsonElement,
        authorizedPluginsProvider: () -> List<PluginInfo>,
        allowHostAccess: Boolean = false,
        chatImageResolver: HubChatImageResolver? = null,
    ): List<UIMessagePart> = withContext(Dispatchers.IO) {
        try {
            val callerPluginId: String? = if (allowHostAccess) {
                null
            } else {
                val authorized = authorizedPluginsProvider().firstOrNull { isAuthorizedForRead(it) }
                    ?: throw ImageHubException(
                        ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                        "No enabled plugin currently holds imagehub.read grant.",
                    )
                authorized.manifest.id
            }
            val p = params as? JsonObject ?: throw ImageHubException(
                ImageHubErrorCode.UNSUPPORTED,
                "Tool parameters must be an object",
            )
            val action = (p["action"] as? JsonPrimitive)?.contentOrNull
            if (!allowHostAccess && action != "list" && action != "preview") {
                throw ImageHubException(ImageHubErrorCode.NOT_FOUND_OR_DENIED, "imagehub.read 仅允许列出和预览共享图片。")
            }
            when (action) {
                "list" -> {
                    val cursor = (p["cursor"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    val limit = ((p["limit"] as? JsonPrimitive)?.intOrNull ?: 20).coerceIn(1, 50)
                    val sourceType = (p["source_type"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    val storageMode = (p["storage_mode"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    val producerId = (p["producer_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    val query = (p["query"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    val page = imageHubService.listShared(
                        callerPluginId = callerPluginId,
                        cursor = cursor,
                        limit = limit,
                        sourceType = sourceType,
                        storageMode = storageMode,
                        producerId = producerId,
                        query = query,
                    )
                    val summary = if (page.items.isEmpty()) {
                        "共享图池暂无符合条件的图片。"
                    } else {
                        page.items.joinToString("\n\n") { formatItemSummary(it) }
                    }
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("summary", summary)
                                put("items", JsonArray(page.items.map { itemToJson(it) }))
                                if (page.nextCursor != null) {
                                    put("next_cursor", page.nextCursor)
                                }
                            }.toString()
                        )
                    )
                }

                "preview" -> {
                    val selector = extractTargetSelector(p)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "preview requires hub_image_id or code",
                        )
                    val target = imageHubService.resolveSharedByIdOrCode(selector)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "Shared image not found: $selector",
                        )
                    val resolved = imageHubService.resolveOriginal(
                        hubImageId = target.id,
                        callerPluginId = callerPluginId,
                    )
                    val thumbFile = imageHubService.thumbnailForResolved(resolved, maxEdge = 640)
                    val previewBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(thumbFile.absolutePath, previewBounds)
                    val previewWidth = previewBounds.outWidth.coerceAtLeast(1)
                    val previewHeight = previewBounds.outHeight.coerceAtLeast(1)
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("code", resolved.item.formattedCode)
                                put("hub_image_id", resolved.item.id)
                                put("name", resolved.item.displayName)
                                put("display_name", resolved.item.displayName)
                                put("description", resolved.item.description)
                                put("naming_status", resolved.item.namingStatus)
                                put("source_type", resolved.item.sourceType)
                                if (resolved.item.producerId.isNotBlank()) {
                                    put("producer_id", resolved.item.producerId)
                                }
                                put("storage_mode", resolved.item.storageMode)
                                put("width", resolved.width)
                                put("height", resolved.height)
                                put("mime", resolved.mimeType)
                                put("original_sha256", resolved.sha256)
                                put("preview_width", previewWidth)
                                put("preview_height", previewHeight)
                            }.toString()
                        ),
                        UIMessagePart.Image(thumbFile.toUri().toString()),
                    )
                }

                "list_chat" -> {
                    val resolver = chatImageResolver ?: throw ImageHubException(
                        ImageHubErrorCode.UNSUPPORTED,
                        "Current chat context is unavailable for listing chat images.",
                    )
                    val candidates = resolver.listChatImages()
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("images", buildJsonArray {
                                    candidates.forEach { item ->
                                        add(buildJsonObject {
                                            put("attachment_id", item.attachmentId)
                                            put("name", item.name)
                                            put("origin", item.origin)
                                            item.toolName?.takeIf { it.isNotBlank() }?.let { put("tool_name", it) }
                                        })
                                    }
                                })
                            }.toString()
                        )
                    )
                }

                "add" -> {
                    val resolver = chatImageResolver ?: throw ImageHubException(
                        ImageHubErrorCode.UNSUPPORTED,
                        "Current chat context is unavailable for adding images.",
                    )
                    val attachmentId = (p["attachment_id"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "add requires attachment_id (discover with action=list_chat or chat_images).",
                        )
                    val candidate = resolver.resolveChatImage(attachmentId)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "Chat image attachment_id not found in current branch: $attachmentId",
                        )
                    val customName = (p["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val customDesc = (p["description"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val bytes = imageHubService.readChatAttachment(candidate.file)
                    val sourceType = if (candidate.origin == "tool") ImageHubSourceType.GENERATED else ImageHubSourceType.UPLOAD
                    val created = imageHubService.publishFromRawBytes(
                        bytes = bytes,
                        displayName = candidate.name,
                        sourceType = sourceType,
                        sourceRef = "chat:${candidate.attachmentId}",
                        customName = customName,
                        customDescription = customDesc,
                    )
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("item", itemToJson(created))
                                put("summary", formatItemSummary(created))
                            }.toString()
                        )
                    )
                }

                "update" -> {
                    val selector = extractTargetSelector(p)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "update requires hub_image_id or code",
                        )
                    val target = imageHubService.resolveSharedByIdOrCode(selector)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "Shared image not found: $selector",
                        )
                    val name = (p["name"] as? JsonPrimitive)?.contentOrNull
                    val description = (p["description"] as? JsonPrimitive)?.contentOrNull
                    if (name == null && description == null) {
                        throw ImageHubException(
                            ImageHubErrorCode.UNSUPPORTED,
                            "update requires at least name or description",
                        )
                    }
                    val updated = imageHubService.updateMetadata(
                        hubImageId = target.id,
                        name = name,
                        description = description,
                        markUserEdited = true,
                    )
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("item", itemToJson(updated))
                                put("summary", formatItemSummary(updated))
                            }.toString()
                        )
                    )
                }

                "delete" -> {
                    val selector = extractTargetSelector(p)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "delete requires hub_image_id or code",
                        )
                    val target = imageHubService.resolveSharedByIdOrCode(selector)
                        ?: throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "Shared image not found: $selector",
                        )
                    val (removed, mode) = imageHubService.removeSharedItem(target.id)
                    if (!removed) {
                        throw ImageHubException(
                            ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                            "Could not remove shared image: ${target.id}",
                        )
                    }
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("success", true)
                                put("deleted_hub_image_id", target.id)
                                put("code", target.formattedCode)
                                put("storage_mode", mode ?: target.storageMode)
                                put("action_taken", if (target.isRef) "unshared" else "removed_copy")
                            }.toString()
                        )
                    )
                }

                else -> throw ImageHubException(
                    ImageHubErrorCode.UNSUPPORTED,
                    "action must be list, preview, list_chat, add, update, or delete",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImageHubException) {
            listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("success", false)
                        put("code", e.errorCode.code)
                        put("error", e.message ?: e.errorCode.code)
                    }.toString()
                )
            )
        } catch (e: Exception) {
            listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("success", false)
                        put("code", ImageHubErrorCode.NOT_FOUND_OR_DENIED.code)
                        put("error", e.message ?: "Cannot access shared image hub")
                    }.toString()
                )
            )
        }
    }

    private fun extractTargetSelector(p: JsonObject): String? {
        val byId = (p["hub_image_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        if (byId != null) return byId
        val byCode = (p["code"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return byCode
    }

    private fun formatItemSummary(item: ImageHubItem): String = buildString {
        if (item.formattedCode.isNotEmpty()) {
            append("编号：").append(item.formattedCode).append('\n')
        }
        append("名称：").append(item.displayName)
        if (item.description.isNotBlank()) {
            append('\n').append("描述：").append(item.description)
        }
    }

    internal suspend fun resolveToolParameters(
        pluginId: String,
        permissions: List<String>,
        parameters: List<PluginToolParameter>,
        params: JsonElement,
        onImageResolved: ((JsonObject) -> Unit)? = null,
    ): JsonObject = withContext(Dispatchers.IO) {
        val supplied = params as? JsonObject ?: throw ImageHubException(
            ImageHubErrorCode.UNSUPPORTED,
            "Tool parameters must be an object",
        )
        val hostParameters = parameters.filter { it.source in HUB_IMAGE_SOURCES }
        hostParameters.forEach { parameter ->
            require(parameter.name != "hub_image_id" && parameter.name != "attachment_id") {
                "${parameter.name} is reserved for host image selection"
            }
            val expectedType = when (parameter.source) {
                "hub_image_base64", "hub_image_mime" -> "string"
                "hub_images_list" -> "array"
                else -> error("Unsupported hub parameter source: ${parameter.source}")
            }
            require(parameter.type == expectedType) {
                "Host parameter ${parameter.name} must have type $expectedType"
            }
        }
        if (ImageHubGrant.READ.permission !in permissions ||
            !imageHubService.hasGrant(pluginId, ImageHubGrant.READ)
        ) {
            throw ImageHubException(
                ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                "Shared image parameters require imagehub.read permission and host grant",
            )
        }

        val selector = supplied["hub_image_id"]
        if (selector != null && selector != JsonNull && !(selector is JsonPrimitive && selector.isString)) {
            throw ImageHubException(ImageHubErrorCode.UNSUPPORTED, "hub_image_id must be a string")
        }
        val rawSelector = (selector as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        var encodedPayload: EncodedHubPayload? = null
        val values = hostParameters.associate { parameter ->
            parameter.name to when (parameter.source) {
                "hub_images_list" -> {
                    val page = imageHubService.listShared(callerPluginId = pluginId, limit = 30)
                    JsonArray(page.items.map { itemToJson(it) })
                }

                else -> {
                    val targetSelector = rawSelector ?: throw ImageHubException(
                        ImageHubErrorCode.NOT_FOUND_OR_DENIED,
                        "hub_image_id is required. Use image_hub to list/preview shared images first.",
                    )
                    val resolvedTargetId = imageHubService.resolveSharedByIdOrCode(targetSelector)?.id ?: targetSelector
                    val resolved = encodedPayload ?: encodePayload(
                        imageHubService.resolveOriginal(hubImageId = resolvedTargetId, callerPluginId = pluginId)
                    ).also { encodedPayload = it }
                    JsonPrimitive(if (parameter.source == "hub_image_base64") resolved.base64 else resolved.mime)
                }
            }
        }

        encodedPayload?.let { payload ->
            onImageResolved?.invoke(
                buildJsonObject {
                    put("code", payload.item.formattedCode)
                    put("hub_image_id", payload.item.id)
                    put("name", payload.item.displayName)
                    put("display_name", payload.item.displayName)
                    put("description", payload.item.description)
                    put("source_type", payload.item.sourceType)
                    if (payload.item.producerId.isNotBlank()) {
                        put("producer_id", payload.item.producerId)
                    }
                    put("storage_mode", payload.item.storageMode)
                    put("width", payload.width)
                    put("height", payload.height)
                    put("mime", payload.mime)
                    put("original_sha256", payload.originalSha256)
                    put("sha256", payload.sha256)
                }
            )
        }

        // Model-supplied values cannot override host-owned fields.
        JsonObject(supplied + values)
    }

    private fun encodePayload(resolved: ResolvedHubImage): EncodedHubPayload {
        val longest = maxOf(resolved.width, resolved.height)
        // Plugin image inputs expect a still. Keep the original GIF in chat and the hub.
        if (resolved.mimeType != "image/gif" && longest <= 1600 && resolved.bytes.size <= 4_000_000) {
            return EncodedHubPayload(
                base64 = Base64.encodeToString(resolved.bytes, Base64.NO_WRAP),
                mime = resolved.mimeType,
                width = resolved.width,
                height = resolved.height,
                originalSha256 = resolved.sha256,
                sha256 = resolved.sha256,
                item = resolved.item,
            )
        }
        val scale = minOf(1f, 1600f / longest)
        val width = (resolved.width * scale).toInt().coerceAtLeast(1)
        val height = (resolved.height * scale).toInt().coerceAtLeast(1)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (longest / (inSampleSize * 2) >= 1600) {
                inSampleSize *= 2
            }
        }
        val decoded = BitmapFactory.decodeByteArray(resolved.bytes, 0, resolved.bytes.size, options)
            ?: throw ImageHubException(ImageHubErrorCode.INVALID_IMAGE, "Image decode failed")
        var scaled = decoded
        return try {
            if (decoded.width != width || decoded.height != height) {
                scaled = Bitmap.createScaledBitmap(decoded, width, height, true)
            }
            val keepPng = resolved.mimeType == "image/gif" || (resolved.mimeType == "image/png" && scaled.hasAlpha())
            val out = ByteArrayOutputStream()
            check(
                scaled.compress(
                    if (keepPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    if (keepPng) 100 else 85,
                    out,
                )
            )
            val encodedBytes = out.toByteArray()
            EncodedHubPayload(
                base64 = Base64.encodeToString(encodedBytes, Base64.NO_WRAP),
                mime = if (keepPng) "image/png" else "image/jpeg",
                width = width,
                height = height,
                originalSha256 = resolved.sha256,
                sha256 = sha256(encodedBytes),
                item = resolved.item,
            )
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    private fun itemToJson(item: ImageHubItem): JsonObject = buildJsonObject {
        put("code", item.formattedCode)
        put("hub_image_id", item.id)
        put("name", item.displayName)
        put("display_name", item.displayName)
        put("description", item.description)
        put("naming_status", item.namingStatus)
        put("source_type", item.sourceType)
        if (item.producerId.isNotBlank()) {
            put("producer_id", item.producerId)
        }
        put("storage_mode", item.storageMode)
        put("mime", item.mimeType)
        put("width", item.width)
        put("height", item.height)
        put("byte_size", item.byteSize)
        put("state", item.effectiveState)
        put("available", item.isAvailable)
        put("created_at", item.createdAt)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
