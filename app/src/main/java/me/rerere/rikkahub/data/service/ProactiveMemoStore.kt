/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.service

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
internal data class ProactiveMemo(
    val id: String,
    val title: String,
    val context: String = "",
    val sharePlan: String = "",
    val status: String = STATUS_OPEN,
    val createdAt: Long,
    val updatedAt: Long,
    val expiresAt: Long? = null,
) {
    fun isExpired(now: Long): Boolean = expiresAt != null && expiresAt <= now

    companion object {
        const val STATUS_OPEN = "open"
        const val STATUS_DONE = "done"
        const val STATUS_DROPPED = "dropped"
    }
}

/**
 * Private wake-to-wake unfinished items scoped to one assistant and one conversation.
 * Neither injected into the user's visible chat nor promoted to permanent assistant memory.
 */
internal class ProactiveMemoStore(
    context: Context,
    assistantId: String,
    conversationId: String,
) {
    private val prefs = context.getSharedPreferences("proactive_memo_v1", Context.MODE_PRIVATE)
    private val key = "$assistantId/$conversationId"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun snapshot(now: Long = System.currentTimeMillis()): List<ProactiveMemo> = synchronized(lock) {
        pruneExpired(read(), now)
    }

    fun openMemos(now: Long = System.currentTimeMillis()): List<ProactiveMemo> =
        snapshot(now).filter { it.status == ProactiveMemo.STATUS_OPEN }

    fun add(
        title: String,
        context: String = "",
        sharePlan: String = "",
        expireDays: Int = DEFAULT_EXPIRE_DAYS,
        now: Long = System.currentTimeMillis(),
    ): ProactiveMemo = synchronized(lock) {
        val cleanTitle = sanitize(title, MAX_TITLE_CHARS)
        require(cleanTitle.isNotBlank()) { "title must not be blank" }
        val cleanContext = sanitize(context, MAX_CONTEXT_CHARS)
        val cleanSharePlan = sanitize(sharePlan, MAX_SHARE_PLAN_CHARS)
        val boundedDays = expireDays.coerceIn(1, MAX_EXPIRE_DAYS)
        val expiresAt = now + TimeUnit.DAYS.toMillis(boundedDays.toLong())
        val existing = pruneExpired(read(), now)
        // Deduplicate an identical still-open memo title by refreshing it instead of stacking duplicates.
        val duplicate = existing.firstOrNull {
            it.status == ProactiveMemo.STATUS_OPEN && it.title == cleanTitle
        }
        if (duplicate != null) {
            val refreshed = duplicate.copy(
                context = cleanContext.ifBlank { duplicate.context },
                sharePlan = cleanSharePlan.ifBlank { duplicate.sharePlan },
                updatedAt = now,
                expiresAt = expiresAt,
            )
            save(existing.map { if (it.id == duplicate.id) refreshed else it })
            return@synchronized refreshed
        }
        val created = ProactiveMemo(
            id = UUID.randomUUID().toString().take(8),
            title = cleanTitle,
            context = cleanContext,
            sharePlan = cleanSharePlan,
            status = ProactiveMemo.STATUS_OPEN,
            createdAt = now,
            updatedAt = now,
            expiresAt = expiresAt,
        )
        save(trimCapacity(existing + created))
        created
    }

    fun update(
        id: String,
        title: String? = null,
        context: String? = null,
        sharePlan: String? = null,
        expireDays: Int? = null,
        now: Long = System.currentTimeMillis(),
    ): ProactiveMemo? = synchronized(lock) {
        val items = pruneExpired(read(), now)
        val target = items.firstOrNull { it.id == id } ?: return@synchronized null
        val updated = target.copy(
            title = title?.let { sanitize(it, MAX_TITLE_CHARS) }?.takeIf { it.isNotBlank() } ?: target.title,
            context = context?.let { sanitize(it, MAX_CONTEXT_CHARS) } ?: target.context,
            sharePlan = sharePlan?.let { sanitize(it, MAX_SHARE_PLAN_CHARS) } ?: target.sharePlan,
            updatedAt = now,
            expiresAt = expireDays?.let { now + TimeUnit.DAYS.toMillis(it.coerceIn(1, MAX_EXPIRE_DAYS).toLong()) }
                ?: target.expiresAt,
        )
        save(items.map { if (it.id == id) updated else it })
        updated
    }

    fun markStatus(
        id: String,
        status: String,
        note: String? = null,
        now: Long = System.currentTimeMillis(),
    ): ProactiveMemo? = synchronized(lock) {
        require(status in setOf(ProactiveMemo.STATUS_OPEN, ProactiveMemo.STATUS_DONE, ProactiveMemo.STATUS_DROPPED))
        val items = pruneExpired(read(), now)
        val target = items.firstOrNull { it.id == id } ?: return@synchronized null
        val mergedContext = if (!note.isNullOrBlank()) {
            val cleanNote = sanitize(note, MAX_CONTEXT_CHARS)
            if (target.context.isBlank()) cleanNote else "${target.context}\n$cleanNote".take(MAX_CONTEXT_CHARS)
        } else {
            target.context
        }
        val updated = target.copy(
            status = status,
            context = mergedContext,
            updatedAt = now,
        )
        save(trimCapacity(items.map { if (it.id == id) updated else it }))
        updated
    }

    fun clear() = synchronized(lock) {
        check(prefs.edit().remove(key).commit()) { "Could not clear proactive memos" }
    }

    fun formatForProactivePrompt(now: Long = System.currentTimeMillis()): String {
        val open = openMemos(now).takeLast(MAX_PROMPT_MEMOS)
        if (open.isEmpty()) return ""
        return buildString {
            appendLine("<proactive_unfinished_memos>")
            appendLine("以下是你此前留给下一次醒来的自己的未完事项小纸条（仅在主动唤醒时可见，不是对方的新发言，也不必每次都必须做完或告诉对方）。你可以决定继续、更新、完成或放弃：")
            open.forEach { memo ->
                append("- [id:${escapeXml(memo.id)}] ${escapeXml(memo.title)}")
                if (memo.context.isNotBlank()) append("｜补充：${escapeXml(memo.context)}")
                if (memo.sharePlan.isNotBlank()) append("｜分享打算：${escapeXml(memo.sharePlan)}")
                memo.expiresAt?.let { exp ->
                    val remainHours = ((exp - now).coerceAtLeast(0L) / 3_600_000L)
                    val remainLabel = if (remainHours >= 24) "约${remainHours / 24}天内有效" else "约${remainHours.coerceAtLeast(1)}小时内有效"
                    append("（$remainLabel）")
                }
                appendLine()
            }
            append("</proactive_unfinished_memos>")
        }
    }

    private fun pruneExpired(items: List<ProactiveMemo>, now: Long): List<ProactiveMemo> {
        val filtered = items.filterNot { it.status == ProactiveMemo.STATUS_OPEN && it.isExpired(now) }
        if (filtered.size != items.size) save(filtered)
        return filtered
    }

    private fun trimCapacity(items: List<ProactiveMemo>): List<ProactiveMemo> {
        val open = items.filter { it.status == ProactiveMemo.STATUS_OPEN }.takeLast(MAX_OPEN_MEMOS)
        val closed = items.filter { it.status != ProactiveMemo.STATUS_OPEN }.takeLast(MAX_CLOSED_MEMOS)
        return (open + closed).sortedBy { it.updatedAt }
    }

    private fun sanitize(raw: String, maxChars: Int): String =
        ProactiveRunArchive.sanitizeEvidence(raw).trim().take(maxChars)

    private fun escapeXml(value: String): String =
        ProactiveRunArchive.sanitizeEvidence(value)
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun read(): List<ProactiveMemo> =
        prefs.getString(key, null)?.let { raw ->
            runCatching { json.decodeFromString<List<ProactiveMemo>>(raw) }.getOrNull()
        }.orEmpty()

    private fun save(items: List<ProactiveMemo>) {
        check(prefs.edit().putString(key, json.encodeToString(items)).commit()) {
            "Could not persist proactive memos"
        }
    }

    private companion object {
        val lock = Any()
        const val DEFAULT_EXPIRE_DAYS = 7
        const val MAX_EXPIRE_DAYS = 30
        const val MAX_OPEN_MEMOS = 20
        const val MAX_CLOSED_MEMOS = 10
        const val MAX_PROMPT_MEMOS = 10
        const val MAX_TITLE_CHARS = 240
        const val MAX_CONTEXT_CHARS = 600
        const val MAX_SHARE_PLAN_CHARS = 160
    }
}
