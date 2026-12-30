package me.rerere.rikkahub.ui.pages.chat.groups

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import me.rerere.ai.core.MessageRole
import org.junit.Assert.*
import org.junit.Test

class GroupBookTest {
    private val card = GroupCard(name = "Test", members = listOf("a", "b"))
    private val one = GroupThread(groupId = card.id, name = "one")
    private val two = GroupThread(groupId = card.id, name = "two")
    private val book = GroupBook().saveCard(card).addThread(one).addThread(two)
    private val hello = GroupLine(name = "User", text = "Hello")

    @Test fun roundTripAndMemberPerspective() {
        val first = book.append(one.id, card, hello)
            .append(one.id, card, GroupLine(speaker = "a", name = "First", text = "Reply"))
        val restored = Json.decodeFromString<GroupBook>(Json.encodeToString(first))
        assertEquals(first, restored)
        assertTrue(restored.threads.single { it.id == two.id }.lines.isEmpty())
        val history = restored.threads.first()
        assertEquals(MessageRole.ASSISTANT, history.publicContext("a", 30).last().role)
        assertEquals(MessageRole.USER, history.publicContext("b", 30).last().role)
        assertTrue(history.publicContext("b", 30).last().toText().contains("First"))
    }

    @Test fun newAndRejoiningMembersCannotSeeEarlierTurns() {
        val next = card.copy(members = listOf("a", "c"))
        val changed = book.append(one.id, card, hello).saveCard(next)
        assertTrue(changed.threads.first().publicContext("c", 30).isEmpty())
        assertTrue(runCatching { changed.append(one.id, card, hello) }.isFailure)
        val again = changed.saveCard(card).append(one.id, card, GroupLine(name = "User", text = "new"))
        assertEquals(1, again.threads.first().publicContext("b", 30).size)
        assertEquals(2, again.threads.first().publicContext("a", 30).size)
    }

    @Test fun draftsNeverGoToModelAndForeignSpeakersAreRejected() {
        val local = book.append(one.id, card, hello.copy(localOnly = true))
        assertTrue(local.threads.first().publicContext("a", 30).isEmpty())
        assertTrue(runCatching { book.append(one.id, card, hello.copy(speaker = "other")) }.isFailure)
        assertTrue(runCatching { book.saveCard(card.copy(members = listOf("a", "a"))) }.isFailure)
    }
}
