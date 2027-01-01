package me.rerere.rikkahub.utils

import me.rerere.rikkahub.data.datastore.ChatDisplayMode

internal data class BubbleQuote(val author: String?, val text: String, val reply: String)

internal fun extractBubbleQuoteAuthor(firstQuotedLine: String): String? {
    val trimmed = firstQuotedLine.trim()
    val withoutColon = trimmed.trimEnd('：', ':').trimEnd()
    if (withoutColon.length > 4 && withoutColon.startsWith("**") && withoutColon.endsWith("**")) {
        return withoutColon.removeSurrounding("**").trim().takeIf { it.isNotBlank() }
    }
    return null
}

/** Read a leading Markdown quote without rewriting the stored message or model context. */
internal fun String.bubbleQuote(): BubbleQuote? {
    val lines = trimStart().lines()
    if (lines.isEmpty() || !lines.first().trimStart().startsWith(">")) return null
    val count = lines.takeWhile { it.trimStart().startsWith(">") }.size
    val quoted = lines.take(count).map { it.trimStart().removePrefix(">").removePrefix(" ") }
    val author = quoted.firstOrNull()?.let(::extractBubbleQuoteAuthor)
    val text = (if (author != null) quoted.drop(1) else quoted).joinToString("\n").trim()
    if (text.isBlank()) return null
    return BubbleQuote(author, text, lines.drop(count).joinToString("\n").trimStart())
}

internal fun quotedBubbleSelection(author: String, text: String): String {
    val name = author.replace("\n", " ").replace("\r", " ").replace("**", "").trim()
    // Requoting a reply quotes that reply, rather than recursively nesting its old citation.
    val body = text.bubbleQuote()?.let { it.reply.ifBlank { it.text } } ?: text
    return "**$name**\n$body"
}

/** Keep citation and reply together; split multiple quote blocks cleanly when splitting is enabled. */
internal fun String.chatBubbleSegments(mode: ChatDisplayMode, splitByLine: Boolean): List<String> {
    val leadingQuote = bubbleQuote()
    val shouldSplit = mode == ChatDisplayMode.EVERYDAY || splitByLine
    if (leadingQuote != null) {
        if (!shouldSplit || !leadingQuote.reply.containsLeadingQuoteBlockOutsideCode()) {
            return listOf(this)
        }
    }
    return if (shouldSplit) splitIntoBubbleSegments() else listOf(this)
}

private fun String.containsLeadingQuoteBlockOutsideCode(): Boolean {
    var inFence = false
    for (line in lineSequence()) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            inFence = !inFence
            continue
        }
        if (!inFence && trimmed.startsWith(">")) return true
    }
    return false
}

/**
 * Splits a long-pressed bubble into selectable sentences/paragraphs for the quick action menu.
 * Preserves fenced code blocks intact so markdown code snippets are never torn apart.
 */
internal fun String.splitIntoQuickMenuSentences(): List<String> {
    val body = bubbleQuote()?.let { it.reply.ifBlank { it.text } } ?: this
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.contains("```")) return listOf(trimmed)

    val result = mutableListOf<String>()
    val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val sentenceBoundary = Regex("(?<=[。！？!?；;])\\s*")
    lines.forEach { line ->
        val pieces = line.split(sentenceBoundary).map { it.trim() }.filter { it.isNotEmpty() }
        if (pieces.isEmpty()) {
            result.add(line)
        } else {
            result.addAll(pieces)
        }
    }
    return result.distinct().ifEmpty { listOf(trimmed) }
}
