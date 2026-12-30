package me.rerere.rikkahub.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.handleMessageChunk
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.buildAssistantGenerationParams
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.getChatModelForAssistant
import me.rerere.rikkahub.data.model.Assistant
import java.time.Instant
import kotlin.uuid.Uuid

internal fun Assistant.audience(): List<Uuid>? = groupMembers?.map { groupEpochs[it] ?: it }

// Only text visible to this membership epoch; no private chats, tools or other agents' system prompts.
internal fun groupHistory(history: List<UIMessage>, group: Assistant, actor: Assistant): List<UIMessage> {
    require(actor.id in group.groupMembers.orEmpty() && actor.groupMembers == null)
    val epoch = group.groupEpochs[actor.id] ?: actor.id
    val limit = actor.contextMessageSize.takeIf { it > 0 } ?: 30
    return history.asSequence().filter { epoch in it.groupAudience.orEmpty() }.mapNotNull { line ->
        val text = line.toText().trim()
        if (text.isEmpty()) return@mapNotNull null
        when (line.role) {
            MessageRole.USER -> UIMessage.user("[用户] $text")
            MessageRole.ASSISTANT -> if (line.groupSpeaker == actor.id) UIMessage.assistant(text)
                else UIMessage.user("[群成员 · ${line.groupSpeakerName ?: "其他成员"}] $text")
            else -> null
        }
    }.toList().takeLast(limit).dropWhile { it.role == MessageRole.ASSISTANT }
}

internal suspend fun ChatService.completeGroupTurn(
    session: ConversationSession, group: Assistant, range: ClosedRange<Int>?,
    store: SettingsStore, providers: ProviderManager, usage: UsageRecorder,
): Boolean {
    val members = group.groupMembers.orEmpty()
    require(members.distinct().size == members.size && members.size >= 2) { "请在群聊卡里选择至少两位成员" }
    val start = session.state.value
    val target = range?.let { start.messageNodes.getOrNull(it.endInclusive + 1) }
    val retry = target?.currentMessage?.groupSpeaker
    if (range != null) require(retry != null && retry in members) { "不能为已移出的成员重新生成" }
    val sequence = retry?.let { listOf(it) } ?: members
    val available = store.settingsFlow.value
    require(members.all { id -> available.assistants.any { it.id == id && it.groupMembers == null } }) {
        "群成员已变动，请先在角色卡中更新成员列表"
    }
    var replies = 0
    try {
        for (id in sequence) {
            currentCoroutineContext().ensureActive()
            val live = store.settingsFlow.value
            check(live.getAssistantById(group.id) == group) { "群聊设置已更改，请重新发送" }
            val actor = live.getAssistantById(id)?.takeIf { it.groupMembers == null } ?: error("群成员不存在")
            val label = actor.name.ifBlank { "角色 ${id.toString().take(6)}" }
            val model = live.getChatModelForAssistant(id)?.copy(tools = emptySet())
            val provider = model?.findProvider(live.providers)
            if (model == null || provider == null || !provider.enabled) {
                addError(IllegalStateException("请检查 $label 的模型和供应商设置"), session.id)
                continue
            }
            val previous = session.state.value
            check(previous.assistantId == group.id)
            val visible = previous.messagesForGeneration(range)
            val lastUser = visible.lastOrNull { it.role == MessageRole.USER }
            require(lastUser != null && lastUser.parts.all { it is UIMessagePart.Text } && lastUser.toText().isNotBlank()) {
                "群聊目前仅支持文字"
            }
            val history = groupHistory(visible, group, actor)
            if (history.isEmpty() || (group.groupEpochs[id] ?: id) !in lastUser.groupAudience.orEmpty()) continue
            val user = live.displaySetting.userNickname.ifBlank { "用户" }
            val names = members.joinToString("、") { member -> live.getAssistantById(member)?.name.orEmpty().ifBlank { "默认助手" } }
            val system = actor.systemPrompt.replace("{{char}}", label).replace("{{user}}", user)
                .replace("{{model_name}}", model.displayName) +
                "\n群聊：${group.name}。用户：$user。成员：$names。\n${group.systemPrompt}\n你是 $label，只发表自己的回复，不替他人说话，不加名字前缀。此轮仅支持文字，不调用工具。"
            val input = listOf(UIMessage.system(system)) + history
            session.processingStatus.value = "$label 正在输入…"
            val output = try {
                withTimeoutOrNull(120000L) {
                    withContext(Dispatchers.IO) {
                        val api = usage.wrap(providers.getProviderByType(provider), UsageTag(UsageSource.CHAT, actor.id, session.id))
                        // Never reuse a private or another member's remote thread.
                        val params = buildAssistantGenerationParams(actor, model, provider, emptyList(), Uuid.random().toString())
                        if (actor.streamOutput) {
                            var result = input
                            api.streamText(providerSetting = provider, messages = input, params = params).collect { chunk ->
                                result = result.handleMessageChunk(chunk, model)
                            }
                            result.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.toText()
                        } else api.generateText(providerSetting = provider, messages = input, params = params)
                            .choices.firstOrNull()?.message?.toText()
                    }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            if (output.isNullOrBlank()) {
                addError(IllegalStateException("$label 未返回文字，请检查该成员的模型配置或网络"), session.id)
                continue
            }
            val reply = UIMessage.assistant(output.trim()).copy(modelId = model.id, groupSpeaker = id,
                groupSpeakerName = label, groupAudience = group.audience())
            session.withStateLock {
                currentCoroutineContext().ensureActive()
                val latest = session.state.value
                val now = store.settingsFlow.value
                check(now.getAssistantById(group.id) == group && now.getAssistantById(id) == actor &&
                    latest.assistantId == group.id && latest.currentMessages == previous.currentMessages &&
                    latest.compressionRevision == previous.compressionRevision) { "群聊或会话已变化，回复已停止" }
                val destination = if (target == null) emptyMap() else mapOf(reply.id to target.id)
                val updated = latest.updateCurrentMessages(listOf(reply), destination)
                saveConversationLocked(session.id, updated.copy(updateAt = Instant.now(),
                    title = latest.title.ifBlank { lastUser.toText().lineSequence().first().take(32) }))
            }
            replies++
        }
    } finally { session.processingStatus.value = null }
    return replies > 0
}
