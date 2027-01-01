/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.hooks

import me.rerere.rikkahub.data.files.attachmentReferenceGuard
import me.rerere.rikkahub.data.gongdu.gongduShareSummary
import me.rerere.rikkahub.data.gongdu.splitGongduShareText
import me.rerere.rikkahub.ui.components.ai.buildStickerMarkdown
import me.rerere.rikkahub.ui.components.ai.collapseOriginalStickers
import me.rerere.rikkahub.ui.components.ai.expandSticker
import me.rerere.rikkahub.ui.components.ai.parseStandaloneStickerMarkdown
import me.rerere.rikkahub.ui.components.ai.stickerName
import me.rerere.rikkahub.ui.components.ai.withStickerName
import me.rerere.rikkahub.utils.BubbleQuote
import me.rerere.rikkahub.utils.bubbleQuote

import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import kotlin.uuid.Uuid

class ChatInputState {
    val textContent = TextFieldState()
    private var content by mutableStateOf(listOf<UIMessagePart>())
    private var contentSlots: List<Int?> = emptyList()
    var messageContent: List<UIMessagePart>
        get() = content
        set(value) {
            attachmentReferenceGuard.beginWrite().use {
                val names = me.rerere.rikkahub.data.files.attachmentUrls(
                    listOf(me.rerere.ai.ui.UIMessage.user("").copy(parts = value))
                ).mapNotNull { me.rerere.rikkahub.data.files.localAttachmentFile(it)?.name }.toSet()
                attachmentReferenceGuard.updateDraft(this, names)
                val unmatched = content.indices.toMutableList()
                contentSlots = value.map { part ->
                    val match = unmatched.indexOfFirst { content[it] == part }
                    if (match < 0) null else contentSlots.getOrNull(unmatched.removeAt(match))
                }
                content = value
            }
        }
    var editingMessage by mutableStateOf<Uuid?>(null)
    private var editingParts: List<UIMessagePart>? = null
    private var editingAttachmentUrls: Set<String> = emptySet()
    internal var quotedReply by mutableStateOf<BubbleQuote?>(null)
        private set
    private var quotedRawText by mutableStateOf<String?>(null)

    fun clearInput() {
        textContent.setTextAndPlaceCursorAtEnd("")
        messageContent = emptyList()
        editingMessage = null
        editingParts = null
        editingAttachmentUrls = emptySet()
        clearQuote()
    }

    fun clearQuote() {
        quotedReply = null
        quotedRawText = null
    }

    /** Release an editor that is leaving composition without unlinking any attachment files. */
    fun releaseDraft() {
        clearInput()
    }

    fun isEditing() = editingMessage != null

    fun setMessageText(text: String) {
        textContent.setTextAndPlaceCursorAtEnd(text)
    }

    fun quoteText(text: String): Boolean {
        if (isEditing() || text.isBlank()) return false
        val trimmed = text.trim()
        val quotedMarkdown = trimmed.lineSequence().joinToString("\n") { "> $it" }
        val parsed = quotedMarkdown.bubbleQuote() ?: BubbleQuote(author = null, text = trimmed, reply = "")
        quotedRawText = trimmed
        quotedReply = parsed
        return true
    }

    fun appendText(content: String) {
        textContent.setTextAndPlaceCursorAtEnd(textContent.text.toString() + content)
    }

    fun trySetSharedMessageText(content: String): Boolean {
        if (isEditing() || gongduShareSummary(content) == null) return false
        messageContent = messageContent + UIMessagePart.Text(content)
        return true
    }

    fun removeMessagePart(index: Int) {
        if (index !in messageContent.indices) return
        val slots = contentSlots.filterIndexed { i, _ -> i != index }
        messageContent = messageContent.filterIndexed { i, _ -> i != index }
        contentSlots = slots
    }

    private fun isNonEditorTextPart(part: UIMessagePart): Boolean =
        part is UIMessagePart.Text && (
            gongduShareSummary(part.text) != null ||
                parseStandaloneStickerMarkdown(part.text) != null
            )

    internal fun hasEarlierText(): Boolean =
        editingParts.orEmpty().count { it is UIMessagePart.Text && !isNonEditorTextPart(it) } > 1

    fun setContents(contents: List<UIMessagePart>, role: MessageRole = MessageRole.USER) {
        val normalized = contents.collapseOriginalStickers(role).flatMap { part ->
            if (part is UIMessagePart.Text && parseStandaloneStickerMarkdown(part.text) == null) {
                splitGongduShareText(part.text).map { part.copy(text = it) }
            } else {
                listOf(part)
            }
        }
        val lastTextIndex = normalized.indexOfLast { it is UIMessagePart.Text && !isNonEditorTextPart(it) }
        val text = if (lastTextIndex >= 0) {
            (normalized[lastTextIndex] as UIMessagePart.Text).text
        } else {
            ""
        }
        textContent.setTextAndPlaceCursorAtEnd(text)
        messageContent = normalized.filter { it !is UIMessagePart.Text || isNonEditorTextPart(it) }
        contentSlots = normalized.indices.filter { normalized[it] !is UIMessagePart.Text || isNonEditorTextPart(normalized[it]) }
        editingParts = normalized
        editingAttachmentUrls = normalized.mapNotNull { it.attachmentUrlOrNull() }.toSet()
    }

    fun getContents(): List<UIMessagePart> {
        val rawText = textContent.text.toString()
        val rawQuote = if (isEditing()) null else quotedRawText
        val text = if (rawQuote != null) {
            val prefix = rawQuote.lineSequence().joinToString("\n") { "> $it" }
            if (rawText.isBlank()) prefix else "$prefix\n\n$rawText"
        } else {
            rawText
        }
        val originalParts = editingParts
        if (originalParts != null) {
            val editedTextIndex = originalParts.indexOfLast { it is UIMessagePart.Text && !isNonEditorTextPart(it) }
            val merged = mutableListOf<UIMessagePart>()

            originalParts.forEachIndexed { index, part ->
                when {
                    index == editedTextIndex -> {
                        if (text.isNotEmpty()) {
                            merged.add((part as UIMessagePart.Text).copy(text = text))
                        }
                    }

                    part is UIMessagePart.Text && !isNonEditorTextPart(part) -> {
                        if (part.text.isNotEmpty()) {
                            merged.add(part)
                        }
                    }

                    else -> {
                        val currentIndex = contentSlots.indexOf(index)
                        if (currentIndex >= 0) {
                            merged.addAll(messageContent[currentIndex].expandSticker())
                        }
                    }
                }
            }
            if (editedTextIndex < 0 && text.isNotBlank()) {
                merged.add(0, UIMessagePart.Text(text))
            }
            // Newly added attachments and cards are appended in insertion order.
            messageContent.forEachIndexed { index, part ->
                if (contentSlots.getOrNull(index) == null) merged.addAll(part.expandSticker())
            }
            return merged
        }
        val expanded = messageContent.flatMap { it.expandSticker() }
        return if (text.isBlank()) expanded else listOf(UIMessagePart.Text(text)) + expanded
    }

    fun isEmpty(): Boolean {
        return getContents().isEmptyInputMessage()
    }

    fun addOriginalSticker(uri: Uri, name: String) {
        messageContent = messageContent + UIMessagePart.Image(uri.toString()).withStickerName(name)
    }

    fun addUrlSticker(name: String, url: String): Boolean {
        val markdown = buildStickerMarkdown(name, url) ?: return false
        messageContent = messageContent + UIMessagePart.Text(markdown)
        return true
    }

    fun stickerDisplayNameFor(imageUrl: String): String? = messageContent.firstNotNullOfOrNull {
        if (it is UIMessagePart.Image && it.url == imageUrl) it.stickerName() else null
    }

    fun addImages(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Image(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addVideos(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Video(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addAudios(uris: List<Uri>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach { uri ->
            newMessage.add(UIMessagePart.Audio(uri.toString()))
        }
        messageContent = newMessage
    }

    fun addFiles(uris: List<UIMessagePart.Document>) {
        val newMessage = messageContent.toMutableList()
        uris.forEach {
            newMessage.add(it)
        }
        messageContent = newMessage
    }

    /**
     * 仅删除当前输入组件临时新增的本地文件。
     * 编辑历史消息时，原有附件不在这里删除，由会话层统一做差异清理。
     */
    fun shouldDeleteFileOnRemove(part: UIMessagePart): Boolean {
        val url = part.attachmentUrlOrNull() ?: return false
        if (!url.startsWith("file:")) return false
        if (messageContent.any { it.attachmentUrlOrNull() == url }) return false
        return !isEditing() || url !in editingAttachmentUrls
    }

    private fun UIMessagePart.attachmentUrlOrNull(): String? {
        return when (this) {
            is UIMessagePart.Image -> this.url
            is UIMessagePart.Video -> this.url
            is UIMessagePart.Audio -> this.url
            is UIMessagePart.Document -> this.url
            else -> null
        }
    }
}
