package me.rerere.rikkahub.data.files

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

internal fun UIMessagePart.attachmentUrl(): String? = when (this) {
    is UIMessagePart.Image -> url
    is UIMessagePart.Document -> url
    is UIMessagePart.Audio -> url
    is UIMessagePart.Video -> url
    else -> null
}

/** Preserve message identity, text, tool calls and alternative branches, even if all media is removed. */
internal fun filterAttachments(
    messages: List<UIMessage>,
    keep: (UIMessagePart) -> Boolean,
): List<UIMessage> {
    fun filter(parts: List<UIMessagePart>, userMessage: Boolean = false): List<UIMessagePart> {
        var changed = false
        var removedCaption = -1
        val result = parts.mapIndexedNotNull { index, part ->
            if (index == removedCaption) return@mapIndexedNotNull null
            if (part.attachmentUrl() != null && !keep(part)) {
                changed = true
                if (userMessage && part is UIMessagePart.Image &&
                    part.pairedStickerName(parts.getOrNull(index + 1)) != null
                ) {
                    removedCaption = index + 1
                }
                null
            } else if (part is UIMessagePart.Tool) {
                val output = filter(part.output)
                if (output === part.output) part else {
                    changed = true
                    // An empty output means "not executed" to the tool runner. Keep completed tools completed.
                    part.copy(output = output.ifEmpty { listOf(UIMessagePart.Text("[附件已移除]")) })
                }
            } else part
        }
        return if (changed) result else parts
    }
    var changed = false
    val result = messages.map { message ->
        val parts = filter(message.parts, userMessage = message.role == MessageRole.USER)
        val records = message.groupReceipts.map { receipt ->
            val output = filter(receipt.output)
            if (output === receipt.output) receipt else receipt.copy(output = output)
        }
        if (parts === message.parts && records == message.groupReceipts) message else {
            changed = true
            message.copy(parts = parts, groupReceipts = records)
        }
    }
    return if (changed) result else messages
}

internal fun hasAttachmentParts(messages: List<UIMessage>): Boolean {
    fun hasInParts(parts: List<UIMessagePart>): Boolean {
        for (part in parts) {
            if (part.attachmentUrl() != null) return true
            if (part is UIMessagePart.Tool && hasInParts(part.output)) return true
        }
        return false
    }
    for (message in messages) {
        if (hasInParts(message.parts) || message.groupReceipts.any { hasInParts(it.output) }) return true
    }
    return false
}

internal fun attachmentUrls(messages: List<UIMessage>): Set<String> = buildSet {
    fun visit(parts: List<UIMessagePart>) {
        parts.forEach { part ->
            part.attachmentUrl()?.let { add(it) }
            if (part is UIMessagePart.Tool) visit(part.output)
        }
    }
    messages.forEach { msg -> visit(msg.parts); msg.groupReceipts.forEach { visit(it.output) } }
}
