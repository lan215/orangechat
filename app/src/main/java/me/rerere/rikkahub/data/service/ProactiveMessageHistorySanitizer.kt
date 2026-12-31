/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.service

import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.canResumeToolExecution
import me.rerere.rikkahub.data.ai.recoverToolHistoryForRequest

private const val RECENT_PROACTIVE_TOOL_OUTPUT_CHARS = 4_000
private const val OLDER_PROACTIVE_TOOL_OUTPUT_CHARS = 1_200
private const val OLDER_PROACTIVE_TOOL_INPUT_CHARS = 800

private fun compactProactiveToolForContext(
    tool: UIMessagePart.Tool,
    isMostRecentProactive: Boolean,
): UIMessagePart.Tool {
    val outputLimit = if (isMostRecentProactive) RECENT_PROACTIVE_TOOL_OUTPUT_CHARS else OLDER_PROACTIVE_TOOL_OUTPUT_CHARS
    val suffix = if (isMostRecentProactive) {
        "\n…（完整内容已归档，如需细节可用 activity_history 查询）"
    } else {
        "\n…（较早活动的长工具输出已折叠摘要，完整内容可用 activity_history 查询）"
    }
    val compactedInput = if (!isMostRecentProactive && tool.input.length > OLDER_PROACTIVE_TOOL_INPUT_CHARS) {
        tool.input.take(OLDER_PROACTIVE_TOOL_INPUT_CHARS) + "…(truncated)"
    } else {
        tool.input
    }
    val compactedOutput = tool.output.map { part ->
        if (part is UIMessagePart.Text && part.text.length > outputLimit) {
            part.copy(text = part.text.take(outputLimit) + suffix)
        } else {
            part
        }
    }
    return if (compactedInput == tool.input && compactedOutput == tool.output) {
        tool
    } else {
        tool.copy(input = compactedInput, output = compactedOutput)
    }
}

/**
 * 已发送的主动消息仍属于真实对话历史。
 * 保留其中的工具调用与结果、文字及媒体（让助手记住玩过的游戏和做过的事），
 * 仅在不需要保留思考链时去掉可见 Reasoning；同时对过长的工具文本输出按新旧分级做温和摘要，
 * 避免多局游戏把上下文撑爆、频繁触发压缩。
 */
internal fun sanitizeProactiveHistory(
    messages: List<UIMessage>,
    proactiveMessageIds: Set<String>,
    preserveReasoning: Boolean = false,
): List<UIMessage> {
    val lastProactiveIdx = messages.indexOfLast {
        it.role == MessageRole.ASSISTANT && it.id.toString() in proactiveMessageIds
    }
    return messages.mapIndexedNotNull { index, message ->
        if (message.role != MessageRole.ASSISTANT || message.id.toString() !in proactiveMessageIds) {
            return@mapIndexedNotNull message
        }

        val isMostRecent = index == lastProactiveIdx
        val baseParts = if (preserveReasoning) {
            message.parts
        } else {
            message.parts.filterNot { it is UIMessagePart.Reasoning }
        }
        val compactedParts = baseParts.map { part ->
            if (part is UIMessagePart.Tool) compactProactiveToolForContext(part, isMostRecent) else part
        }
        val hasContent = preserveReasoning || compactedParts.any { part ->
            when (part) {
                is UIMessagePart.Text -> part.text.isNotBlank()
                else -> true
            }
        }
        if (!hasContent) null else message.copy(parts = compactedParts)
    }
}

/**
 * Remove tool parts only from leading ASSISTANT messages that precede the first USER message
 * (e.g. when a context window slices right before a tool-bearing assistant message), so strict
 * alternation providers like Gemini never receive a leading functionCall without a user turn,
 * while retaining full tool history after the first USER turn.
 */
internal fun stripLeadingAssistantToolParts(messages: List<UIMessage>): List<UIMessage> {
    var seenUser = false
    return messages.mapNotNull { message ->
        if (message.role == MessageRole.USER) {
            seenUser = true
            return@mapNotNull message
        }
        if (seenUser || message.role != MessageRole.ASSISTANT || message.getTools().isEmpty()) {
            return@mapNotNull message
        }
        message.copy(parts = message.parts.filterNot { it is UIMessagePart.Tool })
            .takeIf { it.parts.isNotEmpty() }
    }
}

/** Remove old tool protocol parts when this proactive run exposes no tools. */
internal fun stripHistoricalToolParts(messages: List<UIMessage>): List<UIMessage> = messages.mapNotNull { message ->
    if (message.role != MessageRole.ASSISTANT || message.getTools().isEmpty()) return@mapNotNull message
    message.copy(parts = message.parts.filterNot { it is UIMessagePart.Tool })
        .takeIf { it.parts.isNotEmpty() }
}

internal fun isDeepSeekCompatible(providerSetting: ProviderSetting, model: Model): Boolean {
    val openAi = providerSetting as? ProviderSetting.OpenAI ?: return false
    return openAi.baseUrl.contains("deepseek", ignoreCase = true) ||
        model.modelId.contains("deepseek", ignoreCase = true) ||
        Regex("(^|[-_/])ds(?:[-_/]|$)", RegexOption.IGNORE_CASE).containsMatchIn(model.modelId)
}

/**
 * 过滤历史消息中"悬空"的工具调用：
 * 若某条消息存在未执行(isExecuted=false)且不可恢复(approvalState.canResumeToolExecution()==false)的工具调用，
 * 直接把整条消息从历史里剔除，避免把结构不完整的 tool_use 发给 API 触发 400。
 */
internal fun filterInvalidToolMessages(messages: List<UIMessage>, json: Json): List<UIMessage> {
    return messages.recoverToolHistoryForRequest(json, allowLastMessageResume = false).filterNot { message ->
        val tools = message.getTools()
        val hasPendingTools = tools.any { !it.isExecuted }
        if (!hasPendingTools) return@filterNot false
        val hasResumableTool = tools.any { !it.isExecuted && it.approvalState.canResumeToolExecution() }
        !hasResumableTool
    }
}

/**
 * 合并相邻同角色消息（ASSISTANT-ASSISTANT / USER-USER 都要合并），
 * 避免相邻同角色消息触发 Anthropic 等 API 的 400 错误
 * （"roles must alternate between user and assistant"）。
 */
internal fun mergeAdjacentSameRoleMessages(messages: List<UIMessage>): List<UIMessage> {
    if (messages.size < 2) return messages
    return messages.fold(emptyList()) { acc, msg ->
        val prev = acc.lastOrNull()
        if (prev != null && prev.role == msg.role) {
            acc.dropLast(1) + prev.copy(parts = prev.parts + msg.parts)
        } else {
            acc + msg
        }
    }
}
