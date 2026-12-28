package me.rerere.rikkahub.plugin.imagehub

import android.app.Application
import android.graphics.Bitmap
import androidx.room.Room
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.plugin.provider.HubChatImageCandidate
import me.rerere.rikkahub.plugin.provider.HubChatImageResolver
import me.rerere.rikkahub.plugin.provider.PluginHubImages
import me.rerere.rikkahub.testing.HostFileUriShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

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
