package me.rerere.rikkahub.ui.pages.gongdu

import me.rerere.rikkahub.data.reading.ReadAnnotation
import me.rerere.rikkahub.data.reading.ReadChapter
import me.rerere.rikkahub.data.reading.ReadReply
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadHighlightSelectionTest {
    @Test fun removingHighlightTargetsOnlyPlainHumanMarks() {
        val selection = ReadParagraphSelection("book", 0, 0, "第一章", "0123456789", 3, 4)
        val mark = ReadAnnotation("mark", "book", 0, 0, 1, 6, "12345", "", "chat", "a")
        val annotations = listOf(
            mark.copy(id = "note", note = "保留这条笔记"),
            mark.copy(id = "thread", replies = listOf(ReadReply("保留这条回复", "a"))),
            mark.copy(id = "assistant", author = "assistant"),
            mark,
        )
        assertEquals(listOf(mark), findOverlappingReadHighlights(selection, annotations))
    }

    @Test fun singleVisibleContinuationKeepsPageAndOriginalOffsets() {
        val page = ReadPageFragment(0, 500, 700)
        val chapter = ReadChapter("第一章", listOf("前".repeat(500) + "中".repeat(200) + "末".repeat(200)))
        val selection = buildPagedReadSelection("book", 0, chapter, listOf(page), page, 503, 505)
        assertEquals(500, selection.segments.single().sourceStart)
        assertEquals("中".repeat(200), selection.selectionText)
        assertEquals(3, selection.selectionStart)
        assertEquals(5, selection.selectionEnd)
        assertEquals(listOf(ReadParagraphPiece(0, 502, 699)), selection.resolveRange(2, 199)?.pieces)
    }
}
