package me.rerere.rikkahub.service

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.GroupReceipt
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.tools.ToolNaming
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

    @Test fun sameToolNameNeverGrantsAnotherMembersBinding() {
        val spec = McpTool(name = "read")
        val opts = McpCommonOptions(tools = listOf(spec))
        val left = McpServerConfig.SseTransportServer(commonOptions = opts)
        val right = McpServerConfig.SseTransportServer(commonOptions = opts)
        val servers = listOf(left, right)
        val alice = a.copy(mcpServers = setOf(left.id))
        val bob = b.copy(mcpServers = setOf(right.id))
        assertTrue(groupAllows(alice, servers, left.id, "read"))
        assertFalse(groupAllows(bob, servers, left.id, "read"))
        assertTrue(groupAllows(bob, servers, right.id, "read"))
        assertFalse(groupAllows(alice, servers, right.id, "read"))
        assertFalse(groupAllows(a, servers, left.id, "read"))
        assertFalse(groupAllows(alice, listOf(left.copy(commonOptions = opts.copy(enable = false))), left.id, "read"))
        val off = opts.copy(tools = listOf(spec.copy(enable = false)))
        assertFalse(groupAllows(alice, listOf(left.copy(commonOptions = off)), left.id, "read"))
    }

    @Test fun onlyPublicTextReachesNextSpeaker() {
        val raw = UIMessagePart.Tool("id", "read", "{}", listOf(UIMessagePart.Text("private receipt")))
        val public = groupPublicParts("answer", listOf(UIMessagePart.Image("file:///example.png")))
        assertEquals(2, public.size)
        val next = groupHistory(listOf(user, first.copy(parts = public + raw)), card, b).last()
        assertTrue(next.toText().contains("answer"))
        assertFalse(next.toText().contains("private receipt"))
        assertTrue(next.parts.all { it is UIMessagePart.Text })
    }

    @Test fun gallerySignatureAndRepeatGuardArePerSpeaker() {
        val name = ToolNaming.buildPluginToolName("com.orangechat.plugin.photo-gallery", "comment_photo")
        val args = signedGroupArguments(name, JsonObject(mapOf("author" to JsonPrimitive("B"))), "A")
        assertEquals(JsonPrimitive("A"), args["author"])
        val call = UIMessagePart.Tool("one", name, args.toString())
        val guard = GroupCallGuard()
        assertTrue(guard.claim(call, args))
        assertFalse(guard.claim(call, args))
        assertFalse(guard.claim(call.copy(toolCallId = "two"), args))
        assertTrue(GroupCallGuard().claim(call, args))
    }

    @Test fun firstApprovalDecisionWinsAndDoesNotReachNextSpeaker() = runBlocking {
        val firstRequest = GroupToolPrompt("A", "read")
        val nextRequest = GroupToolPrompt("B", "read")
        firstRequest.decide(false)
        firstRequest.decide(true)
        nextRequest.decide(true)
        assertFalse(firstRequest.await())
        assertTrue(nextRequest.await())
    }

    private val gallery = groupPluginKey("com.orangechat.plugin.photo-gallery")
    private fun record(mode: String) = GroupReceipt(gallery, mode, "查看照片", """{"query":"ARG_MARK"}""",
        listOf(UIMessagePart.Text("RESULT_MARK"), UIMessagePart.Image("file:///mock-photo.jpg")), "done")
    private fun room(mode: String) = card.copy(groupToolVisibility = mapOf(gallery to mode))

    @Test fun privateReceiptNeverOpensWhenRuleIsRelaxedOrMemberRejoins() {
        val line = first.copy(groupReceipts = listOf(record("private")))
        val restored = Json.decodeFromString<UIMessage>(Json.encodeToString(line))
        assertEquals(line, restored)
        val other = groupHistory(listOf(user, restored), room("public"), b, true).last()
        assertTrue(other.toText().contains("first"))
        assertFalse(Json.encodeToString(other).contains("MARK"))
        assertFalse(other.toText().contains("查看照片"))
        assertTrue(other.groupReceipts.isEmpty())
        assertTrue(other.parts.none { it is UIMessagePart.Image })
        val owner = groupHistory(listOf(user, restored), room("private"), a, true).last()
        assertTrue(owner.toText().contains("RESULT_MARK"))
        val rejoin = card.copy(groupEpochs = card.groupEpochs + (a.id to Uuid.random()))
        assertTrue(groupProjection(restored, rejoin, a).isEmpty())
    }

    @Test fun actionOnlyDoesNotLeakIntoPromptOrAttachmentBrowser() {
        for (modes in listOf("action" to "public", "public" to "action", "action" to "action")) {
            val line = first.copy(groupReceipts = listOf(record(modes.first)))
            val group = room(modes.second)
            val other = groupHistory(listOf(user, line), group, b, true).last()
            assertTrue(other.toText().contains("查看照片"))
            assertFalse(Json.encodeToString(other).contains("MARK"))
            assertTrue(other.parts.none { it is UIMessagePart.Image })
            assertTrue(groupProjection(line, group, b, forAttachments = true).none { it is UIMessagePart.Image })
        }
    }

    @Test fun publicImagesAndArgumentsReachVisionNotTextOnlyAndNeverBecomeToolCalls() {
        val line = first.copy(groupReceipts = listOf(record("public")))
        val group = room("public")
        val other = groupHistory(listOf(user, line), group, b, true).last()
        assertTrue(other.toText().contains("ARG_MARK"))
        assertTrue(other.toText().contains("RESULT_MARK"))
        assertEquals(1, other.parts.filterIsInstance<UIMessagePart.Image>().size)
        assertTrue(other.getTools().isEmpty() && other.groupReceipts.isEmpty())
        assertTrue(groupProjection(line, group, b, true).any { it is UIMessagePart.Image })
        val plain = groupHistory(listOf(user, line), group, b).last()
        assertTrue(plain.parts.none { it is UIMessagePart.Image })
        assertTrue(plain.toText().contains("图片未传入模型"))
        val restricted = groupHistory(listOf(user, line), room("private"), b, true).last()
        assertFalse(restricted.toText().contains("查看照片"))
        assertTrue(restricted.parts.none { it is UIMessagePart.Image })
    }

    @Test fun sourceAndMemberKeysAreIndependentAndSurviveSerialization() {
        val server = Uuid.random()
        val left = groupMcpKey(card, a.id, server)
        val right = groupMcpKey(card, b.id, server)
        val group = card.copy(groupToolVisibility = mapOf(left to "private", right to "public"))
        assertEquals(group, Json.decodeFromString<Assistant>(Json.encodeToString(group)))
        val name = ToolNaming.buildMcpToolName(server, "read")
        assertEquals(left, groupSource(group, a.copy(mcpServers = setOf(server)), name))
        assertEquals("private", groupMode(group, left))
        assertEquals("public", groupMode(group, right))
        assertEquals("action", groupMode(card, right))
        assertEquals("private", groupMode(group, null))
        assertEquals(gallery, groupSource(group, b,
            ToolNaming.buildPluginToolName("com.orangechat.plugin.photo-gallery", "view_photo")))
        assertEquals("action", groupMode(group, gallery))
    }

    @Test fun failedAndRejectedCallsStayLocalAndImageLimitsUseNewestFirst() {
        val group = room("public")
        for (state in listOf("started", "denied")) {
            val line = first.copy(groupReceipts = listOf(record("public").copy(state = state)))
            assertEquals(listOf(UIMessagePart.Text("first")), groupProjection(line, group, b))
        }
        val one = first.copy(groupReceipts = listOf(record("public")))
        val two = first.copy(id = Uuid.random(), groupReceipts = listOf(record("public").copy(
            output = listOf(UIMessagePart.Image("file:///newest.jpg")))))
        val history = groupHistory(listOf(user, one, two), group, b.copy(maxContextImages = 1), true)
        assertEquals("file:///newest.jpg", history.flatMap { it.parts }.filterIsInstance<UIMessagePart.Image>().single().url)
    }

    @Test fun sharedPayloadOmitsKnownSensitiveFields() {
        val text = groupSharedText("""{"nested":{"api_key":"HIDDEN","ok":"shown"},"authorization":"HIDDEN"}""")
        assertFalse(text.contains("HIDDEN"))
        assertTrue(text.contains("shown"))
    }
}
