package me.rerere.rikkahub.data.ai.transformers

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.service.queuedReplyText
import me.rerere.rikkahub.service.queuedSpeechReplyText
import me.rerere.tts.model.SpeechMarkup
import org.junit.Assert.*
import org.junit.Test

class SpeechOutputTransformerTest {
    @Test fun `ElevenLabs controls stay in replay but never in assistant words or streaming prefixes`() {
        val raw = "[whispers]你好[long pause]呀[laughs]。"
        val displayed = speechTranscript(UIMessage.assistant(raw))
        assertEquals("你好呀。", displayed.toText())
        assertEquals(raw, displayed.speechText())
        assertEquals(displayed, speechTranscript(displayed))
        for (tail in listOf("[[vo", "[[/voi", "<#0.")) {
            assertEquals("你好", speechTranscript(UIMessage.assistant("你好$tail")).toText())
        }
        val user = UIMessage.user(raw)
        assertEquals(user, speechTranscript(user))
        for (tail in listOf("[", "[s", "[whisp", "[short pa", "[[v", "(lau", "<#0.")) {
            assertEquals("你好", speechTranscript(UIMessage.assistant("你好$tail"), streaming = true).toText())
        }
        assertEquals("你好[", speechTranscript(UIMessage.assistant("你好[")).toText())
        assertEquals("你好[1]", speechTranscript(UIMessage.assistant("你好[1]")).toText())
    }

    @Test fun `finished text keeps literal suffixes and a preview only hides the active part`() {
        val message = UIMessage.assistant("").copy(parts = listOf(
            UIMessagePart.Text("logs[slow"),
            UIMessagePart.Text("[whispers]next[sad"),
        ))
        fun words(value: UIMessage) = value.parts.filterIsInstance<UIMessagePart.Text>().map { it.text }
        assertEquals(listOf("logs[slow", "next"), words(speechTranscript(message, streaming = true)))
        val finished = speechTranscript(message)
        assertEquals(listOf("logs[slow", "next[sad"), words(finished))
        assertEquals("logs[slow\n[whispers]next[sad", finished.speechText())
    }

    @Test fun `partial directions never shift the speech queue offset during a call`() {
        val user = UIMessage.user("hi")
        val spoken = "[whispers]你好。"
        for (tail in listOf("[s", "[short pause]再见", "(la", "(laughs)再见")) {
            val preview = speechTranscript(UIMessage.assistant(spoken + tail), streaming = true)
            val queued = queuedSpeechReplyText(listOf(user, preview), user.id, streaming = true)
            assertEquals(spoken + tail, queued)
            assertEquals(spoken, queued.take(SpeechMarkup.streamPrefixLength(queued)))
        }
    }

    @Test fun `chat and external transcript stay clean while call and replay keep sentence controls`() {
        val raw = "[[voice emotion=happy speed=0.9 pitch=-2]]你好(laughs)<#0.3#>呀。[[/voice]]"
        val message = speechTranscript(UIMessage.assistant(raw))
        assertEquals("你好呀。", message.toText())
        assertEquals(raw, message.speechText())
        assertEquals(message, speechTranscript(message))
        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(message))
        assertEquals("你好呀。", restored.toText())
        assertEquals(raw, restored.speechText())
        val user = UIMessage.user("你好")
        val nextUser = UIMessage.user("下一条")
        val messages = listOf(user, restored, nextUser, UIMessage.assistant("别的回复"))
        assertEquals("你好呀。", queuedReplyText(messages, user.id))
        assertEquals(raw, queuedSpeechReplyText(messages, user.id))
    }

    @Test fun `editing displayed text invalidates hidden old speech`() {
        val message = speechTranscript(UIMessage.assistant("[[voice emotion=happy]]旧话。[[/voice]]"))
        val part = message.parts.filterIsInstance<UIMessagePart.Text>().single()
        val edited = message.copy(parts = listOf(part.copy(text = "新话。")))
        assertEquals("新话。", edited.speechText())
    }

    @Test fun `user literal control syntax is never transformed`() {
        val user = UIMessage.user("[[voice emotion=happy]]示例。[[/voice]]")
        assertEquals(user, speechTranscript(user))
    }
}
