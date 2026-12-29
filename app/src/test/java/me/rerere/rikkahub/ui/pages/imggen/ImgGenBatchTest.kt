package me.rerere.rikkahub.ui.pages.imggen

import android.app.Application
import android.os.Looper
import android.util.Base64
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import io.pebbletemplates.pebble.PebbleEngine
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.repository.GenMediaRepository
import me.rerere.rikkahub.plugin.imagehub.ImageHubItemState
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.testing.TestAndroidKeyStore
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.Security
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], manifest = Config.NONE)
class ImgGenBatchTest {
    @Test
    fun rateLimitAfterFirstImageKeepsTheFileAndGalleryEntry() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val scope = AppScope()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val keys = TestAndroidKeyStore.TestProvider()
        Security.addProvider(keys)
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val first = requests.incrementAndGet() == 1
            val success = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (first) 200 else 429).message("fixture")
                .body((if (first) success else """{"error":"quota"}""").toResponseBody()).build()
        }.build()
        var vm: ImgGenVM? = null
        try {
            // Robolectric can reuse a sandbox where an earlier application started global Koin.
            stopKoin()
            startKoin { modules(module { single { PebbleEngine.Builder().build() } }) }
            val store = SettingsStore(context, scope)
            val model = Model(modelId = "gemini-2.5-flash-image", type = ModelType.IMAGE)
            val provider = ProviderSetting.Google(models = listOf(model), apiKey = "test", baseUrl = "https://example.invalid/v1beta")
            store.update { it.copy(providers = listOf(provider), imageGenerationModelId = model.id) }
            val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
            val hub = ImageHubService(context, files, db.imageHubDao())
            vm = ImgGenVM(context, store, ProviderManager(client, context), GenMediaRepository(db.genMediaDao()), files, hub)
            vm.updatePrompt("测试图")
            vm.updateNumberOfImages(2)
            vm.submitGeneration()
            withTimeout(15_000) {
                do {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                } while (vm.isGenerating.value)
            }
            assertEquals(2, requests.get())
            val output = File(vm.currentGeneratedImages.value.single().filePath)
            assertArrayEquals(Base64.decode(png, Base64.DEFAULT), output.readBytes())
            assertEquals("images/${output.name}", db.genMediaDao().getAllMedia().single().path)
            assertTrue(vm.error.value.orEmpty().contains("已保存 1/2 张"))
            val ref = hub.publishFromGeneratedFile(output.name)
            vm.deleteImage(vm.currentGeneratedImages.value.single())
            withTimeout(5_000) {
                do {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                } while (vm.currentGeneratedImages.value.isNotEmpty())
            }
            assertTrue(db.genMediaDao().getAllMedia().isEmpty())
            assertTrue(!output.exists())
            assertEquals(ImageHubItemState.SOURCE_MISSING, hub.getSharedItem(ref.id)?.state)

            // A deleted reference must not turn an edit into a paid text-only generation.
            vm.addReferenceImages(listOf(output.absolutePath))
            vm.submitGeneration()
            withTimeout(5_000) {
                do {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(10)
                } while (vm.isGenerating.value)
            }
            assertTrue(vm.error.value.orEmpty().contains("参考图"))
            assertEquals(2, requests.get())
        } finally {
            vm?.viewModelScope?.cancel()
            scope.cancel()
            db.close()
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
            stopKoin()
            Security.removeProvider(keys.name)
        }
    }
}
