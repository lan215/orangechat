package me.rerere.rikkahub.data.service

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

private const val POSTCARD_TOOL = "get_postcard_image"

/** Keep the authorized receipt with each selected image. URLs alone do not identify a server or call. */
internal data class ProactivePostcard(val source: UIMessagePart.Tool, val image: UIMessagePart.Image)

/** A tool card can render its own images, independently of the explicit attachments. */
internal fun UIMessagePart.Tool.forPublishedPostcards(selected: List<ProactivePostcard>): UIMessagePart.Tool? {
    if (!toolName.startsWith("mcp_") || ToolNaming.toDisplayName(toolName) != POSTCARD_TOOL) return this
    val match = selected.firstOrNull { it.source == this } ?: return null
    // One postcard renders below its tool. Promote a set to top-level images so everyday chat
    // can see them and standard chat doesn't also show a strip of duplicate tool thumbnails.
    val standaloneIndex = if (selected.size == 1) output.indexOf(match.image) else -1
    val sharedOutput = output.filterIndexed { index, part ->
        part !is UIMessagePart.Image || index == standaloneIndex
    }
    return if (sharedOutput.isEmpty()) null else copy(output = sharedOutput)
}

/** Share a deliberately selected postcard already returned by any authorized MCP server of this assistant. */
internal fun proactivePostcardImages(
    messages: List<UIMessage>,
    runMessageIds: Set<Uuid>,
    decision: ProactiveDecision,
    currentSettings: Settings,
    assistantId: Uuid,
    manual: Boolean = false,
): List<ProactivePostcard> {
    if (!decision.shouldSend || decision.silentActivity || !decision.sharePostcard || decision.message.isBlank()) return emptyList()
    val assistant = currentSettings.assistants.singleOrNull { it.id == assistantId } ?: return emptyList()
    val authorizedNames = assistant.mcpServers.flatMapTo(hashSetOf()) { serverId ->
        if (authorizedProactiveMcpTool(currentSettings, assistantId, serverId, POSTCARD_TOOL, manual = manual) != null) {
            ToolNaming.legacyMcpToolNames(serverId, POSTCARD_TOOL) +
                ToolNaming.buildMcpToolName(serverId, POSTCARD_TOOL)
        } else {
            emptySet()
        }
    }
    if (authorizedNames.isEmpty()) return emptyList()
    return messages.asSequence().filter { it.id in runMessageIds }.flatMap { it.getTools() }
        .filter { it.toolName in authorizedNames && it.isExecuted && it.executionCheckpointState == "completed" }
        .flatMap { tool -> tool.output.asSequence().filterIsInstance<UIMessagePart.Image>()
            .filter { it.url.isNotBlank() }.map { ProactivePostcard(tool, it) } }
        .distinctBy { it.image.url }.take(4).toList()
}
