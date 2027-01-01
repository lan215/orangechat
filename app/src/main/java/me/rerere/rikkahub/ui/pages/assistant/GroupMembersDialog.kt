package me.rerere.rikkahub.ui.pages.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import me.rerere.rikkahub.ui.theme.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DEFAULT_GROUP_CONTINUATION_PROMPT
import me.rerere.rikkahub.data.model.continuationPrompt
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ModelType
import kotlin.uuid.Uuid

@Composable
internal fun GroupMembersDialog(
    available: List<Assistant>, original: Assistant?, dismiss: () -> Unit,
    providers: List<ProviderSetting> = emptyList(), save: (Assistant) -> Unit,
) {
    val people = available.filter { it.groupMembers == null && it.id != original?.id }
    val roles = people.associateBy { it.id }
    var name by remember(original?.id) { mutableStateOf(original?.name.orEmpty()) }
    var order by remember(original?.id) { mutableStateOf(original?.groupMembers.orEmpty()) }
    val candidates = people.filterNot { it.id in order }
    val modes = mapOf("fixed" to "固定", "random" to "随机", "rotate" to "交替")
    var mode by remember(original?.id) { mutableStateOf(original?.groupOrder ?: "fixed") }
    var planner by remember(original?.id) { mutableStateOf(original?.groupPlannerId) }
    var free by remember(original?.id) { mutableStateOf(original?.groupFreeReply ?: false) }
    var silent by remember(original?.id) { mutableStateOf(original?.groupAllowSilence ?: false) }
    var limit by remember(original?.id) { mutableIntStateOf((original?.groupReplyLimit ?: 4).coerceIn(2, 20)) }
    val minimum = order.size.coerceAtLeast(2)
    val maximum = maxOf(20, minimum)
    val effective = limit.coerceIn(minimum, maximum)
    val choices = remember(providers) {
        providers.filter { it.enabled }.flatMap { provider ->
            provider.models.filter { it.type == ModelType.CHAT }.map { model ->
                model.id to "${provider.name} · ${model.displayName.ifBlank { model.modelId }}"
            }
        }.distinctBy { it.first }
    }
    var picking by remember(original?.id) { mutableStateOf(false) }
    if (picking) {
        var query by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { picking = false }, title = { Text("规划模型（可选）") }, text = {
            Column {
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("搜索已启用的聊天模型") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { planner = null; picking = false }) { Text("不使用 · 仅本地规划") }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(choices.filter { it.second.contains(query.trim(), ignoreCase = true) }) { item ->
                        Text(item.second, Modifier.fillMaxWidth().clickable {
                            planner = item.first; picking = false
                        }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { picking = false }) { Text("返回") } })
        return
    }
    fun swap(i: Int, j: Int) {
        if (i in order.indices && j in order.indices) {
            order = order.toMutableList().also { it[i] = order[j]; it[j] = order[i] }
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (original == null) "创建群聊" else "群成员与发言顺序") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                if (original == null) item {
                    OutlinedTextField(name, { name = it.take(48) }, singleLine = true, label = { Text("群名称") })
                }
                item {
                    Text("本地发言顺序", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        modes.forEach { (key, title) ->
                            FilterChip(selected = mode == key, onClick = { mode = key }, label = { Text(title) })
                        }
                    }
                    Text(when (mode) {
                        "rotate" -> "按上次首位轮换。"
                        "random" -> "每轮重新打乱，首轮每人一次机会。"
                        else -> "从上到下依次回复。"
                    }, style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.fillMaxWidth().clickable { picking = true }.padding(vertical = 10.dp)) {
                        Text("规划模型（可选）  ›", style = MaterialTheme.typography.titleSmall)
                        Text(if (planner == null) "不使用 · 仅本地规划" else
                            choices.find { it.first == planner }?.second ?: "不可用 · 回退本地",
                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        if (choices.any { it.first == planner }) Text("未指定对象时每轮最多额外请求一次，只发送成员名和最近最多 6 条全员可见的群聊正文，不发送工具记录。只建议谁先说，超时或无建议按本地顺序。",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("允许自由接话", Modifier.weight(1f))
                        Switch(checked = free, onCheckedChange = { free = it })
                    }
                    if (free) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("全群发言上限", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { limit = effective - 1 }, enabled = effective > minimum) { Text("−") }
                            Text(effective.toString())
                            IconButton(onClick = { limit = effective + 1 }, enabled = effective < maximum) { Text("＋") }
                        }
                        Text("每次发送或点「让他们聊」分别计算，含首轮。一次回复拆成多条只算一次，可提前结束。",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("允许首轮沉默", Modifier.weight(1f))
                        Checkbox(checked = silent, onCheckedChange = { silent = it })
                    }
                    Text("勾选后成员可以不回复你的消息。「让他们聊」始终允许沉默。判断沉默也会调用模型。", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text("输入 @ 或长按头像指定本轮回答者；双击头像让对方优先回复。群内拍一拍沿用个人卡设置。",
                        style = MaterialTheme.typography.bodySmall)
                    Text(when (mode) {
                        "random" -> "群成员"
                        "rotate" -> "轮换顺序"
                        else -> "发言顺序"
                    }, style = MaterialTheme.typography.titleSmall)
                }
                items(order.size, key = { "in:${order[it]}" }) { i ->
                    val id = order[i]
                    val label = roles[id]?.name?.ifBlank { "默认助手" } ?: "已失效"
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(when (mode) {
                            "random" -> label
                            "rotate" -> "↻  $label"
                            else -> "${i + 1}. $label"
                        }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (mode != "random") {
                            IconButton(onClick = { swap(i, i - 1) }, enabled = i > 0) { Text("↑") }
                            IconButton(onClick = { swap(i, i + 1) }, enabled = i < order.lastIndex) { Text("↓") }
                        }
                        IconButton(onClick = { order = order - id }) { Text("移出", style = MaterialTheme.typography.labelMedium) }
                    }
                }
                item {
                    HorizontalDivider()
                    Text(if (people.size < 2) "请先创建至少两张单人角色卡" else "选择成员（至少两位）",
                        Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                }
                items(candidates, key = { "out:${it.id}" }) { person ->
                    Text("＋  ${person.name.ifBlank { "默认助手" }}", Modifier.fillMaxWidth().clickable {
                        if (person.id !in order) order = order + person.id
                    }.padding(vertical = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = order.distinct().size >= 2 && order.all { it in roles } && (original != null || name.isNotBlank()),
                onClick = {
                    val previous = original?.groupMembers.orEmpty()
                    val added = order.filterNot { it in previous }
                    val epochs = original?.groupEpochs.orEmpty().filterKeys { it in order } + added.associateWith { Uuid.random() }
                    val card = original ?: Assistant(name = name.trim(), useAssistantAvatar = true,
                        localTools = emptyList(), allowIncomingVoiceCalls = false, allowSelfCustomization = false,
                        enableAvatarInteractions = false, enableMessageReactions = false)
                    save(card.copy(groupMembers = order.distinct(), groupEpochs = epochs,
                        groupOrder = mode, groupPlannerId = planner, groupFreeReply = free,
                        groupAllowSilence = silent, groupReplyLimit = effective))
                }) { Text(if (original == null) "创建" else "保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun GroupPromptDialog(card: Assistant, dismiss: () -> Unit, save: (Assistant) -> Unit) {
    var prompt by remember(card.id) { mutableStateOf(card.systemPrompt) }
    var continuation by remember(card.id) { mutableStateOf(card.continuationPrompt()) }
    var editingContinuation by remember(card.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("群聊提示词") }, text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!editingContinuation, { editingContinuation = false }, { Text("共同设定") })
                FilterChip(editingContinuation, { editingContinuation = true }, { Text("续聊提示词") })
            }
            if (editingContinuation) {
                OutlinedTextField(continuation, { continuation = it }, Modifier.fillMaxWidth().weight(1f, fill = false),
                    minLines = 4, maxLines = 8, label = { Text("仅在「让他们聊」时追加") })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("留空使用默认内容", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { continuation = DEFAULT_GROUP_CONTINUATION_PROMPT }) { Text("恢复默认") }
                }
            } else {
                OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth().weight(1f, fill = false),
                    minLines = 4, maxLines = 10, label = { Text("共同场景与规则（可选）") })
            }
        }
    }, confirmButton = { TextButton(onClick = {
        save(card.copy(systemPrompt = prompt, groupContinuationPrompt = continuation.takeUnless {
            it.isBlank() || it == DEFAULT_GROUP_CONTINUATION_PROMPT
        }.orEmpty()))
    }) { Text("保存") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
