/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.STICKER_HIDDEN_TEXT_PREFIX
import me.rerere.rikkahub.data.files.STICKER_NAME
import me.rerere.rikkahub.data.files.cleanStickerName
import me.rerere.rikkahub.data.files.pairedStickerName
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val STANDALONE_STICKER_MARKDOWN_REGEX =
    Regex("""^!\[([^\]\r\n]*)\]\((https?://[^\s]+)\)$""", RegexOption.IGNORE_CASE)

internal fun buildHiddenStickerText(name: String): String = STICKER_HIDDEN_TEXT_PREFIX + cleanStickerName(name)

internal fun UIMessagePart.Image.stickerName(): String? =
    (metadata?.get(STICKER_NAME) as? JsonPrimitive)?.contentOrNull

internal fun UIMessagePart.Image.withStickerName(name: String): UIMessagePart.Image =
    copy(metadata = JsonObject(metadata.orEmpty() + (STICKER_NAME to JsonPrimitive(cleanStickerName(name)))))

/** The editor holds just the image. Expand its model-facing name only when building a message. */
internal fun UIMessagePart.expandSticker(): List<UIMessagePart> {
    val name = (this as? UIMessagePart.Image)?.stickerName() ?: return listOf(this)
    val marker = JsonObject(mapOf(STICKER_NAME to JsonPrimitive(name)))
    return listOf(this, UIMessagePart.Text(buildHiddenStickerText(name), metadata = marker))
}

/**
 * Collapse only exact adjacent image/caption pairs. Never strip lines from ordinary message text.
 * Keep the name on each image so the same file can occur more than once with different captions.
 */
internal fun List<UIMessagePart>.collapseOriginalStickers(role: MessageRole): List<UIMessagePart> {
    if (role != MessageRole.USER || size < 2) return this
    val parts = mutableListOf<UIMessagePart>()
    for ((index, part) in withIndex()) {
        val image = getOrNull(index - 1) as? UIMessagePart.Image
        val name = image?.pairedStickerName(part)
        if (image != null && name != null) {
            if (image.stickerName() == null) parts[parts.lastIndex] = image.withStickerName(name)
            continue
        }
        parts.add(part)
    }
    return parts
}

internal fun UIMessage.visibleTextParts(): List<UIMessagePart.Text> =
    parts.collapseOriginalStickers(role).filterIsInstance<UIMessagePart.Text>().filter { it.text.isNotBlank() }

/** A URL sticker must be renderable as a removable attachment before we stage or send it. */
internal fun buildStickerMarkdown(name: String, url: String): String? {
    val raw = url.trim()
    if (!raw.startsWith("https://", true) && !raw.startsWith("http://", true)) return null
    val http = raw.toHttpUrlOrNull() ?: return null
    val encoded = http.toString().replace("(", "%28").replace(")", "%29")
    val safeName = cleanStickerName(name.replace("]", "").replace("[", "").replace("\\", ""))
    val markdown = "![$safeName]($encoded)"
    return markdown.takeIf { parseStandaloneStickerMarkdown(it) == (safeName to encoded) }
}

internal fun parseStandaloneStickerMarkdown(text: String): Pair<String, String>? {
    val match = STANDALONE_STICKER_MARKDOWN_REGEX.matchEntire(text.trim()) ?: return null
    val name = match.groupValues[1].trim().ifBlank { "表情包" }
    val url = match.groupValues[2]
    // Previously sent URLs can contain balanced parentheses. Two adjacent images are not one sticker.
    var depth = 0
    for (char in url) {
        if (char == '(') depth++
        if (char == ')' && --depth < 0) return null
    }
    if (depth != 0 || url.toHttpUrlOrNull() == null) return null
    return name to url
}
