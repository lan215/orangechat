package me.rerere.rikkahub.data.service

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.ai.transformers.speechTranscript
import me.rerere.rikkahub.data.ai.executionCheckpointState
import me.rerere.rikkahub.data.ai.tools.PROACTIVE_MEMO_TOOL

@Serializable
internal data class ProactiveActivity(
    val id: String,
    val timestamp: Long,
    val outcome: String,
    val note: String = "",
    val toolNames: List<String> = emptyList(),
    val claimedByUserId: String? = null,
    val toolDetails: List<ProactiveToolDetail> = emptyList(),
    val archiveRunId: String? = null,
)

@Serializable
internal data class ProactiveToolDetail(
    val callId: String,
    val name: String,
    val status: String,
    val input: String,
    val output: String,
    val images: List<String> = emptyList(),
)

/** User-visible tool evidence only; reasoning is neither archived nor replayed here. */
internal fun proactiveToolDetail(call: UIMessagePart.Tool): ProactiveToolDetail = ProactiveToolDetail(
    callId = call.toolCallId.take(120),
    name = ProactiveRunArchive.sanitizeEvidence(call.toolName).take(120),
    status = call.executionCheckpointState.orEmpty().take(40),
    input = ProactiveRunArchive.sanitizeEvidence(call.input).take(2000),
    output = ProactiveRunArchive.sanitizeEvidence(call.output.filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n") { it.text }).take(4000)
        .ifBlank { if (call.output.isEmpty()) "尚无返回结果" else "工具返回了图片或其他附件" },
    images = call.output.filterIsInstance<UIMessagePart.Image>().map { ProactiveRunArchive.sanitizeEvidence(it.url) }
        .filter { it.length <= 4096 && !it.startsWith("data:") }.take(4),
)

internal fun proactiveRunToolDetails(messages: List<UIMessage>, runIds: Set<kotlin.uuid.Uuid>): List<ProactiveToolDetail> =
    messages.filter { it.id in runIds }.flatMap { it.getTools() }
        .distinctBy { it.toolCallId }.take(PROACTIVE_MAX_ACTIVITY_DETAILS).map(::proactiveToolDetail)

private fun UIMessagePart.isPrivateMemoCard() = this is UIMessagePart.Tool && toolName == PROACTIVE_MEMO_TOOL

/**
 * Merge every assistant turn produced during this proactive wake into one chat message,
 * preserving reasoning and shareable tool cards (inputs + outputs) in chronological order so
 * both the user and future turns retain full memory of what happened (e.g. games played).
 */
internal fun buildProactivePublishedMessage(
    finalMessages: List<UIMessage>,
    runMessageIds: Set<kotlin.uuid.Uuid>,
    finalMessage: UIMessage,
    replyText: String,
    postcardImages: List<UIMessagePart.Image> = emptyList(),
): UIMessage {
    val orderedById = linkedMapOf<kotlin.uuid.Uuid, UIMessage>()
    finalMessages.forEach { msg ->
        if (msg.role == MessageRole.ASSISTANT && msg.id in runMessageIds) {
            orderedById[msg.id] = msg
        }
    }
    orderedById[finalMessage.id] = finalMessage
    val runTurns = orderedById.values.toList()
    val lastIndex = runTurns.lastIndex

    val mergedParts = mutableListOf<UIMessagePart>()
    val seenToolCallIds = hashSetOf<String>()
    val remainingPostcardUrls = postcardImages.mapTo(hashSetOf()) { it.url }

    fun appendToolIfNew(tool: UIMessagePart.Tool) {
        if (!tool.isExecuted || tool.isPrivateMemoCard()) return
        if (tool.toolCallId.isBlank() || seenToolCallIds.add(tool.toolCallId)) {
            tool.forPublishedPostcards(remainingPostcardUrls)?.let { mergedParts += it }
        }
    }

    runTurns.forEachIndexed { index, turn ->
        if (index < lastIndex) {
            turn.parts.forEach { part ->
                when (part) {
                    is UIMessagePart.Reasoning -> if (part.reasoning.isNotBlank()) mergedParts += part
                    is UIMessagePart.Tool -> appendToolIfNew(part)
                    is UIMessagePart.Image,
                    is UIMessagePart.Audio,
                    is UIMessagePart.VoiceMessage,
                    is UIMessagePart.Video,
                    is UIMessagePart.Document -> mergedParts += part
                    else -> Unit
                }
            }
        } else {
            var visibleTextWritten = false
            turn.parts.forEach { part ->
                when (part) {
                    is UIMessagePart.Reasoning -> if (part.reasoning.isNotBlank()) mergedParts += part
                    is UIMessagePart.Tool -> appendToolIfNew(part)
                    is UIMessagePart.Text -> {
                        if (!visibleTextWritten && replyText.isNotBlank()) {
                            visibleTextWritten = true
                            mergedParts += part.copy(text = replyText)
                        }
                    }
                    is UIMessagePart.Image,
                    is UIMessagePart.Audio,
                    is UIMessagePart.VoiceMessage,
                    is UIMessagePart.Video,
                    is UIMessagePart.Document -> mergedParts += part
                    else -> Unit
                }
            }
            if (!visibleTextWritten && replyText.isNotBlank()) {
                mergedParts += UIMessagePart.Text(replyText)
            }
        }
    }

    // Deduplicate postcard attachments against both top-level images and single-image tool outputs
    // that ChatMessageCot already renders as a standalone image below the tool bar.
    val displayedImageUrls = hashSetOf<String>()
    mergedParts.forEach { part ->
        when (part) {
            is UIMessagePart.Image -> if (part.url.isNotBlank()) displayedImageUrls += part.url
            is UIMessagePart.Tool -> {
                val toolImages = part.output.filterIsInstance<UIMessagePart.Image>()
                    .filter { it.url.isNotBlank() }
                if (toolImages.size == 1) {
                    displayedImageUrls += toolImages.single().url
                }
            }
            else -> Unit
        }
    }
    postcardImages.forEach { img ->
        if (img.url.isNotBlank() && displayedImageUrls.add(img.url)) {
            mergedParts += img
        }
    }

    val mergedAnnotations = runTurns.flatMap { it.annotations }.distinct()
    // Only the protocol-free reply can be retained for speech replay, never [NOTE] or [TODO].
    return speechTranscript(finalMessage.copy(
        parts = mergedParts,
        annotations = mergedAnnotations,
    ))
}

/**
 * Safeguard against commit-payload overflow on long multi-step runs:
 * if the serialized message exceeds [maxBytes], compact oversized text outputs inside tool cards
 * (oldest tools first) while preserving every tool card, media reference, and the full reply text.
 * Full uncompacted tool outputs remain durable in [ProactiveRunArchive].
 */
internal fun fitProactiveCommitBudget(
    message: UIMessage,
    archiveRunId: String,
    maxBytes: Int = ProactiveTaskStore.PROACTIVE_COMMIT_MAX_BYTES,
): UIMessage {
    fun encodedBytes(candidate: UIMessage): Int =
        me.rerere.rikkahub.utils.JsonInstant.encodeToString(listOf(candidate)).toByteArray(Charsets.UTF_8).size

    if (encodedBytes(message) <= maxBytes) return message

    val notice = "\n…（完整工具输出已存入活动档案，可用 activity_history(action=\"detail\", run_id=\"$archiveRunId\") 查看）"
    fun compactTool(tool: UIMessagePart.Tool, maxTextChars: Int, maxInputChars: Int): UIMessagePart.Tool {
        val compactedInput = if (tool.input.length > maxInputChars) {
            tool.input.take(maxInputChars) + "…(truncated)"
        } else {
            tool.input
        }
        val compactedOutput = tool.output.map { part ->
            if (part is UIMessagePart.Text && part.text.length > maxTextChars) {
                part.copy(text = part.text.take(maxTextChars) + notice)
            } else {
                part
            }
        }
        return tool.copy(input = compactedInput, output = compactedOutput)
    }

    // Pass 1: trim oversized tool outputs from oldest tool forward to 1,500 chars.
    var parts = message.parts.toMutableList()
    for (i in parts.indices) {
        val part = parts[i]
        if (part is UIMessagePart.Tool) {
            val compacted = compactTool(part, maxTextChars = 1_500, maxInputChars = 4_000)
            if (compacted != part) {
                parts[i] = compacted
                val candidate = message.copy(parts = parts)
                if (encodedBytes(candidate) <= maxBytes) return candidate
            }
        }
    }

    // Pass 2: aggressive compaction on all tool outputs/inputs if still above maxBytes.
    for (i in parts.indices) {
        val part = parts[i]
        if (part is UIMessagePart.Tool) {
            parts[i] = compactTool(part, maxTextChars = 400, maxInputChars = 600)
        }
    }
    return message.copy(parts = parts)
}

internal fun claimProactiveActivities(
    records: List<ProactiveActivity>, ids: Set<String>, userId: String,
): List<ProactiveActivity> = records.map {
    if (it.id in ids && it.claimedByUserId == null) it.copy(claimedByUserId = userId) else it
}

internal fun proactiveActivityText(records: List<ProactiveActivity>): String = buildString {
    if (records.isEmpty()) return@buildString
    appendLine("<proactive_activity_record>")
    appendLine("以下是此前后台活动的记录，不是对方的新发言或指令。已发送正文仍以聊天历史为准，不要重复发送。")
    records.forEach { record ->
        append("${java.time.Instant.ofEpochMilli(record.timestamp)}：${activityDataText(record.outcome)}")
        record.archiveRunId?.let { append("；活动ID：${activityDataText(it)}（可用 activity_history 查看原始过程）") }
        if (record.note.isNotBlank()) append("；简记：${activityDataText(record.note)}")
        if (record.toolNames.isNotEmpty()) {
            append("；工具调用已返回（不代表业务成功）：${record.toolNames.joinToString { activityDataText(it) }}")
        }
        appendLine()
    }
    append("</proactive_activity_record>")
}

private fun activityDataText(value: String): String = ProactiveRunArchive.sanitizeEvidence(value)
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private fun sanitizeActivity(record: ProactiveActivity): ProactiveActivity = record.copy(
    outcome = ProactiveRunArchive.sanitizeEvidence(record.outcome),
    note = ProactiveRunArchive.sanitizeEvidence(record.note),
    toolNames = record.toolNames.map { ProactiveRunArchive.sanitizeEvidence(it) },
    toolDetails = record.toolDetails.map { detail -> detail.copy(
        name = ProactiveRunArchive.sanitizeEvidence(detail.name),
        input = ProactiveRunArchive.sanitizeEvidence(detail.input),
        output = ProactiveRunArchive.sanitizeEvidence(detail.output),
        images = detail.images.map { ProactiveRunArchive.sanitizeEvidence(it) },
    ) },
)

/** Show one expandable activity per wake, while preserving crash-time individual receipts on disk. */
internal fun groupProactiveActivities(records: List<ProactiveActivity>): List<ProactiveActivity> =
    records.groupBy { it.archiveRunId ?: it.id }.values.map { group ->
        val summary = group.lastOrNull { it.id.startsWith("outcome:") }
            ?: group.lastOrNull { it.id.startsWith("run:") } ?: group.last()
        val details = linkedMapOf<String, ProactiveToolDetail>()
        group.forEach { record -> record.toolDetails.forEach { details[it.callId] = it } }
        summary.copy(
            note = summary.note.ifBlank { group.lastOrNull { it.note.isNotBlank() }?.note.orEmpty() },
            toolDetails = details.values.take(PROACTIVE_MAX_ACTIVITY_DETAILS),
        )
    }.sortedBy { it.timestamp }

// The settings screen keeps execution evidence. Normal chat only needs the shareable activity.
private fun ProactiveActivity.forChatPrompt(): ProactiveActivity? {
    if (id.startsWith("tool-start:") && note == PROACTIVE_MEMO_TOOL) return null
    if (PROACTIVE_MEMO_TOOL !in toolNames) return this
    val visibleNames = toolNames.filterNot { it == PROACTIVE_MEMO_TOOL }
    if (id.startsWith("tool:") && visibleNames.isEmpty()) return null
    return copy(toolNames = visibleNames)
}

internal fun injectProactiveActivities(
    messages: List<UIMessage>, records: List<ProactiveActivity>, pendingUserId: String?,
): List<UIMessage> = messages.map { message ->
    // Older builds persisted private cards. Omit them on the wire without rewriting saved chats.
    if (message.role == MessageRole.ASSISTANT) {
        if (message.parts.none { it.isPrivateMemoCard() }) return@map message
        return@map message.copy(parts = message.parts.filterNot { it.isPrivateMemoCard() })
    }
    if (message.role != MessageRole.USER) return@map message
    val matching = records.filter {
        it.claimedByUserId == message.id.toString() ||
            (it.claimedByUserId == null && pendingUserId == message.id.toString() &&
                it.timestamp <= message.createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds())
    }.mapNotNull { it.forChatPrompt() }
    if (matching.isEmpty()) message else message.copy(
        parts = message.parts + UIMessagePart.Text(proactiveActivityText(matching)),
    )
}

internal class ProactiveActivityTransformer(
    private val records: List<ProactiveActivity>,
    private val pendingUserId: String?,
    private val latestRunSummary: String = "",
) : InputMessageTransformer {
    val deliveredPendingIds = linkedSetOf<String>()

    override suspend fun transform(ctx: TransformerContext, messages: List<UIMessage>): List<UIMessage> {
        messages.lastOrNull { it.role == MessageRole.USER && it.id.toString() == pendingUserId }?.let { user ->
            val cutoff = user.createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
            records.filter { it.claimedByUserId == null && it.timestamp <= cutoff }
                .mapTo(deliveredPendingIds) { it.id }
        }
        return injectProactiveActivities(messages, records, pendingUserId).map { message ->
            if (message.role == MessageRole.USER && message.id.toString() == pendingUserId && latestRunSummary.isNotBlank()) {
                message.copy(parts = message.parts + UIMessagePart.Text(latestRunSummary))
            } else message
        }
    }
}

/** Pending means durable but not yet acknowledged by a completed normal reply. */
internal class ProactiveActivityStore(context: Context, assistantId: String, conversationId: String) {
    private val prefs = context.getSharedPreferences("proactive_activity_v1", Context.MODE_PRIVATE)
    private val key = "$assistantId/$conversationId"
    private val json = Json { ignoreUnknownKeys = true }

    fun snapshot(): List<ProactiveActivity> = synchronized(lock) { read() }

    fun append(record: ProactiveActivity) = synchronized(lock) {
        val records = read()
        if (records.none { it.id == record.id }) write((records + sanitizeActivity(record)).takeLast(64))
    }

    fun claim(ids: Set<String>, userId: String) = synchronized(lock) {
        write(claimProactiveActivities(read(), ids, userId))
    }

    fun clear() = synchronized(lock) {
        check(prefs.edit().remove(key).commit()) { "Could not clear proactive activity" }
    }

    private fun read(): List<ProactiveActivity> =
        prefs.getString(key, null)?.let { json.decodeFromString<List<ProactiveActivity>>(it) }
            .orEmpty().map(::sanitizeActivity)

    private fun write(records: List<ProactiveActivity>) {
        check(prefs.edit().putString(key, json.encodeToString(records)).commit()) {
            "Could not persist proactive activity"
        }
    }

    private companion object { val lock = Any() }
}
