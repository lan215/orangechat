package me.rerere.rikkahub.service

import org.junit.Assert.*
import org.junit.Test

class VoiceCallTranscriptTest {
    @Test fun interruptedAssistantDoesNotLeavePartialDirectionsInTheCallLog() {
        val log = VoiceCallTranscript()
        log.record("u", "user", "我", "示例[s")
        log.record("a", "assistant", "对方", "晚安[s", streaming = true)
        log.record("b", "assistant", "对方", "再见(la", streaming = true)
        assertEquals(listOf("示例[s", "晚安", "再见"), log.snapshot().map { it.text })
        log.record("b", "assistant", "对方", "再见(la", streaming = false)
        assertEquals("再见(la", log.snapshot().last().text)
    }

    @Test fun streamingRevisionsKeepOneLineWithOriginalTimeAndName() {
        val log = VoiceCallTranscript()
        log.record("u1", "user", "严槿", "你好", 100)
        log.record("a1", "assistant", "南枳", "你好", 200)
        log.record("a1", "assistant", "南枳", "你好，我在。", 250)
        assertEquals(2, log.snapshot().size)
        assertEquals("你好，我在。", log.snapshot()[1].text)
        assertEquals(200L, log.snapshot()[1].timestampMillis)
    }
    @Test fun completedSnapshotRemainsSeparateFromNextCall() {
        val log = VoiceCallTranscript()
        log.record("u1", "user", "严槿", "第一通", 100)
        log.record("empty", "assistant", "南枳", " ", 110)
        val first = log.snapshot()
        log.clear()
        log.record("u2", "user", "严槿", "第二通", 200)
        assertEquals(listOf("第一通"), first.map { it.text })
        assertEquals(listOf("第二通"), log.snapshot().map { it.text })
    }
}
