/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.service

import android.content.Context
import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.GenerationToolApproval
import me.rerere.rikkahub.data.ai.GenerationToolUpdate
import me.rerere.rikkahub.data.ai.executeGenerationToolBatch
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.generateModelTurn
import me.rerere.rikkahub.data.ai.hasDurableToolEvidence
import me.rerere.rikkahub.data.ai.recoverToolHistoryForRequest
import me.rerere.rikkahub.data.ai.replaceLastGenerationTools
import me.rerere.rikkahub.data.ai.runGenerationToolLoop
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.withExecutionCheckpoint
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.gongdu.GongduToolResultTransformer
import me.rerere.rikkahub.data.interaction.ChatInteractionRepository
import me.rerere.rikkahub.data.interaction.ReactionContextTurn
import me.rerere.rikkahub.data.interaction.withInteractionRequestScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.video.withoutHistoricalCameraImages
import me.rerere.rikkahub.service.ChatService
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val RUNNER_TAG = "ProactiveMessageTrigger"
internal const val PROACTIVE_SOFT_WRAP_UP_MILLIS = 510_000L
private const val PROACTIVE_WRAP_UP_REMAINING_STEPS = 3
private const val PROACTIVE_WRAP_UP_REMAINING_DAILY_TURNS = 4

private val POLLING_EXEMPT_DISPLAY_NAMES = setOf(
    "wait",
    "poll",
    "sleep",
    "status",
    "check_status",
    "travel_status",
)

/**
 * Detects suspected dead loops when the exact same tool is called consecutively with identical
 * input and returns identical output. Normal polling/status tools are exempt.
 */
internal class ProactiveLoopGuard {
    private var lastSignature: String? = null
    private var consecutiveCount: Int = 0
    var warningMessage: String? = null
        private set
    var shouldStopTools: Boolean = false
        private set

    fun record(call: UIMessagePart.Tool) {
        if (call.toolName in me.rerere.rikkahub.data.ai.tools.loading.TOOL_LOADING_META_NAMES) {
            return
        }
        val displayName = me.rerere.rikkahub.data.ai.tools.ToolNaming.toDisplayName(call.toolName).lowercase()
        if (displayName in POLLING_EXEMPT_DISPLAY_NAMES) {
            lastSignature = null
            consecutiveCount = 0
            warningMessage = null
            return
        }
        val normalizedInput = call.input.trim().replace(Regex("\\s+"), " ")
        val outputSignature = call.output.joinToString("|") { part ->
            when (part) {
                is UIMessagePart.Text -> "T:${part.text.trim().take(500)}"
                is UIMessagePart.Image -> "I:${part.url}"
                is UIMessagePart.Audio -> "A:${part.url}"
                else -> part::class.simpleName.orEmpty()
            }
        }
        val signature = "${call.toolName}\u0000$normalizedInput\u0000$outputSignature"
        if (signature == lastSignature) {
            consecutiveCount++
        } else {
            lastSignature = signature
            consecutiveCount = 1
            warningMessage = null
        }
        when {
            consecutiveCount >= 4 -> {
                shouldStopTools = true
                warningMessage = "检测到连续 $consecutiveCount 次以相同参数调用 ${call.toolName} 且结果完全一致，已暂停本轮工具调用，请整理进度并收尾（未完事项可用 [TODO:事项内容] 记下）。"
            }
            consecutiveCount == 3 -> {
                warningMessage = "提示：已连续 3 次以相同参数调用 ${call.toolName} 且结果未变化，可能陷入重复循环。请换一种做法、先用 proactive_memo 记下未完事项，或直接收尾。"
            }
        }
    }
}

internal fun appendRequestSystemNotice(messages: List<UIMessage>, notice: String?): List<UIMessage> {
    if (notice.isNullOrBlank()) return messages
    val idx = messages.indexOfFirst { it.role == MessageRole.SYSTEM }
    return if (idx >= 0) {
        messages.mapIndexed { i, msg ->
            if (i == idx) msg.copy(parts = msg.parts + UIMessagePart.Text("\n\n$notice")) else msg
        }
    } else {
        listOf(UIMessage.system(notice)) + messages
    }
}

internal fun trackGeneratedProactiveMessage(
    id: Uuid,
    trace: ProactiveMessageTrace,
    runAssistantMessageIds: MutableSet<Uuid>,
    protectedMessageIds: Set<Uuid>,
) {
    if (!registerProactiveRunMessageId(
            messageId = id,
            protectedMessageIds = protectedMessageIds,
            runMessageIds = runAssistantMessageIds,
        )
    ) {
        trace.event(
            "ownership_collision",
            "message=${ProactiveMessageTrace.safeId(id)} protected=true",
        )
        error("Proactive generation attempted to overwrite a pre-existing message")
    }
}

internal class ProactiveToolGenerationRunner(
    private val context: Context,
    private val chatService: ChatService,
    private val filesManager: FilesManager,
    private val chatInteractionRepository: ChatInteractionRepository,
    private val executor: ProactiveTaskExecutor,
    private val json: Json,
    private val outputTransformers: List<OutputMessageTransformer>,
    private val maxToolSteps: Int,
) {
    suspend fun generateWithTools(
        conversationId: Uuid,
        providerImpl: Provider<ProviderSetting>,
        providerSetting: ProviderSetting,
        initialMessages: List<UIMessage>,
        params: TextGenerationParams,
        tools: List<Tool>,
        model: Model,
        assistant: Assistant,
        settings: Settings,
        trace: ProactiveMessageTrace,
        runAssistantMessageIds: MutableSet<Uuid>,
        protectedMessageIds: Set<Uuid>,
        activityStore: ProactiveActivityStore,
        reactionTurn: ReactionContextTurn,
        task: ProactiveTask,
        requireContact: Boolean = false,
        startedAtMillis: Long = System.currentTimeMillis(),
        softWrapUpMillis: Long = PROACTIVE_SOFT_WRAP_UP_MILLIS,
        remainingDailyTurns: suspend () -> Int = { Int.MAX_VALUE },
        stepSnapshotProvider: (suspend (step: Int, isFinalTurn: Boolean) -> me.rerere.rikkahub.data.ai.tools.loading.ToolStepSnapshot)? = null,
    ): Triple<List<UIMessage>, Boolean, Boolean> {
        var messages = initialMessages
        var hasToolCalls = false
        var hasJumpFlag = false
        val loopGuard = ProactiveLoopGuard()
        val runArchive = ProactiveRunArchive(context, assistant.id.toString(), conversationId.toString())
        var pendingNotice: String? = null
        var currentStepCatalogPrompt: String = ""

        suspend fun persistToolCheckpoint(call: UIMessagePart.Tool) {
            // Persist the full tool receipt before changing the UI projection or continuing.
            runArchive.recordTool(task.taskId, call)
            val checkpointed = reactionTurn.markPending(messages.replaceLastGenerationTools(listOf(call)))
            trackGeneratedProactiveMessage(
                checkpointed.last().id,
                trace,
                runAssistantMessageIds,
                protectedMessageIds,
            )
            messages = checkpointed
            when (call.executionCheckpointState) {
                "started" -> activityStore.append(
                    ProactiveActivity(
                        id = "tool-start:${call.toolCallId}",
                        timestamp = System.currentTimeMillis(),
                        outcome = "开始尝试后台工具；如无后续返回记录，结果尚未确认，勿盲目重试",
                        note = call.toolName.take(80),
                        toolDetails = listOf(proactiveToolDetail(call)),
                        archiveRunId = task.taskId,
                    ),
                )

                "completed", "failed" -> {
                    runCatching {
                        activityStore.append(
                            ProactiveActivity(
                                id = "tool:${call.toolCallId}",
                                timestamp = System.currentTimeMillis(),
                                outcome = "后台工具调用已返回；如需确认结果，应核查业务状态，不要盲目重复执行",
                                toolNames = listOf(call.toolName.take(80)),
                                toolDetails = listOf(proactiveToolDetail(call)),
                                archiveRunId = task.taskId,
                            ),
                        )
                    }.onFailure { Log.w(RUNNER_TAG, "Could not persist background tool receipt", it) }
                    trace.event(
                        "tool_result",
                        "name=${call.toolName} success=${call.executionCheckpointState == "completed"} " +
                            "outputParts=${call.output.size}",
                    )
                }
            }
        }

        messages = runGenerationToolLoop(
            initialMessages = initialMessages,
            maxSteps = maxToolSteps,
            reserveFinalModelTurn = true,
            toolLimitError = "Proactive tool limit reached before a final reply",
            toolsForStep = { step ->
                val elapsed = System.currentTimeMillis() - startedAtMillis
                val timeoutWrapUp = step > 0 && elapsed >= softWrapUpMillis
                val remainingSteps = (maxToolSteps - step).coerceAtLeast(0)
                // The first request of a wake can already be the last funded model turn.
                val dailyLeft = if (task.trigger == "manual") Int.MAX_VALUE else remainingDailyTurns()
                val lowDailyWrapUp = dailyLeft <= 1
                pendingNotice = when {
                    loopGuard.shouldStopTools -> loopGuard.warningMessage
                    timeoutWrapUp -> "本轮后台活动已临近时间上限，已停止新的工具调用。请整理当前进度并输出最终结果；还没做完的事可另起一行写 [TODO:未完事项] 留给下次醒来继续。"
                    lowDailyWrapUp -> "今日后台模型轮次即将用完，已停止新的工具调用。请直接收尾并输出最终结果；未完事项可另起一行写 [TODO:未完事项] 留给下次醒来继续。"
                    step == maxToolSteps -> "本轮已达到最大工具步数，请根据已有结果直接输出最终回复；未完事项可另起一行写 [TODO:未完事项] 留给下次醒来。"
                    loopGuard.warningMessage != null -> loopGuard.warningMessage
                    step > 0 && (remainingSteps <= PROACTIVE_WRAP_UP_REMAINING_STEPS || dailyLeft <= PROACTIVE_WRAP_UP_REMAINING_DAILY_TURNS) -> {
                        val effectiveRemaining = minOf(remainingSteps, (dailyLeft - 1).coerceAtLeast(1))
                        "提示：本轮剩余预算不多（约还剩 $effectiveRemaining 步），请开始收尾；若有没做完的事，可调用 proactive_memo 记下留给下次醒来继续。"
                    }
                    else -> null
                }
                val cutTools = step == maxToolSteps || loopGuard.shouldStopTools || timeoutWrapUp || lowDailyWrapUp
                if (stepSnapshotProvider != null) {
                    val snapshot = stepSnapshotProvider(step, cutTools)
                    currentStepCatalogPrompt = if (cutTools) "" else snapshot.catalogPrompt
                    if (cutTools) emptyList() else snapshot.mountedTools
                } else {
                    currentStepCatalogPrompt = ""
                    if (cutTools) emptyList() else tools
                }
            },
            onStep = { step, finalTurn ->
                Log.d(RUNNER_TAG, "generateWithTools: step $step/$maxToolSteps final=$finalTurn")
                trace.event("generation_step", "step=$step final=$finalTurn")
            },
            generateTurn = { turnMessages, turnTools, step ->
                val sourceMessages = chatService.getConversationFlow(conversationId).value.currentMessages.let { source ->
                    val requestedIds = turnMessages.mapTo(hashSetOf()) { it.id }
                    source.take(source.indexOfLast { it.id in requestedIds } + 1)
                }
                val baseRequestMessages = filesManager.validAttachments(
                    mergeAdjacentSameRoleMessages(
                        prepareProactiveToolContinuation(
                            chatInteractionRepository.decorate(
                                turnMessages.withoutHistoricalCameraImages(),
                                conversationId.toString(),
                                assistant,
                                sourceMessages = sourceMessages,
                                turn = reactionTurn,
                            ).recoverToolHistoryForRequest(json, allowLastMessageResume = false),
                        ),
                    ),
                    forSending = true,
                ).filterNot { it.parts.isEmpty() }.transforms(
                    transformers = listOf(GongduToolResultTransformer),
                    context = context,
                    model = model,
                    assistant = assistant,
                    settings = settings,
                ).withoutHistoricalCameraImages()
                val mountedToolPrompts = turnTools
                    .map { it.systemPrompt(model, baseRequestMessages).trim() }
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                val contactNotice = if (requireContact && step > 0 && turnTools.isEmpty()) {
                    "请结合已有结果输出 [CONTACT] 和消息正文，不要重复执行工具。"
                } else ""
                val combinedDynamicNotice = listOf(mountedToolPrompts, currentStepCatalogPrompt, pendingNotice.orEmpty(), contactNotice)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                    .ifBlank { null }
                val requestMessages = appendRequestSystemNotice(baseRequestMessages, combinedDynamicNotice)
                var streamMessages = beginProactiveAssistantTurn(turnMessages, model.id)
                trace.event(
                    "assistant_turn",
                    "step=$step message=${ProactiveMessageTrace.safeId(streamMessages.last().id)} fresh=true",
                )
                streamMessages = executor.networkTurn(task) {
                    generateModelTurn(
                        providerImpl = providerImpl,
                        providerSetting = providerSetting,
                        requestMessages = requestMessages,
                        initialMessages = streamMessages,
                        params = params.copy(tools = turnTools),
                        model = model,
                        stream = assistant.streamOutput,
                        mergeUsage = false,
                        onUpdateMessages = { updated ->
                            updated.lastOrNull { it.role == MessageRole.ASSISTANT }?.let { currentAiMessage ->
                                trackGeneratedProactiveMessage(
                                    currentAiMessage.id,
                                    trace,
                                    runAssistantMessageIds,
                                    protectedMessageIds,
                                )
                            }
                        },
                    )
                }
                val aiMessage = streamMessages.lastOrNull() ?: run {
                    Log.w(RUNNER_TAG, "No message in AI response")
                    return@runGenerationToolLoop turnMessages
                }
                val rawAiText = aiMessage.parts.filterIsInstance<UIMessagePart.Text>()
                    .joinToString("\n") { it.text }
                if (parseProactiveDecision(rawAiText, false).shouldJump) {
                    hasJumpFlag = true
                    Log.d(RUNNER_TAG, "[JUMP] flag detected in raw AI output")
                }
                val processedMessage = listOf(aiMessage).transforms(
                    transformers = outputTransformers,
                    context = context,
                    model = model,
                    assistant = assistant,
                    settings = settings,
                ).first()
                messages = reactionTurn.markPending(turnMessages + processedMessage)
                val toolCalls = processedMessage.getTools().filter { !it.isExecuted }
                trace.event(
                    "model_result",
                    "step=$step shape=${ProactiveMessageTrace.messageShape(processedMessage)} " +
                        "pendingTools=${toolCalls.size}",
                )
                if (toolCalls.isEmpty()) {
                    val now = Clock.System.now()
                    val finalMessage = processedMessage.copy(
                        parts = processedMessage.parts.map { part ->
                            if (part is UIMessagePart.Reasoning && part.finishedAt == null) {
                                part.copy(finishedAt = now)
                            } else {
                                part
                            }
                        },
                    )
                    messages = reactionTurn.markPending(messages.dropLast(1) + finalMessage)
                    trackGeneratedProactiveMessage(
                        finalMessage.id,
                        trace,
                        runAssistantMessageIds,
                        protectedMessageIds,
                    )
                } else {
                    hasToolCalls = true
                    Log.d(RUNNER_TAG, "Tool calls detected: ${toolCalls.size}")
                }
                messages
            },
            executeTool = { toolCall, toolDef, step ->
                executor.requireAllowed(task)
                trace.event(
                    "tool_call",
                    "step=$step name=${toolCall.toolName} id=${ProactiveMessageTrace.safeId(toolCall.toolCallId)} " +
                        "definitionFound=${toolDef != null}",
                )
                if (!toolCall.hasDurableToolEvidence && (toolDef == null || !canExecuteProactiveTool(toolDef.name) ||
                        !backgroundApprovalAllows(toolDef.needsApproval, settings.forceConfirmToolCalls, settings.autoApproveAllTools))) {
                    val rejected = toolCall.copy(
                        output = listOf(
                            UIMessagePart.Text("This tool is disabled in proactive background runs."),
                        ),
                    ).withExecutionCheckpoint("denied")
                    withContext(NonCancellable) { persistToolCheckpoint(rejected) }
                    rejected
                } else {
                    executeGenerationToolBatch(
                        approval = GenerationToolApproval(listOf(toolCall)),
                        definitions = listOfNotNull(toolDef?.withInteractionRequestScope(messages.last().id)),
                        json = json,
                        onCheckpoint = ::persistToolCheckpoint,
                    ).singleOrNull()?.also { executed ->
                        loopGuard.record(executed)
                    } ?: toolCall
                }
            },
            onToolsUpdated = { updated, update ->
                messages = reactionTurn.markPending(updated)
                if (update == GenerationToolUpdate.APPROVAL) {
                    trace.event("tool_approval", "background approval unexpectedly paused")
                }
            },
        )

        return Triple(messages, hasToolCalls, hasJumpFlag)
    }
}
