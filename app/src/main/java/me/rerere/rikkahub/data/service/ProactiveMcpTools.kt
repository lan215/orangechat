package me.rerere.rikkahub.data.service

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.mcp.normalizeMcpArguments
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.ai.tools.loading.ToolCandidate
import me.rerere.rikkahub.data.ai.tools.loading.ToolCatalogBuilder
import me.rerere.rikkahub.data.datastore.Settings
import kotlin.uuid.Uuid

/**
 * Any enabled MCP tool on an enabled MCP server assigned to this assistant is available
 * during proactive runs, matching what the assistant sees in normal chat.
 */
internal fun authorizedProactiveMcpTool(
    settings: Settings,
    assistantId: Uuid,
    serverId: Uuid,
    toolName: String,
    manual: Boolean = false,
): McpTool? {
    val proactive = settings.proactiveMessageSetting
    if (!proactive.enabled || (!manual && proactive.globalPolicy.paused)) return null
    val assistant = settings.assistants.singleOrNull { it.id == assistantId } ?: return null
    if (serverId !in assistant.mcpServers) return null
    val server = settings.mcpServers.singleOrNull { it.id == serverId && it.commonOptions.enable } ?: return null
    return server.commonOptions.tools.singleOrNull { it.name == toolName && it.enable }
}

/** Wraps all assistant-enabled MCP tools as [ToolCandidate]s with live revocation checks. */
internal fun buildProactiveMcpToolCandidates(
    settings: Settings,
    assistantId: Uuid,
    availableTools: List<Pair<Uuid, McpTool>>,
    currentSettings: suspend () -> Settings,
    call: suspend (Uuid, String, JsonObject) -> List<UIMessagePart>,
    manual: Boolean = false,
): List<ToolCandidate> {
    val serversById = settings.mcpServers.associateBy { it.id }
    return availableTools.mapNotNull { (serverId, discovered) ->
        val tool = authorizedProactiveMcpTool(settings, assistantId, serverId, discovered.name, manual = manual)
            ?: return@mapNotNull null
        val wrapped = Tool(
            name = ToolNaming.buildMcpToolName(serverId, tool.name),
            description = tool.description.orEmpty(),
            legacyNames = ToolNaming.legacyMcpToolNames(serverId, tool.name),
            parameters = { tool.inputSchema },
            needsApproval = tool.needsApproval,
            execute = { args ->
                currentCoroutineContext().ensureActive()
                check(authorizedProactiveMcpTool(currentSettings(), assistantId, serverId, tool.name, manual = manual) != null) {
                    "主动消息或该 MCP 工具已关闭，未执行。"
                }
                currentCoroutineContext().ensureActive()
                call(serverId, tool.name, if (args is JsonObject) args else normalizeMcpArguments(args))
            },
        )
        ToolCatalogBuilder.mcpCandidate(
            serverId = serverId,
            serverName = serversById[serverId]?.commonOptions?.name.orEmpty(),
            rawName = tool.name,
            tool = wrapped,
        )
    }.distinctBy { it.tool.name }
}

/** Wraps all assistant-enabled MCP tools with live revocation checks before execution. */
internal fun buildProactiveMcpTools(
    settings: Settings,
    assistantId: Uuid,
    availableTools: List<Pair<Uuid, McpTool>>,
    currentSettings: suspend () -> Settings,
    call: suspend (Uuid, String, JsonObject) -> List<UIMessagePart>,
    manual: Boolean = false,
): List<Tool> = buildProactiveMcpToolCandidates(
    settings = settings,
    assistantId = assistantId,
    availableTools = availableTools,
    currentSettings = currentSettings,
    call = call,
    manual = manual,
).map { it.tool }

internal fun selectProactiveToolCandidates(
    candidates: List<ToolCandidate>,
    authorizedMcp: List<ToolCandidate>,
): List<ToolCandidate> = (
    candidates.filter { isProactiveToolAllowed(it.tool.name) && !it.tool.name.startsWith("mcp_") } +
        authorizedMcp.filter { isProactiveToolAllowed(it.tool.name) }
    ).distinctBy { it.tool.name }

/**
 * Filter candidate tools for proactive execution:
 * - Drops foreground-only HITL and high-risk system control tools ([PROACTIVE_BLOCKED_TOOLS]).
 * - Replaces bare `mcp_*` entries from [candidates] with the live-checked [authorizedMcp] wrappers.
 * - Preserves all enabled plugins (`plg_*`), image generation, TTS, memory, local moments, etc.
 */
internal fun selectProactiveTools(candidates: List<Tool>, authorizedMcp: List<Tool>): List<Tool> =
    (candidates.filter { isProactiveToolAllowed(it.name) && !it.name.startsWith("mcp_") } +
        authorizedMcp.filter { isProactiveToolAllowed(it.name) }).distinctBy { it.name }
