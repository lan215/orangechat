package me.rerere.rikkahub.data.ai.transformers

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.tts.model.SpeechMarkup

/** Clean displayed/history words while retaining exact per-sentence delivery for calls and replay. */
object SpeechOutputTransformer : OutputMessageTransformer {
    override suspend fun visualTransform(ctx: TransformerContext, messages: List<UIMessage>): List<UIMessage> =
        messages.mapIndexed { index, message ->
            speechTranscript(message, streaming = ctx.streamingPreview && index == messages.lastIndex)
        }

    override suspend fun onGenerationFinish(ctx: TransformerContext, messages: List<UIMessage>): List<UIMessage> =
        messages.map(::speechTranscript)
}

internal fun speechTranscript(message: UIMessage, streaming: Boolean = false, trim: Boolean = false): UIMessage {
    if (message.role != MessageRole.ASSISTANT) return message
    var updated: MutableList<UIMessagePart>? = null
    message.parts.forEachIndexed { index, part ->
        if (part !is UIMessagePart.Text) return@forEachIndexed
        if (part.text.none { it == '[' || it == '(' || it == '<' }) return@forEachIndexed
        val transcript = SpeechMarkup.transcript(part.text, streaming && index == message.parts.lastIndex)
        val words = if (trim) transcript.trim() else transcript
        if (words == part.text) return@forEachIndexed
        val parts = updated ?: message.parts.toMutableList().also { updated = it }
        parts[index] = part.copy(
            text = words,
            metadata = JsonObject(part.metadata.orEmpty() + (SpeechMarkup.SOURCE_METADATA to JsonPrimitive(part.text))),
        )
    }
    return updated?.let { message.copy(parts = it) } ?: message
}

fun UIMessage.speechText(streaming: Boolean = false): String = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") {
    val source = (it.metadata?.get(SpeechMarkup.SOURCE_METADATA) as? JsonPrimitive)?.content
    // Editing the visible words invalidates old delivery; never replay a stale hidden sentence.
    source?.takeIf { raw ->
        val words = SpeechMarkup.transcript(raw)
        // A proactive reply trims whitespace exposed by a leading or trailing delivery tag.
        // While a tag is arriving, keep the same raw offset for audio already enqueued.
        words == it.text || words.trim() == it.text ||
            (streaming && SpeechMarkup.transcript(raw, streaming = true) == it.text)
    } ?: it.text
}
