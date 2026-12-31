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

    private fun buildRepresentative240Tools(): List<Tool> = buildList {
        // 11 MCP servers (~187 tools)
        for (s in 1..11) {
            val serverId = Uuid.random()
            val count = if (s <= 5) 20 else 14
            for (t in 1..count) {
                add(
                    syntheticTool(
                        name = ToolNaming.buildMcpToolName(serverId, "op_${s}_$t"),
                        desc = "MCP server #$s tool #$t: handles stateful game, world exploration, inbox or town action.",
                        extraProps = 5,
                    ),
                )
            }
        }
        // 6 plugins (~36 tools)
        for (p in 1..6) {
            val pluginId = "com.example.plugin.suite$p"
            for (t in 1..6) {
                add(
                    syntheticTool(
                        name = ToolNaming.buildPluginToolName(pluginId, "action_$t"),
                        desc = "Plugin suite #$p action #$t: creative card/image/gacha/gallery helper tool.",
                        extraProps = 4,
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
            add(syntheticTool(name, desc, extraProps = 3))
        }
    }

    @Test
    fun `baseline measurement captures no-tools vs full-240-tools overhead without network calls`() {
        val fullTools = buildRepresentative240Tools()
        assertTrue("Expected 200+ tools, got ${fullTools.size}", fullTools.size >= 200)
        val messages = listOf(UIMessage.user("早安呀，今天吃什么？"))
        val pluginOverview = listOf(
            "你当前装载了以下插件提供的工具（完整工具列表和参数见 tools 定义）：插件1、插件2、插件3、插件4、插件5、插件6。",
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
            pluginOverviewPrompts = pluginOverview,
            groupBucketOf = { tool ->
                when {
                    tool.name.startsWith("mcp_") -> "mcp"
                    tool.name.startsWith("plg_") -> "plugin"
                    else -> "builtin"
                }
            },
        )

        assertEquals(0, noToolsMetrics.toolCount)
        assertEquals(0, noToolsMetrics.totalToolOverheadBytes)
        assertEquals(fullTools.size, fullMetrics.toolCount)
        assertTrue(fullMetrics.toolSchemaBytes > 80_000)
        assertTrue(fullMetrics.estimatedToolOverheadTokens > 20_000)
        assertTrue(fullMetrics.tokenCountIsEstimate)
        assertEquals(3, fullMetrics.anonymizedGroupBuckets.size)
    }
}
