package me.rerere.rikkahub.plugin.provider

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import androidx.room.Room
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.util.GifContactSheet
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.encodeBase64
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.plugin.data.PluginDataStore
import me.rerere.rikkahub.plugin.imagehub.ImageHubGrant
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.plugin.model.PluginToolParameter
import me.rerere.rikkahub.testing.HostFileUriShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GifContactSheetTest {
    private fun gif() = Base64.decode("R0lGODlhBAAEAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAABAAEAAAICQABCBxIsCCAgAAh+QQBCgABACwAAAAABAAEAIEAAP8AAAAAAAAAAAAICQABCBxIsCCAgAA7", Base64.DEFAULT)

    // Robolectric 4.16.1 has no Movie shadow/native binding. Frame sampling is
    // asserted in PluginImageResultsTest on Android; here exercise its still fallback.
    @Test fun `GIF still fallback and upload produce bounded PNG`() {
        val sheet = GifContactSheet.render(gif())
        val bitmap = BitmapFactory.decodeByteArray(sheet.png, 0, sheet.png.size)
        try {
            assertEquals(Color.RED, bitmap.getPixel(1, 1))
            assertTrue(bitmap.width <= 728 && bitmap.height <= 728)
        } finally { bitmap.recycle() }
        val file = File.createTempFile("gif-upload", ".gif")
        try {
            file.writeBytes(gif())
            val encoded = UIMessagePart.Image(file.toURI().toString()).encodeBase64().getOrThrow()
            assertEquals("image/png", encoded.mimeType)
            assertTrue(encoded.base64.startsWith("data:image/png;base64,"))
            val direct = UIMessagePart.Image(file.toURI().toString()).encodeBase64(allowDirectGif = true).getOrThrow()
            assertEquals("image/gif", direct.mimeType)
            assertTrue(direct.base64.startsWith("data:image/gif;base64,"))
        } finally { file.delete() }
    }

    @Test fun `oversized logical screen rejected before native decode and never falls back to raw GIF`() {
        val oversized = gif().apply { this[6] = 0xff.toByte(); this[7] = 0x7f; this[8] = 0xff.toByte(); this[9] = 0x7f }
        assertThrows(IllegalArgumentException::class.java) { GifContactSheet.render(oversized) }
        assertThrows(IllegalArgumentException::class.java) { GifContactSheet.render(ByteArray(GifContactSheet.MAX_INPUT_BYTES + 1)) }
        val file = File.createTempFile("gif-oversized", ".gif")
        try {
            file.writeBytes(oversized)
            assertTrue(UIMessagePart.Image(file.toURI().toString()).encodeBase64().isFailure)
            assertTrue(UIMessagePart.Image(file.toURI().toString()).encodeBase64(allowDirectGif = true).isFailure)
        } finally { file.delete() }
    }

    @Test
    @Config(shadows = [HostFileUriShadow::class])
    fun pluginGifAttachmentAndHubRespectTheSamePixelLimitAndPreserveAnimation() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val scope = AppScope()
        val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
        val hub = ImageHubService(context, files, db.imageHubDao())
        val plugin = "test.animated"
        val store = PluginDataStore(context, plugin)
        val result = Json.parseToJsonElement("""{"_orange_image":{"version":1,"asset_key":"asset"}}""")
        val converter = PluginImageResults(context, files) { image ->
            hub.registerGeneratedProvenance(
                image.file.name, plugin, "draw", image.assetKey, image.mime,
                image.width, image.height, image.byteSize, image.sha256,
            )
        }
        try {
            hub.setAutoShareEnabled(plugin, true)
            store.setData("asset", """{"chunks":1}""")
            val large = gif().apply { // 3000 x 2200
                this[6] = 0xb8.toByte()
                this[7] = 0x0b
                this[8] = 0x98.toByte()
                this[9] = 0x08
            }
            store.setData("asset.0", Base64.encodeToString(large, Base64.NO_WRAP))
            val rejected = converter.convertDetailed(plugin, result)
            val text = (rejected.parts.single() as UIMessagePart.Text).text
            assertEquals("false", Json.parseToJsonElement(text).jsonObject["image_attached"]?.jsonPrimitive?.content)
            assertTrue(rejected.images.isEmpty())
            assertTrue(files.listImageFiles().isEmpty())
            assertThrows(IllegalArgumentException::class.java) { GifContactSheet.render(large) }

            store.setData("asset.0", Base64.encodeToString(gif(), Base64.NO_WRAP))
            val image = converter.convertDetailed(plugin, result).images.single()
            assertArrayEquals(gif(), image.file.readBytes())
            val generated = hub.listGeneratedImages().single()
            assertEquals(plugin, generated.producerPluginId)
            val ref = hub.listShared().items.single()
            assertEquals("image/gif", ref.mimeType)
            hub.setGrant(plugin, ImageHubGrant.READ, true)
            val still = PluginHubImages(hub).resolveToolParameters(
                plugin, listOf("imagehub.read"),
                listOf(
                    PluginToolParameter("data", "string", source = "hub_image_base64"),
                    PluginToolParameter("mime", "string", source = "hub_image_mime"),
                ),
                Json.parseToJsonElement("""{"hub_image_id":"${ref.id}"}"""),
            )
            assertEquals("image/png", still["mime"]?.jsonPrimitive?.content)
            val png = Base64.decode(still.getValue("data").jsonPrimitive.content, Base64.DEFAULT)
            assertEquals("PNG", String(png, 1, 3, Charsets.US_ASCII))
            assertArrayEquals(gif(), hub.resolveOriginal(ref.id).bytes)
            val copy = hub.publishFromGeneratedFile(image.file.name, "copy")
            assertEquals(1, hub.deleteGeneratedImages(setOf(image.file.name)))
            assertArrayEquals(gif(), hub.resolveOriginal(copy.id).bytes)
        } finally {
            hub.setAutoShareEnabled(plugin, false)
            hub.setGrant(plugin, ImageHubGrant.READ, false)
            scope.cancel()
            db.close()
        }
    }

    @Test
    fun truncatedGifThrowsIllegalArgumentOnDirectEncode() {
        val truncated = File.createTempFile("tiny", ".gif").apply {
            // 12 bytes passes MIME sniffing as GIF89a, then hits validateGifDirectPayload's 13-byte minimum.
            writeBytes("GIF89a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
            deleteOnExit()
        }
        try {
            val failure = UIMessagePart.Image(truncated.toURI().toString())
                .encodeBase64(withPrefix = true, allowDirectGif = true)
                .exceptionOrNull()
            assertTrue("Expected IllegalArgumentException, got: $failure", failure is IllegalArgumentException)
        } finally {
            truncated.delete()
        }
    }
}
