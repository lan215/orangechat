package me.rerere.rikkahub.data.service

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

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
        if (authorizedProactiveMcpTool(currentSettings, assistantId, serverId, "get_postcard_image", manual = manual) != null) {
            ToolNaming.legacyMcpToolNames(serverId, "get_postcard_image") +
                ToolNaming.buildMcpToolName(serverId, "get_postcard_image")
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
