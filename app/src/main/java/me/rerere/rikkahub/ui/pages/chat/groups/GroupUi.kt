package me.rerere.rikkahub.ui.pages.chat.groups

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.window.Dialog

@Composable
internal fun GroupEditor(vm: GroupVM, enter: Boolean) {
    val roles by vm.roles.collectAsStateWithLifecycle()
    val card = vm.editing
    if (vm.creating || card != null) {
        var name by rememberSaveable(card?.id) { mutableStateOf(card?.name.orEmpty()) }
        var prompt by rememberSaveable(card?.id) { mutableStateOf(card?.prompt.orEmpty()) }
        val available = roles.map { it.id.toString() }
        var selected by remember(card?.id) { mutableStateOf(card?.members.orEmpty().filter { it in available }) }
        fun close() { if (!vm.busy) { vm.editing = null; vm.creating = false; vm.notice = null } }
        AlertDialog(onDismissRequest = { close() }, title = { Text(if (card == null) "创建群聊" else "群聊设置") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 430.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("群名称") }) }
                    item { OutlinedTextField(prompt, { prompt = it.take(2000) }, maxLines = 4, label = { Text("群聊共同提示词（可选）") }) }
                    item { Text("按勾选顺序发言 · 至少两位", style = MaterialTheme.typography.labelLarge) }
                    if (roles.size < 2) item { Text("请先创建两张单人角色卡。") }
                    items(roles, key = { it.id.toString() }) { role ->
                        val id = role.id.toString()
                        val index = selected.indexOf(id)
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (index >= 0) selected - id else selected + id
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = index >= 0, onCheckedChange = null)
                            Text(role.groupLabel(), Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (index >= 0) Text("${index + 1}", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    item { Text("设置适用于本群所有会话。新成员只接收加入后的消息，移除成员不会删除原角色卡。", style = MaterialTheme.typography.bodySmall) }
                    vm.notice?.let { warning -> item { Text(warning, color = MaterialTheme.colorScheme.error) } }
                }
            }, confirmButton = {
                TextButton(enabled = !vm.busy && name.isNotBlank() && selected.size >= 2 && selected.all { it in available }, onClick = {
                    val edited = card?.copy(name = name.trim(), members = selected, prompt = prompt.trim())
                        ?: GroupCard(name = name.trim(), members = selected, prompt = prompt.trim())
                    vm.save(edited, enter)
                }) { Text(if (card == null) "创建" else "保存") }
            }, dismissButton = { TextButton(onClick = { close() }) { Text("取消") } })
    }
    vm.creatingThread?.let { group ->
        var name by rememberSaveable(group.id) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { vm.creatingThread = null }, title = { Text("新建群会话") },
            text = { OutlinedTextField(name, { name = it.take(50) }, label = { Text("会话标题") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.newThread(group, name) }, enabled = !vm.busy && name.isNotBlank()) { Text("新建") } },
            dismissButton = { TextButton(onClick = { vm.creatingThread = null }) { Text("取消") } })
    }
}

@Composable
internal fun GroupChooser(vm: GroupVM, enter: Boolean) {
    val book by vm.book.collectAsStateWithLifecycle()
    if (vm.showCards) {
        Dialog(onDismissRequest = { vm.showCards = false }) {
            Surface(shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("群聊卡", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { vm.notice = null; vm.creating = true }, enabled = !vm.busy) { Text("＋ 创建群聊") }
                    }
                    if (book.cards.isEmpty()) Text("选择现有角色组成群聊。每个群能开多个会话，不需要额外的模型或记忆库。", Modifier.padding(vertical = 12.dp))
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(book.cards, key = { it.id }) { card ->
                            val rooms = book.threads.filter { it.groupId == card.id }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(card.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                if (enter) TextButton(onClick = { vm.creatingThread = card }, enabled = !vm.busy) { Text("新会话") }
                                TextButton(onClick = { vm.notice = null; vm.editing = card }, enabled = !vm.busy) { Text("设置") }
                            }
                            if (enter) rooms.forEach { thread ->
                                Text(thread.name, Modifier.fillMaxWidth().clickable { vm.open(thread.id) }.padding(12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else Text("${card.members.size} 位角色 · ${rooms.size} 个会话", style = MaterialTheme.typography.bodySmall)
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        }
                    }
                    TextButton(onClick = { vm.showCards = false }, modifier = Modifier.align(Alignment.End)) { Text("关闭") }
                }
            }
        }
    }
    GroupEditor(vm, enter)
}

@Composable
internal fun GroupChat(vm: GroupVM, onDrawer: () -> Unit, drawerOpen: Boolean) {
    val book by vm.book.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val room = book.threads.find { it.id == vm.roomId }
    val card = book.cards.find { it.id == room?.groupId }
    BackHandler(enabled = !drawerOpen) { vm.open(null) }
    if (room == null || card == null) {
        TextButton(onClick = { vm.open(null) }, modifier = Modifier.statusBarsPadding()) { Text("返回聊天") }
        return
    }
    val list = rememberLazyListState()
    var draft by rememberSaveable(room.id) { mutableStateOf("") }
    var online by remember(room.id, card.members) { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("开启模型回复？") },
        text = { Text("开启后，每次发送将依次请求 ${card.members.size} 位成员各自的模型，可能产生费用。会带上当前群会话的近期文字，不会带入本地试写、其他群会话或私聊记录。暂不调用插件或记忆工具。") },
        confirmButton = { TextButton(onClick = { online = true; confirm = false }) { Text("开启") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    LaunchedEffect(room.id, room.lines.size) {
        if (room.lines.isNotEmpty()) list.scrollToItem(room.lines.lastIndex)
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDrawer) { Text("会话") }
                Column(Modifier.weight(1f)) {
                    Text(card.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(room.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { vm.creatingThread = card }, enabled = !vm.busy) { Text("新会话") }
                TextButton(onClick = { vm.notice = null; vm.editing = card }, enabled = !vm.busy) { Text("设置") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(card.members.joinToString(" · ") { key -> roles.find { it.id.toString() == key }?.groupLabel() ?: "已移除" },
                    Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                TextButton(enabled = !vm.busy, onClick = { if (online) online = false else confirm = true }) { Text(if (online) "模型回复已开" else "仅本地试写") }
            }
            HorizontalDivider()
            if (room.lines.isEmpty()) Text("新会话从这里开始 · 不会带入其他窗口的聊天", Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(room.lines, key = { it.id }) { line ->
                    val mine = line.speaker == null
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                        Text(if (line.localOnly) "${line.name} · 仅本机" else line.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Surface(shape = MaterialTheme.shapes.large, color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            SelectionContainer { Text(line.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                        }
                    }
                }
            }
            if (vm.status.isNotBlank()) Text(vm.status, style = MaterialTheme.typography.labelSmall)
            vm.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                OutlinedTextField(draft, { draft = it }, modifier = Modifier.weight(1f), maxLines = 4, enabled = !vm.busy,
                    placeholder = { Text(if (online) "发到群聊" else "仅保存在本机") })
                if (vm.busy) TextButton(onClick = vm::stop) { Text("停止") }
                else TextButton(enabled = draft.isNotBlank(), onClick = {
                    vm.send(room.id, draft.trim(), online) { draft = "" }
                }) { Text(if (online) "发送" else "记录") }
            }
        }
    }
}
