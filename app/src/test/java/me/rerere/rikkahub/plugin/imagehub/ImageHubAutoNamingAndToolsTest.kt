package me.rerere.rikkahub.plugin.imagehub

import android.app.Application
import android.graphics.Bitmap
import androidx.room.Room
import io.pebbletemplates.pebble.PebbleEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.MessageChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageChoice
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.resolveImageHubVisionModel
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.plugin.provider.HubChatImageCandidate
import me.rerere.rikkahub.plugin.provider.HubChatImageResolver
import me.rerere.rikkahub.plugin.provider.PluginHubImages
import me.rerere.rikkahub.testing.HostFileUriShadow
import me.rerere.rikkahub.testing.TestAndroidKeyStore
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.Security
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class, shadows = [HostFileUriShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageHubAutoNamingAndToolsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = AppScope()
    private lateinit var db: AppDatabase
    private lateinit var files: FilesManager
    private lateinit var grants: ImageHubGrantStore
    private lateinit var hub: ImageHubService

    @Before
    fun setup() {
        context.getSharedPreferences("plugin_image_hub_grants", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
        grants = ImageHubGrantStore(context)
        hub = ImageHubService(context, files, db.imageHubDao(), grants)
    }

    @After
    fun teardown() {
        scope.cancel()
        db.close()
    }

    private fun solidPng(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test
    fun visionModelRequiresEnabledOwnerAndEffectiveProvider() {
        val model = Model(modelId = "vision")
        val disabled = ProviderSetting.OpenAI(enabled = false, models = listOf(model))
        val settings = Settings(providers = listOf(disabled), imageHubVisionModelId = model.id)
        assertNull(settings.resolveImageHubVisionModel())
        val override = model.copy(providerOverwrite = ProviderSetting.OpenAI(enabled = false))
        val enabled = ProviderSetting.OpenAI(enabled = true, models = listOf(override))
        assertNull(settings.copy(providers = listOf(enabled)).resolveImageHubVisionModel())
    }

    @Test
    fun missingOrClearedVisionModelDisablesAutoNamingWithoutReusingOcr() {
        val ocr = Model(modelId = "ocr")
        val vision = Model(modelId = "vision")
        val provider = ProviderSetting.OpenAI(enabled = true, models = listOf(ocr, vision))
        val settings = Settings(providers = listOf(provider), ocrModelId = ocr.id, imageHubVisionModelId = null)
        // Clearing/unsetting imageHubVisionModelId turns auto-naming off and never falls back to OCR.
        assertNull(settings.resolveImageHubVisionModel())
        assertEquals(vision, settings.copy(imageHubVisionModelId = vision.id).resolveImageHubVisionModel())
        assertNull(settings.copy(imageHubVisionModelId = Model(modelId = "removed").id).resolveImageHubVisionModel())
        assertNull(
            settings.copy(
                providers = listOf(provider.copy(enabled = false)),
                imageHubVisionModelId = vision.id,
            ).resolveImageHubVisionModel()
        )
    }

    @Test
    fun interruptedRecognitionIsRetryableAndQueuedImagesRespectSwitchChanges() = runBlocking {
        val orphan = hub.publishFromRawBytes(solidPng(0xFFFF0000.toInt()), "orphan.png")
        assertTrue(hub.markNamingPending(orphan.id))
        val workers = SupervisorJob()
        val keyStore = TestAndroidKeyStore.TestProvider()
        Security.addProvider(keyStore)
        startKoin { modules(module { single { PebbleEngine.Builder().build() } }) }
        val client = OkHttpClient.Builder().addInterceptor { error("No network in this test") }.build()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        try {
            val store = SettingsStore(context, scope)
            val model = Model(modelId = "vision")
            val provider = ProviderSetting.OpenAI(models = listOf(model))
            store.update { it.copy(providers = listOf(provider), imageHubVisionModelId = model.id, imageHubAutoNamingEnabled = true) }
            val manager = ProviderManager(client, context)
            manager.registerProvider("openai", object : Provider<ProviderSetting.OpenAI> by manager.getProviderByType(provider) {
                override suspend fun generateText(
                    providerSetting: ProviderSetting.OpenAI, messages: List<UIMessage>, params: TextGenerationParams,
                ): MessageChunk {
                    val call = calls.incrementAndGet()
                    release.await()
                    if (call == 1) throw CancellationException("中断识图")
                    return MessageChunk("test", "vision", listOf(UIMessageChoice(0, null, UIMessage.assistant("海边"), "stop")))
                }
            })
            val namer = ImageHubAutoNamer(hub, store, manager, UsageRecorder(db.usageRecordDao(), scope), CoroutineScope(workers))
            withTimeout(15_000) {
                workers.children.toList().joinAll()
                assertEquals(ImageHubNamingStatus.FAILED, hub.getSharedItem(orphan.id)?.namingStatus)
                assertEquals(0, calls.get())
                val items = (1..3).map { hub.publishFromRawBytes(solidPng(0xFF000000.toInt() + it), "$it.png") }
                items.forEach(namer::enqueueIfNeeded)
                while (calls.get() < 2 || items.any { hub.getSharedItem(it.id)?.namingStatus != ImageHubNamingStatus.PENDING }) {
                    delay(10)
                }
                store.update { it.copy(imageHubVisionModelId = null) }
                release.complete(Unit)
                workers.children.toList().joinAll()
                assertEquals(2, calls.get())
                val statuses = items.map { hub.getSharedItem(it.id)?.namingStatus }
                assertFalse(ImageHubNamingStatus.PENDING in statuses)
                assertEquals(1, statuses.count { it == ImageHubNamingStatus.DONE })
                // Re-selecting a model re-enables manual reanalysis.
                store.update { it.copy(imageHubVisionModelId = model.id) }
                namer.reanalyze(orphan.id)
                workers.children.toList().joinAll()
                assertEquals(3, calls.get())
                assertEquals(ImageHubNamingStatus.DONE, hub.getSharedItem(orphan.id)?.namingStatus)
            }
        } finally {
            workers.cancelAndJoin()
            scope.cancel()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            stopKoin()
            Security.removeProvider(keyStore.name)
        }
    }

    @Test
    fun manualSaveDuringReanalysisWinsOverLateResult() = runBlocking {
        val item = hub.publishFromRawBytes(solidPng(0xFFFF0000.toInt()), "a.png")
        hub.updateMetadata(item.id, "旧名称", "旧描述")
        assertTrue(hub.markNamingPending(item.id, allowUserEdited = true))
        val edited = hub.updateMetadata(item.id, "新名称", "新描述")
        hub.applyAutoNamingResult(item.id, "迟到的名称", "迟到的描述", forceOverwrite = true)
        assertEquals(edited, hub.getSharedItem(item.id))
    }

    @Test
    fun numberingIsPermanentMonotonicAndManualEditsBlockAutoOverwrite() = runBlocking {
        val published = mutableListOf<String>()
        hub.setOnItemPublishedListener { published.add(it.id) }

        val u1 = files.saveUploadFromBytes(solidPng(0xFFFF0000.toInt()), "raw_1.png", "image/png")
        val u2 = files.saveUploadFromBytes(solidPng(0xFF00FF00.toInt()), "raw_2.png", "image/png")
        val u3 = files.saveUploadFromBytes(solidPng(0xFF0000FF.toInt()), "raw_3.png", "image/png")

        val item1 = hub.publishFromManagedFile(u1.id)
        val item2 = hub.publishFromManagedFile(
            u2.id,
            customName = "坐在严槿对面",
            customDescription = "银紫色长发的女孩，穿白色毛衣，坐在窗边喝珍珠奶茶。",
        )
        assertEquals("001", item1.formattedCode)
        assertEquals("002", item2.formattedCode)
        // item2 already had both name & description, so auto-naming must NOT trigger for it.
        assertEquals(listOf(item1.id), published)

        // Manual edit must preserve code and block background auto-naming overwrite.
        val edited = hub.updateMetadata(item1.id, name = "手动命名", description = "手动描述")
        assertEquals("001", edited.formattedCode)
        assertTrue(edited.userEdited)
        val afterAutoAttempt = hub.applyAutoNamingResult(item1.id, "AI 覆盖名", "AI 覆盖描述", forceOverwrite = false)
        assertEquals("手动命名", afterAutoAttempt?.displayName)
        assertEquals("手动描述", afterAutoAttempt?.description)

        // Deleting #002 must not recycle 002 for #003.
        assertTrue(hub.unshare(item2.id))
        val item3 = hub.publishFromManagedFile(u3.id)
        assertEquals("003", item3.formattedCode)

        // Explicit forceOverwrite (user tapping Re-recognize) updates name & description while keeping code 001.
        assertTrue(hub.markNamingPending(item1.id, allowUserEdited = true))
        val forced = hub.applyAutoNamingResult(item1.id, "重新识别的名字", "重新识别的描述", forceOverwrite = true)
        assertEquals("001", forced?.formattedCode)
        assertEquals("重新识别的名字", forced?.displayName)
        assertEquals("重新识别的描述", forced?.description)
    }

    @Test
    fun parseImageHubNamingResponseHandlesJsonFencesAndPlainFallback() {
        val fenced = parseImageHubNamingResponse(
            """```json
            {"name": "坐在严槿对面", "description": "银紫色长发的女孩，穿白色毛衣，坐在窗边喝珍珠奶茶。"}
            ```"""
        )
        assertNotNull(fenced)
        assertEquals("坐在严槿对面", fenced!!.name)
        assertEquals("银紫色长发的女孩，穿白色毛衣，坐在窗边喝珍珠奶茶。", fenced.description)

        val plain = parseImageHubNamingResponse("名称：窗边猫猫\n描述：橘猫趴在阳光洒满的木窗台上打盹。")
        assertNotNull(plain)
        assertEquals("窗边猫猫", plain!!.name)
        assertEquals("橘猫趴在阳光洒满的木窗台上打盹。", plain.description)
    }

    @Test
    fun addRejectsOversizedOrGrowingChatAttachmentsBeforePublishing() = runBlocking {
        val source = File(files.getImagesDir(), "large.png").apply { writeBytes(solidPng(0xFF11AA88.toInt())) }
        var reportedLength = 12_000_001L
        val candidate = HubChatImageCandidate(
            attachmentId = "oversized",
            name = source.name,
            origin = "user",
            file = object : File(source.path) {
                override fun length() = reportedLength
            },
        )
        val tool = PluginHubImages(hub).hostBrowserTool(chatImageResolver = object : HubChatImageResolver {
            override fun listChatImages() = listOf(candidate)
            override fun resolveChatImage(attachmentId: String) = candidate
        })
        suspend fun assertRejected(code: ImageHubErrorCode) {
            val result = tool.execute(buildJsonObject {
                put("action", "add")
                put("attachment_id", candidate.attachmentId)
            }).single() as UIMessagePart.Text
            val error = json.parseToJsonElement(result.text).jsonObject
            assertEquals("false", error["success"]?.jsonPrimitive?.content)
            assertEquals(code.code, error["code"]?.jsonPrimitive?.content)
            assertTrue(hub.listShared().items.isEmpty())
        }
        assertRejected(ImageHubErrorCode.TOO_LARGE)
        reportedLength = source.length() - 1
        assertRejected(ImageHubErrorCode.SOURCE_CHANGED)
    }

    @Test
    fun imageHubToolSupportsListChatAddUpdatePreviewByCodeAndDelete() = runBlocking {
        val chatImgFile = File(files.getImagesDir(), "chat_test.png").apply {
            writeBytes(solidPng(0xFF11AA88.toInt()))
        }
        val candidate = HubChatImageCandidate(
            attachmentId = "attachment_test_1",
            name = "cafe.png",
            origin = "user",
            file = chatImgFile,
        )
        val resolver = object : HubChatImageResolver {
            override fun listChatImages() = listOf(candidate)
            override fun resolveChatImage(attachmentId: String) = candidate.takeIf { it.attachmentId == attachmentId }
        }
        val tool = PluginHubImages(hub).hostBrowserTool(chatImageResolver = resolver)

        // 1. list_chat discovers chat attachment_id.
        val chatList = json.parseToJsonElement(
            (tool.execute(buildJsonObject { put("action", "list_chat") }).single() as UIMessagePart.Text).text
        ).jsonObject
        assertEquals("true", chatList["success"]?.jsonPrimitive?.content)
        assertEquals(
            "attachment_test_1",
            chatList["images"]!!.jsonArray.single().jsonObject["attachment_id"]!!.jsonPrimitive.content,
        )

        // 2. add imports chat image into shared pool with code 001.
        val added = json.parseToJsonElement(
            (tool.execute(buildJsonObject {
                put("action", "add")
                put("attachment_id", "attachment_test_1")
                put("name", "坐在严槿对面")
                put("description", "银紫色长发的女孩，穿白色毛衣，坐在窗边喝珍珠奶茶。")
            }).single() as UIMessagePart.Text).text
        ).jsonObject
        assertEquals("true", added["success"]?.jsonPrimitive?.content)
        val addedItem = added["item"]!!.jsonObject
        assertEquals("001", addedItem["code"]!!.jsonPrimitive.content)
        val hubId = addedItem["hub_image_id"]!!.jsonPrimitive.content

        // 3. list returns compact text summary (no image parts) with code, name, description.
        val listParts = tool.execute(buildJsonObject { put("action", "list") })
        assertEquals(1, listParts.size)
        val listJson = json.parseToJsonElement((listParts.single() as UIMessagePart.Text).text).jsonObject
        val summary = listJson["summary"]!!.jsonPrimitive.content
        assertTrue(summary.contains("编号：001"))
        assertTrue(summary.contains("名称：坐在严槿对面"))
        assertTrue(summary.contains("描述：银紫色长发的女孩，穿白色毛衣，坐在窗边喝珍珠奶茶。"))

        // 4. preview accepts short code "001" and returns image attachment.
        val previewParts = tool.execute(buildJsonObject { put("action", "preview"); put("code", "001") })
        assertEquals(2, previewParts.size)
        assertTrue(previewParts[1] is UIMessagePart.Image)

        // 5. update modifies name/description without changing code.
        val updated = json.parseToJsonElement(
            (tool.execute(buildJsonObject {
                put("action", "update")
                put("code", "001")
                put("name", "奶茶午后")
            }).single() as UIMessagePart.Text).text
        ).jsonObject
        assertEquals("true", updated["success"]?.jsonPrimitive?.content)
        assertEquals("001", updated["item"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals("奶茶午后", updated["item"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        // 6. delete removes the shared image cleanly.
        val deleted = json.parseToJsonElement(
            (tool.execute(buildJsonObject { put("action", "delete"); put("code", "001") }).single() as UIMessagePart.Text).text
        ).jsonObject
        assertEquals("true", deleted["success"]?.jsonPrimitive?.content)
        assertEquals(hubId, deleted["deleted_hub_image_id"]!!.jsonPrimitive.content)
        assertNull(hub.getSharedItem(hubId))
        assertFalse(chatImgFile.exists().not()) // Original chat file untouched!
    }
}
