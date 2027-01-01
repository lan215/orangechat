/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.ai.provider.providers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 合并连续相邻的 ASSISTANT 消息（例如正常回复后紧跟一条带工具卡片的主动消息）。
 * 这样在 Gemini / Claude 等严格要求角色交替的协议中，后续的 tool_use / functionCall
 * 仍紧跟在前一条 user 或 tool_result 之后，不会因连续两轮 assistant 触发 400。
 */
internal fun mergeConsecutiveAssistantMessages(messages: List<UIMessage>): List<UIMessage> {
    if (messages.size < 2) return messages
    val result = mutableListOf<UIMessage>()
    for (message in messages) {
        val prev = result.lastOrNull()
        if (prev != null && prev.role == MessageRole.ASSISTANT && message.role == MessageRole.ASSISTANT) {
            result[result.lastIndex] = prev.copy(
                parts = prev.parts + message.parts,
                annotations = (prev.annotations + message.annotations).distinct(),
            )
        } else {
            result.add(message)
        }
    }
    return result
}

/**
 * 消息 parts 按工具边界分组的结果
 * - Content: 普通内容（Text、Image、Reasoning 等）
 * - Tools: 连续的已执行工具
 */
internal sealed class PartGroup {
    data class Content(val parts: List<UIMessagePart>) : PartGroup()
    data class Tools(val tools: List<UIMessagePart.Tool>) : PartGroup()
}

/**
 * 将消息 parts 按工具边界分组
 *
 * 例如 [Text1, Tool1, Tool2, Text2, Tool3] 会分组为:
 * - Content([Text1])
 * - Tools([Tool1, Tool2])
 * - Content([Text2])
 * - Tools([Tool3])
 *
 * 这样可以确保 tool_use/functionCall 后面紧跟 tool_result/functionResponse
 */
internal fun groupPartsByToolBoundary(parts: List<UIMessagePart>): List<PartGroup> {
    val groups = mutableListOf<PartGroup>()
    val currentContent = mutableListOf<UIMessagePart>()
    val currentTools = mutableListOf<UIMessagePart.Tool>()

    fun flushContent() {
        if (currentContent.isNotEmpty()) {
            groups.add(PartGroup.Content(currentContent.toList()))
            currentContent.clear()
        }
    }

    fun flushTools() {
        if (currentTools.isNotEmpty()) {
            groups.add(PartGroup.Tools(currentTools.toList()))
            currentTools.clear()
        }
    }

    for (part in parts) {
        if (part is UIMessagePart.Tool && part.isExecuted) {
            flushContent()
            currentTools.add(part)
        } else {
            flushTools()
            currentContent.add(part)
        }
    }

    flushContent()
    flushTools()
    return groups
}
