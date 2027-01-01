package me.rerere.rikkahub.data.service

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.withExecutionCheckpoint
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.message.MessagePartBlock
import me.rerere.rikkahub.ui.components.message.ThinkingStep
import me.rerere.rikkahub.ui.components.message.groupMessageParts
import me.rerere.rikkahub.ui.components.message.singleDisplayedToolImage
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class ProactivePostcardAttachmentTest {
    private val serverId = Uuid.random()
    private val assistant = Assistant(mcpServers = setOf(serverId))
    private val settings = Settings(
        forceConfirmToolCalls = true,
        assistants = listOf(assistant),
        proactiveMessageSetting = ProactiveMessageSetting(enabled = true),
        mcpServers = listOf(McpServerConfig.StreamableHTTPServer(id = serverId,
            commonOptions = McpCommonOptions(tools = listOf(McpTool(name = "get_postcard_image"))),
            url = "https://example.invalid/mcp")),
    )
    private val postcard = UIMessagePart.Image("file:///app/cache/postcard.png")
    private val decision get() = parseProactiveDecision("[POSTCARD]\n[CONTACT] 把海边这张寄给你。", false)
    private fun receipt(server: Uuid = serverId, name: String = "get_postcard_image", status: String = "completed",
                        output: List<UIMessagePart> = listOf(postcard)) = UIMessage(role = MessageRole.ASSISTANT,
        parts = listOf(UIMessagePart.Tool("postcard-call", ToolNaming.buildMcpToolName(server, name),
            """{"card_id":42}""", output = output).withExecutionCheckpoint(status)))
    private fun images(messages: List<UIMessage>, allowedIds: Set<Uuid> = messages.map { it.id }.toSet(),
                       choose: ProactiveDecision = decision, latest: Settings = settings) = proactivePostcardImages(
        messages, allowedIds, choose, latest, assistant.id)

    private fun publish(
        receipt: UIMessage,
        choice: ProactiveDecision = decision,
        latest: Settings = settings,
    ): UIMessage {
        val last = UIMessage.assistant(choice.message)
        val turns = listOf(receipt, last)
        return buildProactivePublishedMessage(
            turns, setOf(receipt.id, last.id), last, choice.message, images(turns, choose = choice, latest = latest),
        )
    }

    private fun displayedImages(message: UIMessage) = message.parts.groupMessageParts().flatMap { block ->
        when (block) {
            is MessagePartBlock.ToolImageBlock -> listOf(block.image)
            is MessagePartBlock.ContentBlock -> listOfNotNull(block.part as? UIMessagePart.Image)
            // Standard chat shows the remaining tool thumbnails as well as standalone images.
            is MessagePartBlock.ThinkingBlock -> block.steps.filterIsInstance<ThinkingStep.ToolStep>()
                .map { it.tool }.filter { it.singleDisplayedToolImage() == null }
                .flatMap { it.output.filterIsInstance<UIMessagePart.Image>() }
            else -> emptyList()
        }
    }

    @Test fun multipleSharedPostcardsAppearOnceIncludingStandardToolThumbnails() {
        for (size in 2..4) {
            val cards = (1..size).map { UIMessagePart.Image("file:///app/cache/card-$it.png") }
            val message = publish(receipt(output = listOf(UIMessagePart.Text("海边")) + cards))
            assertEquals(cards, displayedImages(message))
            assertEquals(cards, message.parts.filterIsInstance<UIMessagePart.Image>())
        }
    }

    @Test fun sameUrlOnAnotherServerCannotStealTheAuthorizedReceipt() {
        val other = receipt(server = Uuid.random(), output = listOf(UIMessagePart.Text("未授权回执"), postcard))
            .getTools().single().copy(toolCallId = "other")
        val allowed = receipt(output = listOf(UIMessagePart.Text("已授权回执"), postcard)).getTools().single()
        for (first in listOf(other, other.copy(toolCallId = allowed.toolCallId))) {
            val message = publish(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(first, allowed)))
            assertEquals(listOf(allowed), message.getTools())
            assertEquals(listOf(postcard), displayedImages(message))
        }
    }

    @Test fun multipleReceiptsKeepSelectedOrderAndOnlyTheirAuthorizedText() {
        val more = UIMessagePart.Image("file:///app/cache/second.png")
        val first = receipt(output = listOf(postcard)).getTools().single().copy(
            toolName = ToolNaming.legacyMcpToolNames(serverId, "get_postcard_image").first(),
        )
        val second = receipt(output = listOf(UIMessagePart.Text("第二张"), postcard, more))
            .getTools().single().copy(toolCallId = "second")
        val revoked = second.copy(
            toolName = ToolNaming.buildMcpToolName(Uuid.random(), "get_postcard_image"),
            output = listOf(UIMessagePart.Text("不应展示"), more),
        )
        val merged = publish(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(first, revoked, second)))
        assertEquals(listOf(postcard, more), displayedImages(merged))
        assertEquals(listOf(second.copy(output = listOf(UIMessagePart.Text("第二张")))), merged.getTools())
    }

    @Test fun unsharedOrRevokedPostcardsNeverAppearViaToolCards() {
        val ordinary = parseProactiveDecision("[CONTACT] 到啦。", false)
        val revoked = settings.copy(assistants = listOf(assistant.copy(mcpServers = emptySet())))
        for (message in listOf(
            publish(receipt(), choice = ordinary),
            publish(receipt(), latest = revoked),
            publish(receipt(status = "failed")),
            publish(receipt(output = listOf(postcard, postcard)), choice = ordinary),
        )) {
            assertTrue(displayedImages(message).isEmpty())
            assertTrue(message.getTools().flatMap { it.output }.none { it is UIMessagePart.Image })
        }
    }

    @Test fun sharedPostcardsAreDisplayedOnceAndOtherToolImagesRemainVisible() {
        assertEquals(listOf(postcard), displayedImages(publish(receipt())))
        val embedded = UIMessagePart.Image("data:image/png;base64,Y2FyZA==")
        assertEquals(listOf(embedded), displayedImages(publish(receipt(output = listOf(embedded)))))
        assertEquals(listOf(postcard), displayedImages(publish(receipt(output = listOf(postcard, postcard)))))
        assertEquals(listOf(postcard), displayedImages(publish(receipt(name = "generate_image"))))
        val cards = (1..5).map { UIMessagePart.Image("file:///app/cache/card-$it.png") }
        val limited = publish(receipt(output = cards))
        assertEquals(cards.take(4), displayedImages(limited))
        assertFalse(limited.getTools().flatMap { it.output }.contains(cards.last()))
    }

    @Test fun `explicit contact shares already returned postcard with control markers removed`() {
        assertEquals("把海边这张寄给你。", decision.message)
        assertTrue(decision.sharePostcard)
        assertEquals(listOf(postcard), images(listOf(receipt(output = listOf(postcard, postcard)))).map { it.image })
    }

    @Test fun `silence missing body legacy contact and contact cap cannot share`() {
        listOf("[POSTCARD]\n[SILENT]", "[CONTACT]\n[POSTCARD]", "[POSTCARD]\n一张图片。", "[CONTACT] 一张图片。")
            .forEach { raw ->
                val choice = parseProactiveDecision(raw, "", false, alwaysRespond = true)
                assertFalse(raw, choice.sharePostcard)
                assertTrue(images(listOf(receipt()), choose = choice).isEmpty())
            }
        assertTrue(images(listOf(receipt()), choose = limitProactiveContact(decision, false)).isEmpty())
    }

    @Test fun `unassigned servers other tools history and unfinished returns cannot attach images`() {
        val history = receipt()
        val calls = listOf(receipt(server = Uuid.random()), receipt(name = "activity_history"),
            receipt(name = "generate_image"), receipt(status = "failed"), receipt(status = "started"),
            receipt(output = listOf(UIMessagePart.Text("no image"))))
        assertTrue(images(calls + history, calls.map { it.id }.toSet()).isEmpty())
    }

    @Test fun `revoked proactive or server authorization prevents sharing an earlier postcard receipt`() {
        val disabled = settings.copy(proactiveMessageSetting = settings.proactiveMessageSetting.copy(enabled = false))
        assertTrue(images(listOf(receipt()), latest = disabled).isEmpty())
        val unassigned = settings.copy(assistants = listOf(assistant.copy(mcpServers = emptySet())))
        assertTrue(images(listOf(receipt()), latest = unassigned).isEmpty())
    }

    @Test fun `quoted inline marker is not a request to share a postcard`() {
        val choice = parseProactiveDecision("[CONTACT] 这个字样 [POSTCARD] 只是说明。", false)
        assertFalse(choice.sharePostcard)
        assertTrue(images(listOf(receipt()), choose = choice).isEmpty())
    }
}
