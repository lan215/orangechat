package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ToolLoadingBaselineTest {
    private val model = Model(modelId = "baseline-test-model", abilities = listOf(ModelAbility.TOOL))

    private fun syntheticTool(name: String, desc: String, extraProps: Int = 4, sysPrompt: String = ""): Tool = Tool(
        name = name,
        description = desc,
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("description", "Action selector for $name")
                    })
                    for (i in 1..extraProps) {
                        put("param_$i", buildJsonObject {
                            put("type", "string")
                            put("description", "Detailed parameter $i documentation for $name explaining usage and bounds.")
                        })
                    }
                },
                required = listOf("action"),
            )
        },
        systemPrompt = { _, _ -> sysPrompt },
        execute = { emptyList() },
    )

    private fun buildRepresentative240Candidates(): List<ToolCandidate> = buildList {
        // 11 MCP servers (~187 tools)
        for (s in 1..11) {
            val serverId = Uuid.parse("00000000-0000-0000-0000-${s.toString().padStart(12, '0')}")
            val count = if (s <= 5) 20 else 14
            for (t in 1..count) {
                val raw = "op_${s}_$t"
                add(
                    ToolCatalogBuilder.mcpCandidate(
                        serverId = serverId,
                        serverName = if (s == 1) "乌有乡" else "MCP服务$s",
                        rawName = raw,
                        tool = syntheticTool(
                            name = ToolNaming.buildMcpToolName(serverId, raw),
                            desc = "MCP server #$s tool #$t: handles stateful game, world exploration, inbox or town action.",
                            extraProps = 5,
                        ),
                    ),
                )
            }
        }
        // 6 plugins (~36 tools)
        for (p in 1..6) {
            val pluginId = "com.example.plugin.suite$p"
            for (t in 1..6) {
                val raw = "action_$t"
                add(
                    ToolCatalogBuilder.pluginCandidate(
                        pluginId = pluginId,
                        pluginName = "创意插件$p",
                        pluginDescription = "图片与互动卡片扩展$p",
                        rawName = raw,
                        tool = syntheticTool(
                            name = ToolNaming.buildPluginToolName(pluginId, raw),
                            desc = "Plugin suite #$p action #$t: creative card/image/gacha/gallery helper tool.",
                            extraProps = 4,
                        ),
                    ),
                )
            }
        }
        // ~20 built-in tools (memory, proactive, search, media, interaction, workspace, local)
        listOf(
            "memory_tool" to "Manage assistant long-term memory entries.",
            "local_scene_search" to "Search local scene logs.",
            "schedule_proactive_wakeup" to "Schedule or cancel proactive wakeup.",
            "activity_history" to "Read past proactive run history.",
            "proactive_memo" to "Manage private unfinished proactive memos.",
            "get_time_info" to "Read current date and time.",
            "message_reaction" to "Add emoji reaction to a chat message.",
            "avatar_interaction" to "Send an avatar poke interaction.",
            "search_web" to "Search the web for up-to-date information.",
            "scrape_web" to "Fetch and extract webpage content.",
            "generate_image" to "Generate image from prompt.",
            "image_hub" to "Browse shared image hub assets.",
            "text_to_speech" to "Synthesize and send a voice clip.",
            "write_files" to "Package generated files as downloadable archive.",
            "workspace_read_file" to "Read a file inside bound workspace.",
            "workspace_write_file" to "Write a file inside bound workspace.",
            "workspace_edit_file" to "Edit lines inside bound workspace.",
            "workspace_shell" to "Execute shell command inside workspace.",
            "local_moments_list" to "List local moments feed items.",
            "gongdu_read_link" to "Read shared Xiaohongshu note link.",
        ).forEach { (name, desc) ->
            add(ToolCatalogBuilder.builtinCandidate(syntheticTool(name, desc, extraProps = 3)))
        }
    }

    @Test
    fun `A-B comparison on 240+ tools proves cold-start overhead drops by well over 50 percent and tracks multi-turn cost`() {
        val candidates = buildRepresentative240Candidates()
        val fullTools = candidates.map { it.tool }
        assertTrue("Expected 200+ tools, got ${fullTools.size}", fullTools.size >= 200)
        val messages = listOf(UIMessage.user("早安呀，今天吃什么？"))
        val fullPluginOverview = listOf(
            "你当前装载了以下插件提供的工具（完整工具列表和参数见 tools 定义）：创意插件1、创意插件2、创意插件3、创意插件4、创意插件5、创意插件6。",
        )

        val noToolsMetrics = ToolPayloadMetrics.measure(
            scenario = "casual_chat_empty_window",
            strategy = "no_tools",
            tools = emptyList(),
            model = model,
            messages = messages,
        )
        val fullMetrics = ToolPayloadMetrics.measure(
            scenario = "casual_chat_empty_window",
            strategy = "full",
            tools = fullTools,
            model = model,
            messages = messages,
            pluginOverviewPrompts = fullPluginOverview,
            groupBucketOf = { tool ->
                when {
                    tool.name.startsWith("mcp_") -> "mcp"
                    tool.name.startsWith("plg_") -> "plugin"
                    else -> "builtin"
                }
            },
        )

        // On-demand cold start (casual chat — zero extra model round-trips!)
        val onDemandSession = ToolLoadSession(
            assistantId = "nanzhi",
            conversationId = "chat-ab",
            runId = "run-ab",
            scope = ToolLoadScope.FOREGROUND,
            config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND),
        )
        val coldSnap = onDemandSession.resolveStepSnapshot(candidates, remainingToolSteps = 10)
        val onDemandColdMetrics = ToolPayloadMetrics.measure(
            scenario = "casual_chat_empty_window",
            strategy = "on_demand_cold",
            tools = coldSnap.mountedTools,
            model = model,
            messages = messages,
            catalogPrompt = coldSnap.catalogPrompt,
            pluginOverviewPrompts = emptyList(),
        )

        val coldReductionPct = ToolPayloadMetrics.reductionPercent(
            fullMetrics.totalToolOverheadBytes,
            onDemandColdMetrics.totalToolOverheadBytes,
        )
        assertEquals(0, noToolsMetrics.toolCount)
        assertEquals(fullTools.size, fullMetrics.toolCount)
        assertTrue(
            "Plan goal: >= 50% reduction on casual chat cold start, actual=${"%.1f".format(coldReductionPct)}% " +
                "(full=${fullMetrics.totalToolOverheadBytes}B / ~${fullMetrics.estimatedToolOverheadTokens}tok vs " +
                "onDemand=${onDemandColdMetrics.totalToolOverheadBytes}B / ~${onDemandColdMetrics.estimatedToolOverheadTokens}tok)",
            coldReductionPct >= 50.0,
        )

        // After loading one known MCP group (乌有乡, 20 tools): cumulative 3-step task still beats full!
        val nowhereRef = coldSnap.catalog.groups.first { it.displayName == "乌有乡" }.shortRef
        kotlinx.coroutines.runBlocking {
            coldSnap.mountedTools.first { it.name == TOOL_NAME_LOAD_TOOLS }.execute(
                buildJsonObject {
                    put("groups", kotlinx.serialization.json.buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive(nowhereRef))
                    })
                },
            )
        }
        val warmSnap = onDemandSession.resolveStepSnapshot(candidates, remainingToolSteps = 9)
        val onDemandWarmMetrics = ToolPayloadMetrics.measure(
            scenario = "continuous_mcp_task_step",
            strategy = "on_demand_loaded_1_group",
            tools = warmSnap.mountedTools,
            model = model,
            messages = messages,
            catalogPrompt = warmSnap.catalogPrompt,
        )
        // 5-turn continuous task (Full: 5 turns * full; On-demand: 1 cold load turn + 5 warm turns)
        val full5TurnBytes = fullMetrics.totalToolOverheadBytes * 5
        val onDemand6TurnBytes = onDemandColdMetrics.totalToolOverheadBytes + onDemandWarmMetrics.totalToolOverheadBytes * 5
        val taskReductionPct = ToolPayloadMetrics.reductionPercent(full5TurnBytes, onDemand6TurnBytes)
        assertTrue(
            "Multi-turn task overhead should drop dramatically even with +1 load turn; actual=${"%.1f".format(taskReductionPct)}%",
            taskReductionPct >= 60.0,
        )

        println(
            "TOOL_LOADING_AB_REPORT | tools=${fullMetrics.toolCount} | " +
                "full=${fullMetrics.totalToolOverheadBytes}B(~${fullMetrics.estimatedToolOverheadTokens}tok) | " +
                "onDemandCold=${onDemandColdMetrics.totalToolOverheadBytes}B(~${onDemandColdMetrics.estimatedToolOverheadTokens}tok, " +
                "catalog=${onDemandColdMetrics.catalogPromptBytes}B, reduction=${"%.1f".format(coldReductionPct)}%) | " +
                "onDemand1Group=${onDemandWarmMetrics.totalToolOverheadBytes}B(~${onDemandWarmMetrics.estimatedToolOverheadTokens}tok) | " +
                "5StepTaskFull=${full5TurnBytes}B vs 6StepOnDemand=${onDemand6TurnBytes}B (reduction=${"%.1f".format(taskReductionPct)}%)"
        )
    }
}
