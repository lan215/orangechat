package me.rerere.rikkahub.service

import me.rerere.ai.ui.CallTranscriptEntry
import me.rerere.tts.model.SpeechMarkup

/** Per-call, per-utterance snapshots; streaming revisions replace one line instead of duplicating it. */
internal class VoiceCallTranscript {
    private val lines = linkedMapOf<String, CallTranscriptEntry>()
    @Synchronized fun record(
        key: String, role: String, speaker: String, text: String, now: Long = System.currentTimeMillis(),
        streaming: Boolean = false,
    ) {
        val words = (if (role == "assistant") SpeechMarkup.transcript(text, streaming) else text).trim()
        if (words.isNotEmpty()) lines[key] = CallTranscriptEntry(role, speaker, words, lines[key]?.timestampMillis ?: now)
    }
    @Synchronized fun snapshot(): List<CallTranscriptEntry> = lines.values.toList()
    @Synchronized fun clear() = lines.clear()
}
