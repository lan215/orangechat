/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.utils

import me.rerere.rikkahub.ui.components.richtext.generateMarkdownHtml
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 移除字符串中的Markdown格式
 * @return 移除Markdown格式后的纯文本
 */
fun String.stripMarkdown(): String {
    // Parse once: decoding &lt;tag&gt; and then stripping again would lose literal text.
    val body = Jsoup.parse(generateMarkdownHtml(this, imageDescriptionsOnly = true)).body()
    return buildString { appendSpokenNode(body) }
        .replace(Regex("[ \\t]*\n\\s*"), "\n")
        .replace(Regex("[ \\t]{2,}"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private val unspokenHtmlTags = setOf(
    "pre", "code", "kbd", "samp", "script", "style", "head", "title", "template", "noscript",
    "svg", "math", "iframe", "object", "canvas", "audio", "video",
)

private fun StringBuilder.appendSpokenNode(node: Node) {
    when (node) {
        is TextNode -> append(node.wholeText)
        is Element -> {
            val tag = node.normalName()
            if (tag in unspokenHtmlTags || node.hasClass("math")) return
            when (tag) {
                "br", "hr" -> append('\n')
                "img" -> append(node.attr("alt")) // Preserve the existing image-description behavior.
                else -> {
                    val block = (node.tag().isBlock && tag != "td" && tag != "th") || tag == "summary"
                    if (block && isNotEmpty() && last() != '\n') append('\n')
                    node.childNodes().forEach { appendSpokenNode(it) }
                    if (block && isNotEmpty() && last() != '\n') append('\n')
                    if (tag == "td" || tag == "th") append(' ')
                }
            }
        }
    }
}

fun String.extractThinkingTitle(): String? {
    // 按行分割文本
    val lines = this.lines()

    // 从后往前查找最后一个符合条件的加粗文本行
    for (i in lines.indices.reversed()) {
        val line = lines[i].trim()

        // 检查是否为加粗格式且独占一整行
        val boldPattern = Regex("^\\*\\*(.+?)\\*\\*$")
        val match = boldPattern.find(line)

        if (match != null) {
            // 返回加粗标记内的文本内容
            return match.groupValues[1].trim().takeUnless { it.isBlank() }
        }
    }

    return null
}

// ============================================================
// 分句气泡: 按模型自己写的换行 (\n) 把一条助手回复拆成多个气泡片段
// ============================================================

/**
 * 围栏代码块 (```...```)，内部的换行必须原样保留，不能被当作气泡边界。
 * 复用与 MarkdownNew.kt / stripMarkdown 相同的匹配方式，保持项目内一致的约定。
 */
private val FENCED_CODE_BLOCK_REGEX = Regex("```[\\s\\S]*?```")

private data class TextLineSpan(
    val start: Int,
    val endExclusive: Int,
    val text: String,
)

private fun scanLineSpans(text: String): List<TextLineSpan> {
    val spans = mutableListOf<TextLineSpan>()
    var pos = 0
    while (pos <= text.length) {
        val nl = text.indexOf('\n', pos)
        if (nl < 0) {
            val lineEnd = if (pos < text.length && text[text.length - 1] == '\r') text.length - 1 else text.length
            spans.add(TextLineSpan(pos, text.length, text.substring(pos, lineEnd)))
            break
        }
        val contentEnd = if (nl > pos && text[nl - 1] == '\r') nl - 1 else nl
        spans.add(TextLineSpan(pos, nl, text.substring(pos, contentEnd)))
        pos = nl + 1
        if (pos == text.length) {
            spans.add(TextLineSpan(pos, pos, ""))
            break
        }
    }
    return spans
}

/**
 * 找出文本中「不可在其内部拆分气泡」的字符区间：
 * 1. 围栏代码块 (```...```) —— 内部换行是代码的一部分，拆开代码就碎了
 * 2. Markdown 表格 —— 连续 2 行及以上、每行都形如 "|...|" 的区块，拆开表格就散架了
 * 3. Markdown 引用块（> ...）及其紧邻的回复句 —— 保持作者行、多行引文与紧随回复留在同一个气泡内
 */
private fun findProtectedRanges(text: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()

    // 1. 围栏代码块
    FENCED_CODE_BLOCK_REGEX.findAll(text).forEach { ranges.add(it.range) }

    // 2. Markdown 表格块
    fun isTableRow(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.length > 1 && trimmed.startsWith("|") && trimmed.endsWith("|")
    }

    val spans = scanLineSpans(text)
    var tableStartLineIndex = -1

    spans.forEachIndexed { index, span ->
        val inCode = ranges.any { span.start in it }
        if (!inCode && isTableRow(span.text)) {
            if (tableStartLineIndex == -1) {
                tableStartLineIndex = index
            }
        } else {
            if (tableStartLineIndex != -1 && index - tableStartLineIndex >= 2) {
                val startOffset = spans[tableStartLineIndex].start
                val endOffset = spans[index - 1].endExclusive
                ranges.add(startOffset until endOffset.coerceAtLeast(startOffset))
            }
            tableStartLineIndex = -1
        }
    }
    if (tableStartLineIndex != -1 && spans.size - tableStartLineIndex >= 2) {
        val startOffset = spans[tableStartLineIndex].start
        val endOffset = spans.last().endExclusive
        ranges.add(startOffset until endOffset.coerceAtLeast(startOffset))
    }

    // 3. Markdown 引用块 + 紧随其后的回复行
    fun isLineProtected(span: TextLineSpan): Boolean =
        ranges.any { span.start in it || (span.endExclusive > span.start && (span.endExclusive - 1) in it) }

    var idx = 0
    while (idx < spans.size) {
        val span = spans[idx]
        if (isLineProtected(span) || !span.text.trimStart().startsWith(">")) {
            idx++
            continue
        }
        var quoteEndIdx = idx + 1
        while (quoteEndIdx < spans.size &&
            !isLineProtected(spans[quoteEndIdx]) &&
            spans[quoteEndIdx].text.trimStart().startsWith(">")
        ) {
            quoteEndIdx++
        }
        val quoteStartOffset = spans[idx].start
        val quoteEndOffset = spans[quoteEndIdx - 1].endExclusive
        val quoteSlice = text.substring(quoteStartOffset, quoteEndOffset)
        if (quoteSlice.bubbleQuote() != null) {
            var nextIdx = quoteEndIdx
            while (nextIdx < spans.size && spans[nextIdx].text.isBlank()) {
                nextIdx++
            }
            val canAttachReply = nextIdx < spans.size &&
                !isLineProtected(spans[nextIdx]) &&
                !spans[nextIdx].text.trimStart().startsWith(">") &&
                !spans[nextIdx].text.trimStart().startsWith("```") &&
                !isTableRow(spans[nextIdx].text)
            if (canAttachReply) {
                val replyEndOffset = spans[nextIdx].endExclusive
                ranges.add(quoteStartOffset until replyEndOffset.coerceAtLeast(quoteStartOffset))
                idx = nextIdx + 1
            } else {
                if (quoteEndIdx - idx >= 2) {
                    ranges.add(quoteStartOffset until quoteEndOffset.coerceAtLeast(quoteStartOffset))
                }
                idx = quoteEndIdx
            }
        } else {
            idx = quoteEndIdx
        }
    }

    return ranges
}

/**
 * 按模型自己写的换行符 (\n) 把一条助手回复拆分成多个"气泡"片段。
 *
 * - 拆分边界 100% 由模型输出的换行决定，客户端不做任何"按句子/按段落"的猜测式加工。
 * - 唯一的保护：围栏代码块与 Markdown 表格内部的换行不会被当作气泡边界（见 [findProtectedRanges]），
 *   因为这两种结构一旦被从中间拆开，视觉上是彻底损坏、不可读的，这是纯技术保护，不是风格判断。
 * - 拆分后每个片段会 trim 首尾空白；纯空白片段会被丢弃。
 * - 如果拆分结果为空 (例如整段文本都在保护区间内)，回退为把原文整体作为唯一一个片段返回，
 *   保证调用方任何时候都能拿到至少一个片段。
 */
fun String.splitIntoBubbleSegments(): List<String> {
    if (isBlank()) return listOf(this)

    val protectedRanges = findProtectedRanges(this)
    fun isProtectedIndex(index: Int) = protectedRanges.any { index in it }

    val segments = mutableListOf<String>()
    val current = StringBuilder()
    for (index in indices) {
        val ch = this[index]
        if (ch == '\n' && !isProtectedIndex(index)) {
            segments.add(current.toString())
            current.clear()
        } else {
            current.append(ch)
        }
    }
    segments.add(current.toString())

    val result = segments
        .map { it.trim('\r').trim() }
        .filter { it.isNotBlank() }

    return result.ifEmpty { listOf(this.trim()) }
}

