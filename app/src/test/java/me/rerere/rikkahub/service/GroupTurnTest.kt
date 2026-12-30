package me.rerere.rikkahub.service

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class GroupTurnTest {
    private val a = Assistant(name = "A")
    private val b = Assistant(name = "B")
    private val card = Assistant(name = "Room", groupMembers = listOf(a.id, b.id),
        groupEpochs = mapOf(a.id to Uuid.random(), b.id to Uuid.random()))
    private val user = UIMessage.user("hi").copy(groupAudience = card.audience())
    private val first = UIMessage.assistant("first").copy(groupAudience = card.audience(), groupSpeaker = a.id, groupSpeakerName = "A")

    @Test fun cardsAndMembersSerializeAsOrdinaryAssistants() {
        val restored = Json.decodeFromString<Assistant>(Json.encodeToString(card))
        assertEquals(card, restored)
        assertNull(Json.decodeFromString<Assistant>("{}").groupMembers)
        assertNull(a.audience())
        assertEquals(first, Json.decodeFromString<UIMessage>(Json.encodeToString(first)))
    }

    @Test fun correctSpeakerWithoutPrivateMessages() {
        val history = listOf(UIMessage.user("private"), user, first)
        val left = groupHistory(history, card, a)
        val right = groupHistory(history, card, b)
        assertEquals(2, left.size)
        assertEquals(2, right.size)
        assertEquals(MessageRole.ASSISTANT, left.last().role)
        assertEquals(MessageRole.USER, right.last().role)
        assertTrue(right.last().toText().contains("A"))
        assertTrue(right.none { it.groupSpeaker != null || it.groupAudience != null })
    }

    @Test fun orderDoesNotChangeVisibilityButRejoiningDoes() {
        val reordered = card.copy(groupMembers = listOf(b.id, a.id))
        assertEquals(2, groupHistory(listOf(user, first), reordered, b).size)
        val rejoined = card.copy(groupEpochs = card.groupEpochs + (b.id to Uuid.random()))
        assertTrue(groupHistory(listOf(user, first), rejoined, b).isEmpty())
        assertTrue(runCatching { groupHistory(listOf(user), card, Assistant()) }.isFailure)
    }

    @Test fun regularConversationNodesSupportPerSpeakerRegenerationAndSeparateThreads() {
        val node = first.toMessageNode()
        val thread = Conversation(assistantId = card.id, messageNodes = listOf(user.toMessageNode(), node))
        val replacement = first.copy(id = Uuid.random())
        val after = thread.updateCurrentMessages(listOf(replacement), mapOf(replacement.id to node.id))
        assertEquals(2, after.messageNodes.size)
        assertEquals(2, after.messageNodes.last().messages.size)
        assertEquals(replacement, after.currentMessages.last())
        assertTrue(Conversation(assistantId = card.id, messageNodes = emptyList()).currentMessages.isEmpty())
    }
}
