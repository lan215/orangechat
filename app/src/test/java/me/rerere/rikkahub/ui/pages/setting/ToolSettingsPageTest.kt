package me.rerere.rikkahub.ui.pages.setting

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.tools.LocalMomentsChatDraftContract
import me.rerere.rikkahub.data.ai.tools.LocalMomentsContract
import me.rerere.rikkahub.data.ai.tools.loading.AssistantToolLoadingConfig
import me.rerere.rikkahub.data.ai.tools.loading.ToolCatalogBuilder
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadScope
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadSession
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadingMode
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.plugin.model.PluginManifest
import me.rerere.rikkahub.plugin.model.PluginToolDefinition
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.uuid.Uuid

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "zh-rCN-w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolSettingsPageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val mcpServerId = Uuid.parse("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val assistantId = Uuid.parse("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
    private val pluginId = "com.example.weather"

    private fun sampleSettings(
        toolLoading: AssistantToolLoadingConfig = AssistantToolLoadingConfig(),
    ): Settings {
        val server = McpServerConfig.StreamableHTTPServer(
            id = mcpServerId,
            url = "https://example.invalid/mcp",
            commonOptions = McpCommonOptions(
                enable = true,
                name = "乌有乡",
                tools = listOf(
                    McpTool(enable = true, name = "walk", description = "漫步探索"),
                    McpTool(enable = true, name = "look", description = "观察周围"),
                ),
            ),
        )
        val assistant = Assistant(
            id = assistantId,
            name = "南枳",
            mcpServers = setOf(mcpServerId),
            toolLoading = toolLoading,
        )
        return Settings(
            assistantId = assistantId,
            assistants = listOf(assistant),
            mcpServers = listOf(server),
        )
    }

    private fun samplePlugins(): List<PluginInfo> = listOf(
        PluginInfo(
            manifest = PluginManifest(
                id = pluginId,
                name = "天气插件",
                description = "查询城市天气",
                version = "1.0.0",
                author = "test",
                icon = "☀️",
                entry = "index.js",
                tools = listOf(
                    PluginToolDefinition(name = "get_weather", description = "查询实时天气"),
                    PluginToolDefinition(name = "get_forecast", description = "查询未来预报"),
                ),
            ),
            directory = File("/tmp/weather"),
            isEnabled = true,
        ),
    )

    @Test
    fun rendersRenamedTitleSwitchesModePinsGroupAndToolAndResetsRecommended() {
        val state = mutableStateOf(sampleSettings())
        val plugins = samplePlugins()

        compose.setContent {
            CompositionLocalProvider(LocalDisplaySettings provides DisplaySetting()) {
                MaterialTheme(colorScheme = lightColorScheme()) {
                    ToolSettingsScreen(
                        settings = state.value,
                        plugins = plugins,
                        onUpdateSettings = { state.value = it },
                        onUpdateAssistantToolLoading = { id, updater ->
                            state.value = state.value.copy(
                                assistants = state.value.assistants.map { a ->
                                    if (a.id == id) a.copy(toolLoading = updater(a.toolLoading)) else a
                                },
                            )
                        },
                        onBack = {},
                    )
                }
            }
        }

        // Page title is renamed to 工具设置; safety section remains intact.
        compose.onNodeWithText("工具设置").assertIsDisplayed()
        compose.onNodeWithText("工具加载（按助手）").assertIsDisplayed()
        compose.onNodeWithText("强制确认工具调用").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(
            "开启后，仅在普通聊天中要求手动确认工具调用。后台主动消息可自行调用已获准的工具，无需逐次确认。",
        ).performScrollTo().assertIsDisplayed()

        // Default mode is FULL; 常驻工具 is hidden until ON_DEMAND is selected.
        compose.onNodeWithText("常驻工具").assertDoesNotExist()
        compose.onNodeWithTag("tool_loading_mode_on_demand_$assistantId").performScrollTo().performClick()
        assertEquals(ToolLoadingMode.ON_DEMAND, state.value.assistants.single().toolLoading.mode)

        // Toggle 新工具发现提醒.
        compose.onNodeWithTag("tool_loading_notify_$assistantId").performScrollTo().performClick()
        assertFalse(state.value.assistants.single().toolLoading.notifyNewTools)

        // Expand 常驻工具 (collapsed by default).
        compose.onNodeWithTag("tool_loading_pinned_toggle_$assistantId").performScrollTo().performClick()
        compose.onNodeWithText("乌有乡").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("天气插件").performScrollTo().assertIsDisplayed()

        // Pin whole MCP group 乌有乡 -> sets customizedPins=true, pins group, keeps recommended defaults materialized.
        val mcpGroupKey = ToolCatalogBuilder.mcpGroupKey(mcpServerId)
        compose.onNodeWithTag("pin_group_$mcpGroupKey").performScrollTo().performClick()
        val afterMcpPin = state.value.assistants.single().toolLoading
        assertTrue(afterMcpPin.customizedPins)
        assertTrue(mcpGroupKey in afterMcpPin.pinnedGroups)
        assertTrue(ToolCatalogBuilder.builtinToolKey("search", "search_web") in afterMcpPin.pinnedTools)

        // Expand 天气插件 and pin a single tool get_weather.
        compose.onNodeWithText("天气插件").performScrollTo().performClick()
        val weatherToolKey = ToolCatalogBuilder.pluginToolKey(pluginId, "get_weather")
        compose.onNodeWithTag("pin_tool_$weatherToolKey").performScrollTo().performClick()
        val afterPluginToolPin = state.value.assistants.single().toolLoading
        assertTrue(weatherToolKey in afterPluginToolPin.pinnedTools)

        // Tap 恢复推荐值 -> clears custom pins and customizedPins flag.
        compose.onNodeWithTag("tool_loading_reset_$assistantId").performScrollTo().performClick()
        val afterReset = state.value.assistants.single().toolLoading
        assertFalse(afterReset.customizedPins)
        assertTrue(afterReset.pinnedGroups.isEmpty())
        assertTrue(afterReset.pinnedTools.isEmpty())
    }

    @Test
    fun momentsGroupAndIndividualPinsMountOnlyTheSelectedAuthorizedToolsIncludingOldPins() {
        val settings = sampleSettings()
        val config = AssistantToolLoadingConfig(mode = ToolLoadingMode.ON_DEMAND, customizedPins = true)
        val group = buildSelectablePinGroups(settings, settings.assistants.single(), emptyList())
            .single { it.groupKey == "builtin:moments" }
        val names = with(LocalMomentsContract) {
            listOf(TOOL_LIST, TOOL_GET, TOOL_SEARCH, TOOL_COMMENTS, TOOL_MEDIA_GET,
                TOOL_CHAT_EXCERPT_GET, TOOL_PUBLISH, LocalMomentsChatDraftContract.TOOL_NAME)
        }
        fun mounted(pins: AssistantToolLoadingConfig, authorized: List<String> = names): Set<String> {
            val candidates = authorized.map { name ->
                ToolCatalogBuilder.builtinCandidate(Tool(name, "fixture", execute = { emptyList() }))
            }
            return ToolLoadSession(assistantId.toString(), "chat", "run", ToolLoadScope.FOREGROUND, pins)
                .resolveStepSnapshot(candidates, 4).mountedTools.map { it.name }.intersect(names.toSet())
        }
        val whole = togglePinnedGroup(config, group)
        assertEquals(names.toSet(), mounted(whole))
        assertEquals(names.take(3).toSet(), mounted(whole, names.take(3)))
        assertEquals(names.map { "builtin:moments:$it" }.toSet(), group.tools.map { it.toolKey }.toSet())
        names.forEach { name ->
            val pinned = togglePinnedTool(config, group, "builtin:moments:$name")
            assertEquals(setOf(name), mounted(pinned))
        }
        val oldPins = config.copy(pinnedTools = setOf(
            "builtin:moments:local_moments_feed", "builtin:moments:local_moments_comment",
            "builtin:moments:local_moments_publish", "plugin:unchanged:foo",
        ))
        val expected = setOf(LocalMomentsContract.TOOL_LIST, LocalMomentsContract.TOOL_COMMENTS, LocalMomentsContract.TOOL_PUBLISH)
        assertEquals(expected, mounted(oldPins))
        assertEquals(expected.map { "builtin:moments:$it" }.toSet() + "plugin:unchanged:foo", effectivePinnedTools(oldPins))
        assertEquals(expected - LocalMomentsContract.TOOL_LIST, mounted(togglePinnedTool(oldPins, group, "builtin:moments:moments_list")))
    }

    @Test
    fun staleDeletedMcpAndPluginPinKeysDoNotCrashUiAndUncheckingOneToolFromPinnedGroupKeepsSiblings() {
        val staleConfig = AssistantToolLoadingConfig(
            mode = ToolLoadingMode.ON_DEMAND,
            pinnedGroups = setOf(
                "mcp:99999999-9999-9999-9999-999999999999",
                "plugin:com.deleted.plugin",
                ToolCatalogBuilder.mcpGroupKey(mcpServerId),
            ),
            pinnedTools = setOf("mcp:99999999-9999-9999-9999-999999999999:ghost"),
            customizedPins = true,
        )
        val state = mutableStateOf(sampleSettings(toolLoading = staleConfig))

        compose.setContent {
            CompositionLocalProvider(LocalDisplaySettings provides DisplaySetting()) {
                MaterialTheme(colorScheme = lightColorScheme()) {
                    ToolSettingsScreen(
                        settings = state.value,
                        plugins = samplePlugins(),
                        onUpdateSettings = { state.value = it },
                        onUpdateAssistantToolLoading = { id, updater ->
                            state.value = state.value.copy(
                                assistants = state.value.assistants.map { a ->
                                    if (a.id == id) a.copy(toolLoading = updater(a.toolLoading)) else a
                                },
                            )
                        },
                        onBack = {},
                    )
                }
            }
        }

        // Expanding 常驻工具 with stale keys does not crash and shows only active count.
        compose.onNodeWithTag("tool_loading_pinned_toggle_$assistantId").performScrollTo().performClick()
        compose.onNodeWithText("乌有乡").performScrollTo().performClick()

        // Unchecking `walk` inside pinned 乌有乡 expands group to keep sibling `look` pinned.
        val walkKey = ToolCatalogBuilder.mcpToolKey(mcpServerId, "walk")
        val lookKey = ToolCatalogBuilder.mcpToolKey(mcpServerId, "look")
        compose.onNodeWithTag("pin_tool_$walkKey").performScrollTo().performClick()
        val updated = state.value.assistants.single().toolLoading
        assertFalse(ToolCatalogBuilder.mcpGroupKey(mcpServerId) in updated.pinnedGroups)
        assertFalse(walkKey in updated.pinnedTools)
        assertTrue(lookKey in updated.pinnedTools)
    }
}
