/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.ai

import me.rerere.ai.ui.UIMessagePart

internal const val STICKER_HIDDEN_TEXT_PREFIX = "[表情包]"

private val STANDALONE_STICKER_MARKDOWN_REGEX = Regex("""^!\[([^\]]*)]\((https?://[^)\s]+)\)$""")

/**
 * Hidden annotation text sent alongside original sticker images so the model knows
 * the sticker's name while remaining hidden from chat UI bubbles.
 */
internal fun buildHiddenStickerText(name: String): String {
    val clean = name.replace(Regex("[\\r\\n]+"), " ").trim().ifBlank { "表情包" }
    return "$STICKER_HIDDEN_TEXT_PREFIX$clean"
}

/**
 * Legacy / URL-mode sticker format: `![表情包名字](https://...)`.
 */
internal fun buildStickerMarkdown(name: String, url: String): String {
    val safeName = name
        .replace("]", "")
        .replace(Regex("[\\r\\n]+"), " ")
        .trim()
        .ifBlank { "表情包" }
    return "![$safeName](${url.trim()})"
}

internal fun isHiddenStickerAnnotationLine(line: String): Boolean =
    line.trimStart().startsWith(STICKER_HIDDEN_TEXT_PREFIX)

/**
 * Removes `[表情包]名字` annotation lines for user-facing display, copy, reaction targeting,
 * and chat image export while keeping all other text intact.
 */
internal fun stripHiddenStickerTextForDisplay(text: String): String {
    if (!text.contains(STICKER_HIDDEN_TEXT_PREFIX)) return text
    val kept = text.lineSequence().filterNot(::isHiddenStickerAnnotationLine).toList()
    return kept.joinToString("\n").trim()
}

internal fun isHiddenStickerTextPart(part: UIMessagePart): Boolean =
    part is UIMessagePart.Text &&
        part.text.isNotBlank() &&
        stripHiddenStickerTextForDisplay(part.text).isBlank()

internal fun parseStandaloneStickerMarkdown(text: String): Pair<String, String>? {
    val match = STANDALONE_STICKER_MARKDOWN_REGEX.matchEntire(text.trim()) ?: return null
    val name = match.groupValues[1].trim().ifBlank { "表情包" }
    val url = match.groupValues[2].trim()
    return name to url
}
