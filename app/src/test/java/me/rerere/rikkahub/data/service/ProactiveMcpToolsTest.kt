package me.rerere.rikkahub.data.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.tools.ToolNaming
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class ProactiveMcpToolsTest {
    private val serverId = Uuid.random()
    private val otherId = Uuid.random()
    private val unassignedId = Uuid.random()
    private val assistant = Assistant(mcpServers = setOf(serverId, otherId))
    private val tool = McpTool(name = "travel_status")
    private val server = McpServerConfig.StreamableHTTPServer(
        id = serverId,
        commonOptions = McpCommonOptions(name = "乌有乡", tools = listOf(tool)),
        url = "https://example.invalid/mcp",
    )
    private val otherServer = server.copy(
        id = otherId,
        commonOptions = McpCommonOptions(name = "桌游馆", tools = listOf(McpTool(name = "roll_dice", needsApproval = true))),
    )
    private val settings = Settings(
        forceConfirmToolCalls = true,
        autoApproveAllTools = false,
        assistants = listOf(assistant),
        mcpServers = listOf(server, otherServer, server.copy(id = unassignedId)),
        proactiveMessageSetting = ProactiveMessageSetting(enabled = true),
    )

    private fun permitted(value: Settings = settings, id: Uuid = serverId, name: String = tool.name) =
        authorizedProactiveMcpTool(value, assistant.id, id, name)

    @Test fun `all enabled MCP servers assigned to the assistant are authorized without single-server opt-in`() {
        val decoded = Json.decodeFromString<ProactiveMessageSetting>("""{"enabled":true}""")
        assertNull(decoded.backgroundMcpServerId)
        assertNotNull(permitted(settings.copy(proactiveMessageSetting = decoded), serverId, "travel_status"))
        assertNotNull(permitted(settings.copy(proactiveMessageSetting = decoded), otherId, "roll_dice"))
        assertNull(permitted(settings, unassignedId, "travel_status"))
    }

    @Test fun `authorization still honors assistant assignment server enable tool enable and proactive switch`() {
        assertNull(permitted(settings.copy(assistants = listOf(assistant.copy(mcpServers = emptySet())))))
        assertNull(permitted(settings.copy(assistants = emptyList())))
        assertNull(permitted(settings.copy(mcpServers = emptyList())))
        assertNull(permitted(settings.copy(mcpServers = listOf(server.copy(commonOptions = server.commonOptions.copy(enable = false))))))
        assertNull(permitted(settings.copy(mcpServers = listOf(server.copy(commonOptions = server.commonOptions.copy(tools = listOf(tool.copy(enable = false))))))))
        assertNull(permitted(settings.copy(proactiveMessageSetting = settings.proactiveMessageSetting.copy(enabled = false))))
        assertNull(permitted(settings.copy(proactiveMessageSetting = settings.proactiveMessageSetting.copy(
            globalPolicy = settings.proactiveMessageSetting.globalPolicy.copy(paused = true),
        ))))
    }

    @Test fun `foreground approval switches do not block background MCP tools`() {
        // Default settings already have forceConfirmToolCalls=true and roll_dice has needsApproval=true.
        assertNotNull(permitted(settings, otherId, "roll_dice"))
    }

    @Test fun `wrappers call all assigned servers and reject live revocation`() = runBlocking {
        var latest = settings
        val calledServers = mutableListOf<Pair<Uuid, String>>()
        val result = listOf(UIMessagePart.Text("""{"ok":true}"""))
        val otherTool = otherServer.commonOptions.tools.single()
        val tools = buildProactiveMcpTools(
            settings = settings,
            assistantId = assistant.id,
            availableTools = listOf(serverId to tool, otherId to otherTool, unassignedId to tool),
            currentSettings = { latest },
            call = { id, name, args ->
                assertEquals(JsonObject(emptyMap()), args)
                calledServers += id to name
                result
            },
        )
        assertEquals(
            listOf(
                ToolNaming.buildMcpToolName(serverId, tool.name),
                ToolNaming.buildMcpToolName(otherId, otherTool.name),
            ),
            tools.map { it.name },
        )
        assertEquals(result, tools[0].execute(JsonObject(emptyMap())))
        assertEquals(result, tools[1].execute(JsonObject(emptyMap())))
        assertEquals(listOf(serverId to "travel_status", otherId to "roll_dice"), calledServers)

        val revocations = listOf(
            settings.copy(proactiveMessageSetting = settings.proactiveMessageSetting.copy(enabled = false)),
            settings.copy(mcpServers = listOf(server.copy(commonOptions = server.commonOptions.copy(tools = listOf(tool.copy(enable = false)))))),
            settings.copy(assistants = listOf(assistant.copy(mcpServers = emptySet()))),
        )
        for (revoked in revocations) {
            latest = revoked
            try {
                tools[0].execute(JsonObject(emptyMap()))
                fail("Revoked tool must not execute")
            } catch (_: IllegalStateException) { }
        }
        assertEquals(2, calledServers.size)
    }

    @Test fun `cancellation prevents call`() = runBlocking {
        var called = false
        val built = buildProactiveMcpTools(settings, assistant.id, listOf(serverId to tool), { settings },
            { _, _, _ -> called = true; emptyList() })
        try {
            withContext(Job().apply { cancel() }) { built.single().execute(JsonObject(emptyMap())) }
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertFalse(called)
    }

    @Test fun `selectProactiveTools preserves plugins image tts memory and swaps bare mcp for guarded wrappers while blocking dangerous system tools`() {
        fun fake(name: String) = Tool(name = name, description = "", execute = { emptyList() })
        val mcpName = ToolNaming.buildMcpToolName(serverId, tool.name)
        val guarded = fake(mcpName)
        val selected = selectProactiveTools(
            candidates = listOf(
                fake(mcpName),
                fake("mcp_other_unwrapped"),
                fake("plg_0123456789abcdef_gacha"),
                fake("generate_image"),
                fake("text_to_speech"),
                fake("memory_tool"),
                fake("schedule_proactive_wakeup"),
                fake("ask_user"),
                fake("request_voice_call"),
                fake("tap"),
                fake("ssh_exec"),
                fake("app_lock"),
            ),
            authorizedMcp = listOf(guarded),
        )
        assertEquals(
            listOf(
                "plg_0123456789abcdef_gacha",
                "generate_image",
                "text_to_speech",
                "memory_tool",
                "schedule_proactive_wakeup",
                mcpName,
            ),
            selected.map { it.name },
        )
        assertSame(guarded, selected.last())
    }

    @Test fun `existing silent and contact decisions remain distinct`() {
        val silent = parseProactiveDecision("[NOTE:查看了抵达状态，仍在途中]\n[PASS]", false)
        assertFalse(silent.shouldSend)
        assertEquals("查看了抵达状态，仍在途中", silent.activityNote)
        assertTrue(parseProactiveDecision("我到海边了，寄张明信片给你。", false).shouldSend)
    }
}
