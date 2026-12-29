package me.rerere.rikkahub.data.sync

import me.rerere.rikkahub.data.datastore.ImagePersonaReference
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.files.FilesManager
import java.io.File

// Older installations may have retained photos and notes for deleted assistants.
internal fun Settings.withActivePersonaReferences(): Settings {
    val active = assistants.mapTo(hashSetOf()) { ImagePersonaReference.assistantRoleKey(it.id) }
    active.add(ImagePersonaReference.USER_ROLE_KEY)
    return copy(imageGenerationPersonaRefs = imageGenerationPersonaRefs.filter { it.roleKey in active })
}

internal fun Settings.personaFilesForBackup(filesDir: File): Set<File> =
    imageGenerationPersonaRefs.flatMap { it.imagePaths }.mapNotNullTo(linkedSetOf()) { path ->
        runCatching { FilesManager.resolvePersonaReferenceFile(filesDir, path) }.getOrNull()
    }
