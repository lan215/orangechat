package me.rerere.rikkahub.data.sync

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.util.Base64
import androidx.room.Room
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.ImagePersonaReference
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.WebDavConfig
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.data.sync.webdav.WebDavSync
import me.rerere.rikkahub.plugin.imagehub.ImageHubGrantStore
import me.rerere.rikkahub.plugin.imagehub.ImageHubService
import me.rerere.rikkahub.plugin.manager.PluginHostGrantStore
import me.rerere.rikkahub.plugin.repository.PluginRepository
import me.rerere.rikkahub.ui.pages.assistant.withoutAssistant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class HubBackupTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun removedPersonaIsNotBackedUpAndSharedFilesAreRetained() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val scope = AppScope()
        val client = HttpClient(OkHttp)
        try {
            val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
            val directory = files.personaRefsDirectory().apply { mkdirs() }
            for (name in listOf("obsolete", "shared", "user", "orphan", "old")) {
                File(directory, "$name.png").writeText(name)
            }
            val removed = Assistant()
            val remaining = Assistant()
            val reference = ImagePersonaReference(
                ImagePersonaReference.assistantRoleKey(removed.id),
                listOf("persona_refs/obsolete.png", "persona_refs/shared.png"), "removed note",
            )
            val retained = listOf(
                ImagePersonaReference(ImagePersonaReference.assistantRoleKey(remaining.id), listOf("shared.png")),
                ImagePersonaReference(ImagePersonaReference.USER_ROLE_KEY, listOf("persona_refs/user.png")),
            )
            val original = Settings(
                assistants = listOf(removed, remaining),
                imageGenerationPersonaRefs = retained + reference,
            )
            val updated = original.withoutAssistant(removed.id)
            assertEquals(retained, updated.imageGenerationPersonaRefs)
            files.deleteUnusedPersonaReferences(reference.imagePaths, updated.imageGenerationPersonaRefs)
            assertNull(files.resolvePersonaReferenceFile("obsolete.png"))
            assertTrue(File(directory, "shared.png").isFile)
            val oldEntry = reference.copy(imagePaths = listOf("persona_refs/old.png"))
            val store = SettingsStore(context, AppScope().also { it.cancel() })
            store.settingsFlow.value = updated.copy(imageGenerationPersonaRefs = retained + oldEntry)
            val coordinator = DatabaseBackupCoordinator(context, db)
            val s3 = S3Sync(store, Json, context, client, coordinator)
            val dav = WebDavSync(store, Json, context, client, PluginRepository(context), coordinator)
            for (archive in listOf(s3.prepareBackupFile(S3Config()), dav.prepareBackupFile(WebDavConfig(), false))) {
                ZipFile(archive).use { zip ->
                    val refs = zip.entries().asSequence().map { it.name }.filter { it.startsWith("persona_refs/") }
                    assertEquals(setOf("persona_refs/shared.png", "persona_refs/user.png"), refs.toSet())
                    val json = zip.getInputStream(zip.getEntry("settings.json")).bufferedReader().use { it.readText() }
                    assertEquals(retained, Json.decodeFromString<Settings>(json).imageGenerationPersonaRefs)
                }
            }
            assertTrue(File(directory, "orphan.png").isFile)
        } finally {
            client.close()
            scope.cancel()
            db.close()
        }
    }

    @Test fun roundTrip() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val scope = AppScope()
        val client = HttpClient(OkHttp)
        try {
            val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
            val hub = ImageHubService(context, files, db.imageHubDao())
            val png = Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
                Base64.DEFAULT,
            )
            val images = File(context.filesDir, "images").apply { mkdirs() }
            for (name in listOf("shared", "private", "copy", "changed", "removed")) {
                File(images, "$name.png").writeBytes(png)
            }
            val reference = hub.publishFromGeneratedFile("shared.png")
            val gif = Base64.decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==", Base64.DEFAULT)
            File(images, "animated.gif").writeBytes(gif)
            val animated = hub.publishFromGeneratedFile("animated.gif")
            val independent = hub.publishFromGeneratedFile("copy.png", "copy")
            hub.publishFromGeneratedFile("changed.png")
            File(images, "changed.png").writeText("unrelated replacement")
            val removed = hub.publishFromGeneratedFile("removed.png")
            assertTrue(hub.unshare(removed.id))
            val copy = files.list(FileFolders.IMAGE_HUB).single()
            val settings = SettingsStore(context, AppScope().also { it.cancel() })
            settings.settingsFlow.value = Settings()
            val coordinator = DatabaseBackupCoordinator(context, db)
            val s3 = S3Sync(settings, Json, context, client, coordinator)
            val dav = WebDavSync(settings, Json, context, client, PluginRepository(context), coordinator)
            val full = s3.prepareBackupFile(S3Config())
            // A previous version kept only the preferences after deleting the highest number.
            ImageHubGrantStore(context).rememberIssuedCode(100)
            val webDavArchive = dav.prepareBackupFile(WebDavConfig(), false)
            for ((archive, lastCode) in listOf(full to removed.code, webDavArchive to 100)) {
                ZipFile(archive).use { zip ->
                    val originals = zip.entries().asSequence().map { it.name }.filter { it.startsWith("images/") }
                    assertEquals(setOf("images/shared.png", "images/animated.gif"), originals.toSet())
                }
                val root = temporary.newFolder()
                val tx = BackupRestoreTransaction(root).apply { begin() }
                val staged = stageBackupArchive(archive, tx, true, true, false)
                tx.prepare(staged.files, emptyList(), staged.databases)
                tx.installFiles()
                tx.finish(hasDatabase = true)
                assertNull(BackupRestoreTransaction.recoverBeforeStartup(root))
                val restoredContext = object : ContextWrapper(context) {
                    override fun getApplicationContext(): Context = this
                    override fun getFilesDir(): File = File(root, "files")
                }
                val database = File(root, "databases/rikka_hub")
                val restored = Room.databaseBuilder(restoredContext, AppDatabase::class.java, database.path).build()
                try {
                    val manager = FilesManager(restoredContext, FilesRepository(restored.managedFileDao()), scope)
                    val restoredHub = ImageHubService(restoredContext, manager, restored.imageHubDao())
                    assertArrayEquals(png, restoredHub.resolveOriginal(reference.id).bytes)
                    assertArrayEquals(png, restoredHub.resolveOriginal(independent.id).bytes)
                    assertArrayEquals(gif, restoredHub.resolveOriginal(animated.id).bytes)
                    restoredContext.getSharedPreferences(PluginHostGrantStore.IMAGE_HUB_GRANTS_PREFERENCES, 0)
                        .edit().clear().commit()
                    assertEquals(lastCode + 1, restoredHub.publishFromRawBytes(png, "next.png").code)
                } finally {
                    restored.close()
                }
            }
            ZipFile(s3.prepareBackupFile(S3Config(items = listOf(S3Config.BackupItem.DATABASE)))).use {
                assertNull(it.getEntry("images/shared.png"))
            }
            val partial = BackupRestoreTransaction(temporary.newFolder()).apply { begin() }
            assertEquals(listOf("files/${copy.relativePath}"), stageBackupArchive(full, partial, true, false, false).files)
            verifyConflicts(full)
        } finally {
            client.close()
            scope.cancel()
            db.close()
        }
    }

    private suspend fun verifyConflicts(archive: File) {
        val root = temporary.newFolder()
        val existing = File(root, "files/images/shared.png")
        existing.parentFile!!.mkdirs()
        existing.writeText("local original")
        val tx = BackupRestoreTransaction(root).apply { begin() }
        val conflict = runCatching { stageBackupArchive(archive, tx, true, true, false) }.exceptionOrNull()
        assertTrue(conflict is IllegalArgumentException)
        assertEquals("local original", existing.readText())

        val altered = temporary.newFile()
        ZipOutputStream(altered.outputStream()).use { output ->
            ZipFile(archive).use { zip ->
                output.putNextEntry(ZipEntry("rikka_hub.db"))
                zip.getInputStream(zip.getEntry("rikka_hub.db")).use { it.copyTo(output) }
                output.closeEntry()
                output.putNextEntry(ZipEntry("images/shared.png"))
                output.write("different bytes".toByteArray())
                output.closeEntry()
            }
        }
        val empty = BackupRestoreTransaction(temporary.newFolder()).apply { begin() }
        val mismatch = runCatching { stageBackupArchive(altered, empty, true, true, false) }.exceptionOrNull()
        assertTrue(mismatch is IllegalArgumentException)
    }

    @Test fun deferredSharedImageValidationSucceedsAfterWalPreflight() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val dbFile = temporary.newFile("wal_source.db")
        val png = Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            Base64.DEFAULT,
        )
        val images = File(context.filesDir, "images").apply { mkdirs() }
        File(images, "wal_shared.png").writeBytes(png)
        val scope = AppScope()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbFile.absolutePath)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .allowMainThreadQueries()
            .build()
        val archive = temporary.newFile("wal_backup.zip")
        try {
            val files = FilesManager(context, FilesRepository(db.managedFileDao()), scope)
            val hub = ImageHubService(context, files, db.imageHubDao())
            // Keep the new shared row in WAL before closing so rikka_hub.db alone does not hold it.
            val shared = hub.publishFromGeneratedFile("wal_shared.png")
            assertTrue(shared.code > 0)
            val walFile = File(dbFile.path + "-wal")
            ZipOutputStream(archive.outputStream()).use { output ->
                output.putNextEntry(ZipEntry("rikka_hub.db"))
                output.write(dbFile.readBytes())
                output.closeEntry()
                if (walFile.isFile && walFile.length() > 0L) {
                    output.putNextEntry(ZipEntry("rikka_hub-wal"))
                    output.write(walFile.readBytes())
                    output.closeEntry()
                }
                output.putNextEntry(ZipEntry("images/wal_shared.png"))
                output.write(png)
                output.closeEntry()
            }
        } finally {
            scope.cancel()
            db.close()
        }

        val root = temporary.newFolder()
        val tx = BackupRestoreTransaction(root).apply { begin() }
        val staged = stageBackupArchive(
            archive = archive,
            transaction = tx,
            restoreFiles = true,
            restoreDatabase = true,
            includePlugins = false,
            validateSharedImages = false,
        )
        val stagedDb = tx.stagePath("databases/rikka_hub")
        preflightBackupDatabase(context, stagedDb, androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory())
        validateSharedGeneratedImages(
            snapshot = stagedDb,
            transaction = tx,
            paths = staged.files.filter { it.startsWith("files/images/") },
        )
        tx.discardUnprepared()
    }
}
