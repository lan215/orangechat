package me.rerere.rikkahub.data.sync

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.rikkahub.data.files.GENERATED_IMAGE_EXTENSIONS
import me.rerere.rikkahub.plugin.imagehub.hubSha256
import java.io.DataInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal const val MAX_HUB_ORIGINAL_BYTES = 12_000_000L

internal fun isGeneratedImageName(name: String): Boolean =
    !name.startsWith('.') && name.none { it in "/\\:\u0000" } &&
        name.substringAfterLast('.', "").lowercase() in GENERATED_IMAGE_EXTENSIONS

// The snapshot is the authority for both sides of the transfer. The rest of images/ is private.
private fun sharedOriginals(snapshot: File): Map<String, Set<String>> {
    val refs = mutableMapOf<String, MutableSet<String>>()
    SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery(
            """SELECT source_ref, digest FROM image_hub_items
                WHERE owner_scope = 'shared' AND state = 'active'
                AND source_type = 'generated' AND storage_mode = 'ref' AND digest = source_revision""",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val ref = cursor.getString(0)
                if (!ref.startsWith("images:")) continue
                val name = ref.removePrefix("images:")
                if (isGeneratedImageName(name)) refs.getOrPut(name) { mutableSetOf() }.add(cursor.getString(1))
            }
        }
    }
    return refs
}

// Keep the bytes checked against the published digest, even if the path changes during backup.
private fun File.readHubOriginal(): ByteArray? {
    val size = length()
    if (size !in 1L..MAX_HUB_ORIGINAL_BYTES || !isFile || canonicalFile != this) return null
    return DataInputStream(inputStream()).use { input ->
        ByteArray(size.toInt()).also { input.readFully(it) }.takeIf { input.read() == -1 }
    }
}

internal suspend fun ZipOutputStream.addSharedGeneratedImages(filesDir: File, snapshot: File) {
    val images = File(filesDir.canonicalFile, "images")
    if (!images.isDirectory || images.canonicalFile != images) return
    for ((name, digests) in sharedOriginals(snapshot)) {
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
) {
    if (paths.isEmpty()) return
    val refs = sharedOriginals(snapshot)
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
