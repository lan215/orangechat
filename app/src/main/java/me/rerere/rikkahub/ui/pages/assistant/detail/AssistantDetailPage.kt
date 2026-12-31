/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.BookOpen01
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Code
import me.rerere.hugeicons.stroke.Message02
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Wrench01
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import me.rerere.rikkahub.ui.theme.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.service.groupMcpKey
import me.rerere.rikkahub.service.groupPlanner
import me.rerere.rikkahub.service.groupPluginKey
import me.rerere.rikkahub.service.sharedPlugins
import me.rerere.rikkahub.plugin.manager.PluginManager
import org.koin.compose.koinInject
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import me.rerere.rikkahub.ui.theme.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import me.rerere.rikkahub.ui.pages.assistant.GroupMembersDialog
import me.rerere.rikkahub.ui.pages.assistant.GroupPromptDialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.setting.settingsScaffoldContainerColor
import me.rerere.rikkahub.ui.hooks.heroAnimation
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun AssistantDetailPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var panel by remember(id) { mutableStateOf("") }
    if (assistant.groupMembers != null) {
        when (panel) {
            "members" -> GroupMembersDialog(settings.assistants, assistant, { panel = "" }, settings.providers) {
                vm.update(assistant, it); panel = ""
            }
            "tools" -> GroupVisibilityDialog(assistant, settings, { panel = "" }) {
                vm.update(assistant, it); panel = ""
            }
            "prompt" -> GroupPromptDialog(assistant, { panel = "" }) {
                vm.update(assistant, it); panel = ""
            }
        }
    }
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = assistant.name.ifBlank {
                            stringResource(R.string.assistant_page_default_assistant)
                        },
                        maxLines = 1,
                    )
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = settingsScaffoldContainerColor(CustomColors.topBarColors.containerColor)
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                AssistantHeader(
                    assistant = assistant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)
                )
            }

            if (assistant.groupMembers != null) {
                item {
                    CardGroup(modifier = Modifier.padding(horizontal = 8.dp)) {
                        item(
                            onClick = { navController.navigate(Screen.AssistantBasic(id)) },
                            leadingContent = { Icon(HugeIcons.Settings03, null) },
                            headlineContent = { Text("基础设定") },
                            supportingContent = { Text("群名称、头像和标签") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { panel = "members" },
                            leadingContent = { Icon(HugeIcons.Puzzle, null) },
                            headlineContent = { Text("群成员与发言顺序") },
                            supportingContent = {
                                val members = assistant.groupMembers.orEmpty()
                                val summary = when {
                                    groupPlanner(assistant.groupPlannerId, settings.providers) != null -> "${members.size} 位成员 · 混合规划"
                                    assistant.groupOrder == "random" -> "${members.size} 位成员 · 随机发言"
                                    assistant.groupOrder == "rotate" -> "${members.size} 位成员 · 交替发言"
                                    else -> members.joinToString(" → ") { member ->
                                        settings.assistants.find { it.id == member }?.name?.ifBlank { "默认助手" } ?: "已移除"
                                    }
                                }
                                Text(summary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { panel = "prompt" },
                            leadingContent = { Icon(HugeIcons.Message02, null) },
                            headlineContent = { Text("群聊提示词") },
                            supportingContent = { Text("共同场景与规则，不改动成员人设") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                        item(
                            onClick = { panel = "tools" },
                            leadingContent = { Icon(HugeIcons.Wrench01, null) },
                            headlineContent = { Text("群聊工具与可见性") },
                            supportingContent = { Text("成员的 MCP 与共享插件，按服务设置") },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                        )
                    }
                }
            } else item {
                CardGroup(
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    item(
                        onClick = { navController.navigate(Screen.AssistantBasic(id)) },
                        leadingContent = { Icon(HugeIcons.Settings03, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_basic_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_basic)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantPrompt(id)) },
                        leadingContent = { Icon(HugeIcons.Message02, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_prompt_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_prompt)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantInjections(id)) },
                        leadingContent = { Icon(HugeIcons.Puzzle, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_extensions_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_extensions)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantMemory(id)) },
                        leadingContent = { Icon(HugeIcons.Brain02, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_memory_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_memory)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantRequest(id)) },
                        leadingContent = { Icon(HugeIcons.Code, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_request_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_request)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantMcp(id)) },
                        leadingContent = { Icon(HugeIcons.Wrench01, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_mcp_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_mcp)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                    item(
                        onClick = { navController.navigate(Screen.AssistantLocalTool(id)) },
                        leadingContent = { Icon(HugeIcons.BookOpen01, null) },
                        supportingContent = { Text(stringResource(R.string.assistant_detail_local_tools_desc)) },
                        headlineContent = { Text(stringResource(R.string.assistant_page_tab_local_tools)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantHeader(
    assistant: Assistant,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        UIAvatar(
            value = assistant.avatar,
            name = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
            onUpdate = null,
            modifier = Modifier
                .size(100.dp)
                .heroAnimation("assistant_${assistant.id}")
        )

        Text(
            text = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) },
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (assistant.systemPrompt.isNotBlank()) {
            Text(
                text = assistant.systemPrompt.take(100) + if (assistant.systemPrompt.length > 100) "..." else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GroupVisibilityDialog(card: Assistant, settings: Settings, close: () -> Unit, save: (Assistant) -> Unit) {
    val manager: PluginManager = koinInject()
    val plugins by manager.plugins.collectAsStateWithLifecycle()
    var rules by remember(card.id, card.groupToolVisibility) { mutableStateOf(card.groupToolVisibility) }
    val choices = mapOf("private" to "私密", "action" to "仅动作可见", "public" to "公开")
    val sections = card.groupMembers.orEmpty().mapNotNull { id ->
        val actor = settings.assistants.find { it.id == id && it.groupMembers == null } ?: return@mapNotNull null
        val servers = settings.mcpServers.filter { it.id in actor.mcpServers }.map { server ->
            groupMcpKey(card, id, server.id) to (server.commonOptions.name.ifBlank { "MCP ${server.id.toString().take(6)}" } +
                if (server.commonOptions.enable) "" else "（已关闭）")
        }
        actor.name.ifBlank { "默认助手" } to servers
    } + listOf("共享插件" to plugins.filter {
        it.isEnabled && it.loadError == null && it.manifest.id in sharedPlugins && it.manifest.tools.isNotEmpty()
    }.map { groupPluginKey(it.manifest.id) to it.manifest.name })
    AlertDialog(
        onDismissRequest = close,
        title = { Text("群聊工具与可见性") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                item {
                    Text("其他成员能看到什么？私密：不提示。仅动作可见：只显示工具名。公开：共享参数、返回文字和图片。你可以展开查看原始记录。",
                        style = MaterialTheme.typography.bodySmall)
                }
                sections.forEach { (title, rows) ->
                    item { Text(title, Modifier.padding(top = 16.dp, bottom = 4.dp),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall) }
                    if (rows.isEmpty()) item { Text("暂无可用服务", style = MaterialTheme.typography.bodySmall) }
                    rows.forEach { (key, name) ->
                        item(key = key) {
                            var expanded by remember { mutableStateOf(false) }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Box {
                                    TextButton(onClick = { expanded = true }) {
                                        Text((choices[rules[key] ?: "action"] ?: "私密") + " ▾")
                                    }
                                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                        choices.forEach { (mode, text) ->
                                            DropdownMenuItem(text = { Text(text) }, onClick = {
                                                rules = rules + (key to mode)
                                                expanded = false
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item { Text("公开会把内容发送给其他成员的模型。放宽设置不会公开之前的私密记录。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = { save(card.copy(groupToolVisibility = rules)) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } },
    )
}
