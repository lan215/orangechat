package me.rerere.rikkahub.data.service

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

private const val POSTCARD_TOOL = "get_postcard_image"

/** A tool card can render its own images, independently of the explicit attachments. */
internal fun UIMessagePart.Tool.forPublishedPostcards(remainingUrls: MutableSet<String>): UIMessagePart.Tool? {
    if (!toolName.startsWith("mcp_") || ToolNaming.toDisplayName(toolName) != POSTCARD_TOOL) return this
    if (executionCheckpointState != "completed") return null
    val sharedOutput = output.filter { it !is UIMessagePart.Image || remainingUrls.remove(it.url) }
    return if (sharedOutput.any { it is UIMessagePart.Image }) copy(output = sharedOutput) else null
}

/** Share a deliberately selected postcard already returned by any authorized MCP server of this assistant. */
internal fun proactivePostcardImages(
    messages: List<UIMessage>,
    runMessageIds: Set<Uuid>,
    decision: ProactiveDecision,
    currentSettings: Settings,
    assistantId: Uuid,
    manual: Boolean = false,
): List<UIMessagePart.Image> {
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
        .flatMap { it.output.filterIsInstance<UIMessagePart.Image>() }
        .filter { it.url.isNotBlank() }.distinctBy { it.url }.take(4).toList()
}
