package me.rerere.rikkahub.data.files

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import kotlin.uuid.Uuid

internal const val STICKER_HIDDEN_TEXT_PREFIX = "[表情包]"
internal const val STICKER_NAME = "watermelon_sticker_name"
private val lineBreaks = Regex("""[\r\n]+""")

internal fun cleanStickerName(name: String) = name.replace(lineBreaks, " ").trim().ifBlank { "表情包" }

/** Only call for adjacent parts in a user message. User regexes may have rewritten the caption text. */
internal fun UIMessagePart.Image.pairedStickerName(next: UIMessagePart?): String? {
    if (next !is UIMessagePart.Text) return null
    val marker = metadata?.get(STICKER_NAME) as? JsonPrimitive
    if (marker != null && marker.isString && marker == next.metadata?.get(STICKER_NAME)) return marker.content

    // Older versions imported stickers into upload/<uuid>.<ext> or retained the original name.
    if (!metadata.isNullOrEmpty() || !next.metadata.isNullOrEmpty()) return null
    if (!next.text.startsWith(STICKER_HIDDEN_TEXT_PREFIX)) return null
    val name = next.text.removePrefix(STICKER_HIDDEN_TEXT_PREFIX)
    if (name != cleanStickerName(name)) return null
    val file = localAttachmentFile(url) ?: return null
    if (file.extension.lowercase() !in setOf("gif", "png", "jpg", "webp")) return null
    return name.takeIf {
        file.nameWithoutExtension == name ||
            (file.parentFile?.name == FileFolders.UPLOAD && Uuid.parseOrNull(file.nameWithoutExtension) != null)
    }
}
