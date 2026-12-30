package me.rerere.rikkahub.data.sync

import android.database.Cursor
import io.requery.android.database.sqlite.SQLiteCustomExtension
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.rikkahub.data.files.GENERATED_IMAGE_EXTENSIONS
import me.rerere.rikkahub.plugin.imagehub.hubSha256
import java.io.DataInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val MAX_HUB_ORIGINAL_BYTES = 12_000_000L

private const val SHARED_ORIGINALS_SQL = """SELECT source_ref, digest FROM image_hub_items
    WHERE owner_scope = 'shared' AND state = 'active'
    AND source_type = 'generated' AND storage_mode = 'ref' AND digest = source_revision"""

internal fun isGeneratedImageName(name: String): Boolean =
    !name.startsWith('.') && name.none { it in "/\\:\u0000" } &&
        name.substringAfterLast('.', "").lowercase() in GENERATED_IMAGE_EXTENSIONS

private fun readSharedOriginalsCursor(cursor: Cursor): Map<String, Set<String>> {
    val refs = mutableMapOf<String, MutableSet<String>>()
    while (cursor.moveToNext()) {
        val ref = cursor.getString(0)
        if (!ref.startsWith("images:")) continue
        val name = ref.removePrefix("images:")
        if (isGeneratedImageName(name)) refs.getOrPut(name) { mutableSetOf() }.add(cursor.getString(1))
    }
    return refs
}

// The snapshot is the authority for both sides of the transfer. The rest of images/ is private.
// Use the bundled requery SQLite engine + libsimple whenever available (real Android devices)
// so older OS SQLite builds without FTS5 never fail to open snapshots; fall back to framework
// SQLite only when native libraries are absent (host JVM / Robolectric tests).
private fun sharedOriginals(snapshot: File, nativeLibraryDir: String? = null): Map<String, Set<String>> {
    val libSimple = nativeLibraryDir?.takeIf { it.isNotBlank() }?.let { File(it, "libsimple.so") }
    if (libSimple?.isFile == true) {
        val configuration = SQLiteDatabaseConfiguration(
            snapshot.path,
            io.requery.android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
        ).apply {
            customExtensions.add(SQLiteCustomExtension("$nativeLibraryDir/libsimple", null))
        }
        val db = io.requery.android.database.sqlite.SQLiteDatabase.openDatabase(configuration, null, null)
        return try {
            db.rawQuery(SHARED_ORIGINALS_SQL, null).use(::readSharedOriginalsCursor)
        } finally {
            db.close()
        }
    }
    return android.database.sqlite.SQLiteDatabase.openDatabase(
        snapshot.path,
        null,
        android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
    ).use { db ->
        db.rawQuery(SHARED_ORIGINALS_SQL, null).use(::readSharedOriginalsCursor)
    }
}

// Keep the bytes checked against the published digest, even if the path changes during backup.
private fun File.readHubOriginal(): ByteArray? {
    val size = length()
    if (size !in 1L..MAX_HUB_ORIGINAL_BYTES || !isFile || canonicalFile != this) return null
    return DataInputStream(inputStream()).use { input ->
        ByteArray(size.toInt()).also { input.readFully(it) }.takeIf { input.read() == -1 }
    }
}

internal suspend fun ZipOutputStream.addSharedGeneratedImages(
    filesDir: File,
    snapshot: File,
    nativeLibraryDir: String? = null,
) {
    val images = File(filesDir.canonicalFile, "images")
    if (!images.isDirectory || images.canonicalFile != images) return
    for ((name, digests) in sharedOriginals(snapshot, nativeLibraryDir)) {
        currentCoroutineContext().ensureActive()
        val bytes = File(images, name).readHubOriginal() ?: continue
        if (bytes.hubSha256() !in digests) continue
        putNextEntry(ZipEntry("images/$name"))
        write(bytes)
        closeEntry()
    }
}

internal suspend fun validateSharedGeneratedImages(
    snapshot: File,
    transaction: BackupRestoreTransaction,
    paths: List<String>,
    nativeLibraryDir: String? = null,
) {
    if (paths.isEmpty()) return
    val refs = sharedOriginals(snapshot, nativeLibraryDir)
    for (path in paths) {
        currentCoroutineContext().ensureActive()
        val bytes = transaction.stagePath(path).readHubOriginal()
        require(bytes != null && bytes.hubSha256() in refs[path.substringAfterLast('/')].orEmpty()) {
            "备份中的共享生成图与图池记录不匹配"
        }
        val existing = transaction.livePath(path)
        require(!existing.exists() || bytes.contentEquals(existing.readHubOriginal())) {
            "本机存在同名但内容不同的生成图，已取消恢复以保留原图"
        }
    }
}
