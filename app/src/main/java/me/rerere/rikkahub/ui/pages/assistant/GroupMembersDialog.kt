package me.rerere.rikkahub.ui.pages.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.Assistant
import kotlin.uuid.Uuid

@Composable
internal fun GroupMembersDialog(
    available: List<Assistant>, original: Assistant?, dismiss: () -> Unit, save: (Assistant) -> Unit,
) {
    val people = available.filter { it.groupMembers == null && it.id != original?.id }
    val roles = people.associateBy { it.id }
    var name by remember(original?.id) { mutableStateOf(original?.name.orEmpty()) }
    var order by remember(original?.id) { mutableStateOf(original?.groupMembers.orEmpty()) }
    val candidates = people.filterNot { it.id in order }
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
                    Text("从上到下依次回复，每人一轮。每次发送会分别调用成员的模型。",
                        Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                }
                items(order.size, key = { "in:${order[it]}" }) { i ->
                    val id = order[i]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ${roles[id]?.name?.ifBlank { "默认助手" } ?: "已失效"}",
                            Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { swap(i, i - 1) }, enabled = i > 0) { Text("↑") }
                        IconButton(onClick = { swap(i, i + 1) }, enabled = i < order.lastIndex) { Text("↓") }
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
                    save(card.copy(groupMembers = order.distinct(), groupEpochs = epochs))
                }) { Text(if (original == null) "创建" else "保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun GroupPromptDialog(card: Assistant, dismiss: () -> Unit, save: (Assistant) -> Unit) {
    var prompt by remember(card.id) { mutableStateOf(card.systemPrompt) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("群聊提示词") }, text = {
        OutlinedTextField(prompt, { prompt = it }, minLines = 4, maxLines = 10,
            label = { Text("共同场景与规则（可选）") })
    }, confirmButton = { TextButton(onClick = { save(card.copy(systemPrompt = prompt)) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}
