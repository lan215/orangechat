package me.rerere.rikkahub.ui.pages.chat.groups

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.handleMessageChunk
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.buildAssistantGenerationParams
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getChatModelForAssistant
import me.rerere.rikkahub.data.model.Assistant
import kotlin.uuid.Uuid

internal fun Assistant.groupLabel() = name.trim().ifBlank { "角色 ${id.toString().take(6)}" }

internal fun GroupThread.publicContext(member: String, count: Int): List<UIMessage> {
    val visible = lines.asReversed().asSequence().take((lines.size - (joinedAt[member] ?: 0)).coerceAtLeast(0))
        .filterNot { it.localOnly }.take(count.coerceIn(1, 60)).toList().asReversed()
    return visible.map { line ->
        if (line.speaker == member) UIMessage.assistant(line.text)
        else UIMessage.user("[${if (line.speaker == null) "用户" else "群成员"} · ${line.name}] ${line.text}")
    }.dropWhile { it.role == MessageRole.ASSISTANT }
}

internal class GroupVM(
    app: Application, private val settings: SettingsStore, private val providers: ProviderManager,
    private val usage: UsageRecorder,
) : ViewModel() {
    private val store = GroupStore(app)
    var notice by mutableStateOf<String?>(null)
    val book = store.books.flowOn(Dispatchers.IO).catch { notice = "群聊数据读取失败，请勿清除数据。" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, GroupBook())
    val roles = settings.settingsFlow.map { it.assistants }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, settings.settingsFlow.value.assistants)
    var roomId by mutableStateOf<String?>(null)
    var editing by mutableStateOf<GroupCard?>(null)
    var creating by mutableStateOf(false)
    var creatingThread by mutableStateOf<GroupCard?>(null)
    var showCards by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    private var task: Job? = null
    private fun runOnce(block: suspend () -> Unit) {
        if (busy) return
        notice = null
        busy = true
        task = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "操作未完成，请检查本地存储和角色设置。" }
            finally { busy = false; status = "" }
        }
    }
    fun stop() { task?.cancel() }
    fun open(id: String?) {
        if (id != roomId && status.isNotEmpty()) stop()
        notice = null
        roomId = id
        showCards = false
    }
    fun save(card: GroupCard, enter: Boolean) = runOnce {
        val previous = editing
        val first = GroupThread(groupId = card.id, name = "日常")
        val available = settings.settingsFlow.value.assistants.map { it.id.toString() }.toSet()
        store.change { current ->
            require(card.members.all { it in available })
            if (previous != null) require(previous in current.cards)
            current.saveCard(card).let { if (previous == null) it.addThread(first) else it }
        }
        editing = null
        creating = false
        if (previous == null && enter) open(first.id)
    }
    fun newThread(card: GroupCard, title: String) = runOnce {
        val thread = GroupThread(groupId = card.id, name = title.trim())
        store.change { it.addThread(thread) }
        creatingThread = null
        open(thread.id)
    }
    fun send(id: String, content: String, online: Boolean, saved: () -> Unit) = runOnce {
        val before = book.value
        val thread = before.threads.single { it.id == id }
        val card = before.cards.single { it.id == thread.groupId }
        val user = settings.settingsFlow.value.displaySetting.userNickname.ifBlank { "我" }
        var current = store.change { it.append(id, card, GroupLine(name = user, text = content, localOnly = !online)) }
        saved()
        if (!online || roomId != id) return@runOnce
        val errors = mutableListOf<String>()
        for (member in card.members) {
            currentCoroutineContext().ensureActive()
            if (roomId != id || card !in withContext(Dispatchers.IO) { store.books.first().cards }) break
            val live = settings.settingsFlow.value
            val actor = live.assistants.singleOrNull { it.id.toString() == member }
            if (actor == null) { errors.add("有角色已移除，请编辑群成员"); continue }
            val label = actor.groupLabel()
            val model = live.getChatModelForAssistant(actor.id)
            val provider = model?.findProvider(live.providers)
            if (model == null || provider == null || !provider.enabled) {
                errors.add("$label 未配置可用模型"); continue
            }
            val session = current.threads.single { it.id == id }
            val history = session.publicContext(member, actor.contextMessageSize.takeIf { it > 0 } ?: 30)
            if (history.isEmpty()) continue
            val names = card.members.mapNotNull { key -> live.assistants.find { it.id.toString() == key }?.groupLabel() }
            val prompt = actor.systemPrompt.replace("{{char}}", label).replace("{{user}}", user)
                .replace("{{model_name}}", model.displayName) + "\n群聊：${card.name}。用户：$user。成员：${names.joinToString("、")}。\n${card.prompt}\n你是 $label，只说自己的话，不代替他人发言，不添加发言人前缀。当前仅支持文字，没有可调用的工具。"
            val input = listOf(UIMessage.system(prompt)) + history
            status = "$label 正在输入…"
            val reply = try {
                withTimeoutOrNull(120000L) {
                    withContext(Dispatchers.IO) {
                        val api = usage.wrap(providers.getProviderByType(provider), UsageTag(UsageSource.CHAT, actor.id, Uuid.parse(id)))
                        val token = java.util.UUID.nameUUIDFromBytes("group:$id:$member:${session.generation}".toByteArray()).toString()
                        val params = buildAssistantGenerationParams(actor, model, provider, emptyList(), token)
                        if (actor.streamOutput) {
                            var output = input
                            api.streamText(providerSetting = provider, messages = input, params = params).collect { chunk ->
                                output = output.handleMessageChunk(chunk, model)
                            }
                            output.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.toText()
                        } else {
                            api.generateText(providerSetting = provider, messages = input, params = params)
                                .choices.firstOrNull()?.message?.toText()
                        }
                    }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            if (reply.isNullOrBlank()) { errors.add("$label 本次未能回复"); continue }
            if (roomId != id || settings.settingsFlow.value.assistants.none { it.id == actor.id }) break
            val line = GroupLine(speaker = member, name = label, text = reply.trim())
            current = store.change { it.append(id, card, line) }
        }
        if (errors.isNotEmpty()) notice = "消息已保存在本机。" + errors.joinToString("；")
    }
}
