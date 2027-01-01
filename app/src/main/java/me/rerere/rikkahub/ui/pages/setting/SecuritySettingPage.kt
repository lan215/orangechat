/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.data.ai.tools.LocalMomentsChatDraftContract
import me.rerere.rikkahub.data.ai.tools.LocalMomentsContract
import me.rerere.rikkahub.data.ai.tools.loading.AssistantToolLoadingConfig
import me.rerere.rikkahub.data.ai.tools.loading.ToolCatalogBuilder
import me.rerere.rikkahub.data.ai.tools.loading.ToolLoadingMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.plugin.manager.PluginManager
import me.rerere.rikkahub.plugin.model.PluginInfo
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LargeFlexibleTopAppBar
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private const val DISABLED_CONTINUITY_TOOL = "xinchao_continuity_sync"

internal val RECOMMENDED_DEFAULT_PINNED_TOOL_KEYS: Set<String> = setOf(
    ToolCatalogBuilder.builtinToolKey("search", "search_web"),
    ToolCatalogBuilder.builtinToolKey("media", "text_to_speech"),
)

internal data class SelectablePinTool(
    val toolKey: String,
    val displayName: String,
    val subtitle: String? = null,
)

internal data class SelectablePinGroup(
    val groupKey: String,
    val displayName: String,
    val sourceLabel: String,
    val tools: List<SelectablePinTool>,
)

internal fun buildSelectablePinGroups(
    settings: Settings,
    assistant: Assistant,
    plugins: List<PluginInfo>,
): List<SelectablePinGroup> = buildList {
    // 1. Configurable built-in groups (always-resident essentials stay resident automatically).
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("search"),
            displayName = "联网搜索",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("search", "search_web"), "search_web", "网页搜索（推荐默认）"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("search", "scrape_web"), "scrape_web", "网页抓取"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("search", "web_fetch"), "web_fetch", "读取网页链接"),
            ),
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("media"),
            displayName = "图片与语音",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("media", "text_to_speech"), "text_to_speech", "语音消息合成（推荐默认）"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("media", "generate_image"), "generate_image", "生成图片"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("media", "image_hub"), "image_hub", "图片工作台"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("media", "chat_images"), "chat_images", "查看聊天图片"),
            ),
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("gongdu"),
            displayName = "共度空间",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("gongdu", "reading_tool"), "reading_tool", "一起读共读书房"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("gongdu", "music_tool"), "music_tool", "一起听点歌"),
            ),
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("moments"),
            displayName = "本机朋友圈",
            sourceLabel = "内置",
            tools = LocalMomentsContract.toolNames.map { name ->
                val label = when (name) {
                    LocalMomentsContract.TOOL_LIST -> "浏览朋友圈"
                    LocalMomentsContract.TOOL_GET -> "查看动态详情"
                    LocalMomentsContract.TOOL_SEARCH -> "搜索朋友圈"
                    LocalMomentsContract.TOOL_COMMENTS -> "查看评论"
                    LocalMomentsContract.TOOL_MEDIA_GET -> "查看动态媒体"
                    LocalMomentsContract.TOOL_CHAT_EXCERPT_GET -> "查看聊天摘录"
                    LocalMomentsContract.TOOL_PUBLISH -> "发布朋友圈"
                    LocalMomentsChatDraftContract.TOOL_NAME -> "整理聊天草稿"
                    else -> null
                }
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("moments", name), name, label)
            },
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("workspace"),
            displayName = "工作区与技能",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("workspace", "write_files"), "write_files", "写入导出文件"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("workspace", "list_zip_contents"), "list_zip_contents", "查看压缩包"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("workspace", "use_skill"), "use_skill", "调用技能"),
            ),
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("local"),
            displayName = "本地实用工具",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("local", "calendar_tool"), "calendar_tool", "日历日程"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("local", "anniversary_manage"), "anniversary_manage", "纪念日管理"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("local", "chart_display"), "chart_display", "图表展示"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("local", "eval_javascript"), "eval_javascript", "脚本计算"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("local", "clipboard_tool"), "clipboard_tool", "剪贴板"),
            ),
        ),
    )
    add(
        SelectablePinGroup(
            groupKey = ToolCatalogBuilder.builtinGroupKey("device"),
            displayName = "设备与系统工具",
            sourceLabel = "内置",
            tools = listOf(
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("device", "get_app_usage"), "get_app_usage", "应用使用情况"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("device", "get_location"), "get_location", "位置信息"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("device", "get_notifications"), "get_notifications", "通知读取"),
                SelectablePinTool(ToolCatalogBuilder.builtinToolKey("device", "get_battery_info"), "get_battery_info", "电量状态"),
            ),
        ),
    )

    // 2. Enabled MCP servers bound to this assistant.
    settings.mcpServers
        .filter { it.commonOptions.enable && it.id in assistant.mcpServers }
        .forEach { server ->
            val enabledTools = server.commonOptions.tools
                .filter { it.enable && it.name.isNotBlank() && it.name != DISABLED_CONTINUITY_TOOL }
            if (enabledTools.isNotEmpty()) {
                add(
                    SelectablePinGroup(
                        groupKey = ToolCatalogBuilder.mcpGroupKey(server.id),
                        displayName = server.commonOptions.name.ifBlank { "未命名 MCP 服务" },
                        sourceLabel = "MCP",
                        tools = enabledTools.map { tool ->
                            SelectablePinTool(
                                toolKey = ToolCatalogBuilder.mcpToolKey(server.id, tool.name),
                                displayName = tool.name,
                                subtitle = tool.description?.trim()?.takeIf { it.isNotBlank() }?.take(60),
                            )
                        },
                    ),
                )
            }
        }

    // 3. Enabled plugins that expose tools.
    plugins
        .filter { it.isEnabled && it.loadError == null && it.manifest.tools.isNotEmpty() }
        .forEach { plugin ->
            add(
                SelectablePinGroup(
                    groupKey = ToolCatalogBuilder.pluginGroupKey(plugin.manifest.id),
                    displayName = plugin.manifest.name.ifBlank { plugin.manifest.id },
                    sourceLabel = "插件",
                    tools = plugin.manifest.tools.map { tool ->
                        SelectablePinTool(
                            toolKey = ToolCatalogBuilder.pluginToolKey(plugin.manifest.id, tool.name),
                            displayName = tool.name,
                            subtitle = tool.description.trim().takeIf { it.isNotBlank() }?.take(60),
                        )
                    },
                ),
            )
        }
}

internal fun effectivePinnedTools(config: AssistantToolLoadingConfig): Set<String> =
    if (config.customizedPins) config.resolvedPinnedTools else (config.resolvedPinnedTools + RECOMMENDED_DEFAULT_PINNED_TOOL_KEYS)

internal fun groupToggleState(
    config: AssistantToolLoadingConfig,
    group: SelectablePinGroup,
): ToggleableState {
    if (group.groupKey in config.pinnedGroups) return ToggleableState.On
    val tools = effectivePinnedTools(config)
    val pinnedCount = group.tools.count { it.toolKey in tools }
    return when {
        pinnedCount == 0 -> ToggleableState.Off
        group.tools.isNotEmpty() && pinnedCount == group.tools.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
}

internal fun togglePinnedGroup(
    config: AssistantToolLoadingConfig,
    group: SelectablePinGroup,
): AssistantToolLoadingConfig {
    val baseTools = effectivePinnedTools(config)
    val groupToolKeys = group.tools.mapTo(hashSetOf()) { it.toolKey }
    val currentlyOn = groupToggleState(config, group) == ToggleableState.On
    return if (currentlyOn) {
        config.copy(
            pinnedGroups = config.pinnedGroups - group.groupKey,
            pinnedTools = baseTools - groupToolKeys,
            customizedPins = true,
        )
    } else {
        config.copy(
            pinnedGroups = config.pinnedGroups + group.groupKey,
            pinnedTools = baseTools - groupToolKeys,
            customizedPins = true,
        )
    }
}

internal fun togglePinnedTool(
    config: AssistantToolLoadingConfig,
    group: SelectablePinGroup,
    toolKey: String,
): AssistantToolLoadingConfig {
    val baseTools = effectivePinnedTools(config)
    val groupToolKeys = group.tools.mapTo(hashSetOf()) { it.toolKey }
    val isGroupPinned = group.groupKey in config.pinnedGroups
    return if (isGroupPinned) {
        // Unchecking one tool inside a whole-pinned group expands it to the remaining sibling tools.
        val remainingSiblings = groupToolKeys - toolKey
        config.copy(
            pinnedGroups = config.pinnedGroups - group.groupKey,
            pinnedTools = (baseTools - groupToolKeys) + remainingSiblings,
            customizedPins = true,
        )
    } else if (toolKey in baseTools) {
        config.copy(
            pinnedTools = baseTools - toolKey,
            customizedPins = true,
        )
    } else {
        val nextTools = baseTools + toolKey
        if (groupToolKeys.isNotEmpty() && groupToolKeys.all { it in nextTools }) {
            config.copy(
                pinnedGroups = config.pinnedGroups + group.groupKey,
                pinnedTools = nextTools - groupToolKeys,
                customizedPins = true,
            )
        } else {
            config.copy(
                pinnedTools = nextTools,
                customizedPins = true,
            )
        }
    }
}

internal fun resetRecommendedPins(config: AssistantToolLoadingConfig): AssistantToolLoadingConfig =
    config.copy(
        pinnedGroups = emptySet(),
        pinnedTools = emptySet(),
        customizedPins = false,
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecuritySettingPage(
    vm: SettingVM = koinViewModel(),
    pluginManager: PluginManager = koinInject(),
) {
    val navController = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val plugins by pluginManager.plugins.collectAsStateWithLifecycle()

    ToolSettingsScreen(
        settings = settings,
        plugins = plugins,
        onUpdateSettings = vm::updateSettings,
        onUpdateAssistantToolLoading = vm::updateAssistantToolLoading,
        onBack = { navController.popBackStack() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolSettingsScreen(
    settings: Settings,
    plugins: List<PluginInfo>,
    onUpdateSettings: (Settings) -> Unit,
    onUpdateAssistantToolLoading: (Uuid, (AssistantToolLoadingConfig) -> AssistantToolLoadingConfig) -> Unit,
    onBack: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val expandedAssistants = remember(settings.assistantId) {
        mutableStateMapOf<Uuid, Boolean>().apply {
            put(settings.assistantId, true)
        }
    }
    val expandedPinnedSections = remember { mutableStateMapOf<Uuid, Boolean>() }
    val expandedPinGroups = remember { mutableStateMapOf<String, Boolean>() }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("工具设置") },
                navigationIcon = { BackButton(onClick = onBack) },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = settingsScaffoldContainerColor(CustomColors.topBarColors.containerColor),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding + PaddingValues(16.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (settings.assistants.isNotEmpty()) {
                CardGroup(
                    title = { Text("工具加载（按助手）") },
                ) {
                    settings.assistants.forEach { assistant ->
                        val toolLoading = assistant.toolLoading
                        val isAssistantExpanded = expandedAssistants[assistant.id] == true
                        val assistantLabel = assistant.name.ifBlank { "默认助手" }
                        val modeLabel = if (toolLoading.mode == ToolLoadingMode.ON_DEMAND) "按需" else "全量"
                        item(
                            onClick = { expandedAssistants[assistant.id] = !isAssistantExpanded },
                            headlineContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = assistantLabel,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (assistant.id == settings.assistantId) {
                                        Text(
                                            text = "当前助手",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            },
                            supportingContent = {
                                Text(
                                    text = if (toolLoading.mode == ToolLoadingMode.ON_DEMAND) {
                                        "按需加载 · 新任务生效"
                                    } else {
                                        "全量加载（默认）"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            trailingContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = modeLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (toolLoading.mode == ToolLoadingMode.ON_DEMAND) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Icon(
                                        imageVector = HugeIcons.ArrowRight01,
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .rotate(if (isAssistantExpanded) 90f else 0f),
                                    )
                                }
                            },
                        )

                        if (isAssistantExpanded) {
                            item(
                                headlineContent = {
                                    AssistantToolLoadingDetail(
                                        settings = settings,
                                        assistant = assistant,
                                        plugins = plugins,
                                        pinnedSectionExpanded = expandedPinnedSections[assistant.id] == true,
                                        onTogglePinnedSection = {
                                            expandedPinnedSections[assistant.id] =
                                                !(expandedPinnedSections[assistant.id] == true)
                                        },
                                        expandedPinGroups = expandedPinGroups,
                                        onUpdate = { updater ->
                                            onUpdateAssistantToolLoading(assistant.id, updater)
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            CardGroup(
                title = { Text("工具确认与安全") },
            ) {
                item(
                    leadingContent = { Icon(HugeIcons.Alert01, null) },
                    headlineContent = { Text("强制确认工具调用") },
                    supportingContent = {
                        Text(
                            "开启后，仅在普通聊天中要求手动确认工具调用。后台主动消息可自行调用已获准的工具，无需逐次确认。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = settings.forceConfirmToolCalls && !settings.autoApproveAllTools,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(
                                    settings.copy(
                                        forceConfirmToolCalls = enabled,
                                        autoApproveAllTools = false,
                                    ),
                                )
                            },
                        )
                    },
                )
                item(
                    leadingContent = { Icon(HugeIcons.Alert01, null) },
                    headlineContent = { Text("自动批准所有工具调用") },
                    supportingContent = {
                        Text(
                            "懒人模式：AI 调用任何工具时自动允许，不再弹窗确认（⚠️ 降低安全性）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = settings.autoApproveAllTools,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(
                                    settings.copy(
                                        autoApproveAllTools = enabled,
                                        forceConfirmToolCalls = !enabled,
                                    ),
                                )
                            },
                        )
                    },
                )
                item(
                    leadingContent = { Icon(HugeIcons.Alert01, null) },
                    headlineContent = { Text("后台工作流拦截敏感工具") },
                    supportingContent = {
                        Text(
                            "开启后，由定时器/地理围栏等后台触发的工作流将禁止执行需要用户确认的工具（如短信、定位、截图等）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = settings.workflowHeadlessBlockSensitive && !settings.autoApproveAllTools,
                            onCheckedChange = { enabled ->
                                onUpdateSettings(
                                    settings.copy(
                                        workflowHeadlessBlockSensitive = enabled,
                                        autoApproveAllTools = false,
                                    ),
                                )
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun AssistantToolLoadingDetail(
    settings: Settings,
    assistant: Assistant,
    plugins: List<PluginInfo>,
    pinnedSectionExpanded: Boolean,
    onTogglePinnedSection: () -> Unit,
    expandedPinGroups: MutableMap<String, Boolean>,
    onUpdate: ((AssistantToolLoadingConfig) -> AssistantToolLoadingConfig) -> Unit,
) {
    val config = assistant.toolLoading
    val selectableGroups = remember(settings.mcpServers, assistant.mcpServers, plugins) {
        buildSelectablePinGroups(settings, assistant, plugins)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "工具加载",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = config.mode == ToolLoadingMode.FULL,
                    onClick = { onUpdate { it.copy(mode = ToolLoadingMode.FULL) } },
                    label = { Text("全量") },
                    modifier = Modifier.testTag("tool_loading_mode_full_${assistant.id}"),
                )
                FilterChip(
                    selected = config.mode == ToolLoadingMode.ON_DEMAND,
                    onClick = { onUpdate { it.copy(mode = ToolLoadingMode.ON_DEMAND) } },
                    label = { Text("按需") },
                    modifier = Modifier.testTag("tool_loading_mode_on_demand_${assistant.id}"),
                )
            }
        }

        Text(
            text = if (config.mode == ToolLoadingMode.ON_DEMAND) {
                "冷启动仅携带常驻工具与精简目录（≤2 KiB），需要其他工具时自动按需加载；切回「全量」将在下一次新任务生效，无需重启或清空历史。"
            } else {
                "默认策略：每轮向模型发送该助手全部已启用工具定义，与原有行为完全一致。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (config.mode == ToolLoadingMode.ON_DEMAND) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "新工具发现提醒",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "有新启用工具组时，在新任务目录里简短提醒一次",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = config.notifyNewTools,
                    onCheckedChange = { enabled ->
                        onUpdate { it.copy(notifyNewTools = enabled) }
                    },
                    modifier = Modifier.testTag("tool_loading_notify_${assistant.id}"),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            val validGroupKeys = remember(selectableGroups) { selectableGroups.mapTo(hashSetOf()) { it.groupKey } }
            val validToolKeys = remember(selectableGroups) {
                selectableGroups.flatMapTo(hashSetOf()) { g -> g.tools.map { it.toolKey } }
            }
            val activePinnedGroupsCount = config.pinnedGroups.count { it in validGroupKeys }
            val activePinnedToolsCount = config.resolvedPinnedTools.count { it in validToolKeys }
            val pinnedSummary = if (!config.customizedPins) {
                "推荐默认（联网搜索、语音等）"
            } else if (activePinnedGroupsCount == 0 && activePinnedToolsCount == 0) {
                "仅保留核心常驻工具"
            } else {
                "已自定义：${activePinnedGroupsCount} 组 · ${activePinnedToolsCount} 项"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onTogglePinnedSection)
                    .padding(vertical = 4.dp)
                    .testTag("tool_loading_pinned_toggle_${assistant.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "常驻工具",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = pinnedSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = HugeIcons.ArrowRight01,
                    contentDescription = null,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(if (pinnedSectionExpanded) 90f else 0f),
                )
            }

            if (pinnedSectionExpanded) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "记忆读写、时间、主动活动历史与小纸条、基础互动及提问将始终自动常驻。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { onUpdate(::resetRecommendedPins) },
                                enabled = config.customizedPins ||
                                    config.pinnedGroups.isNotEmpty() ||
                                    config.pinnedTools.isNotEmpty(),
                                modifier = Modifier.testTag("tool_loading_reset_${assistant.id}"),
                            ) {
                                Text("恢复推荐值")
                            }
                        }

                        val effectiveTools = effectivePinnedTools(config)
                        selectableGroups.forEach { group ->
                            val expandKey = "${assistant.id}:${group.groupKey}"
                            val groupExpanded = expandedPinGroups[expandKey] == true
                            val toggleState = groupToggleState(config, group)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expandedPinGroups[expandKey] = !groupExpanded }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TriStateCheckbox(
                                    state = toggleState,
                                    onClick = { onUpdate { togglePinnedGroup(it, group) } },
                                    modifier = Modifier.testTag("pin_group_${group.groupKey}"),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${group.sourceLabel} · ${group.tools.size} 项工具",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    imageVector = HugeIcons.ArrowRight01,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .rotate(if (groupExpanded) 90f else 0f),
                                )
                            }

                            if (groupExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 28.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    val wholeGroupPinned = group.groupKey in config.pinnedGroups
                                    group.tools.forEach { tool ->
                                        val checked = wholeGroupPinned || tool.toolKey in effectiveTools
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onUpdate { togglePinnedTool(it, group, tool.toolKey) }
                                                }
                                                .padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = {
                                                    onUpdate { togglePinnedTool(it, group, tool.toolKey) }
                                                },
                                                modifier = Modifier.testTag("pin_tool_${tool.toolKey}"),
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = tool.displayName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                tool.subtitle?.let { subtitle ->
                                                    Text(
                                                        text = subtitle,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
