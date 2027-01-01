/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.service.ProactiveMemo
import me.rerere.rikkahub.data.service.ProactiveMemoStore

internal const val PROACTIVE_MEMO_TOOL = "proactive_memo"

/**
 * Private sticky-note tool for proactive wakeups so the assistant can keep track of
 * unfinished personal errands (e.g. game progress, someone met while exploring, a planned surprise)
 * across wakes without cluttering visible chat or permanent memories.
 */
internal fun buildProactiveMemoTools(
    context: Context,
    assistantId: String,
    conversationId: String,
    now: () -> Long = System::currentTimeMillis,
): List<Tool> {
    val store = ProactiveMemoStore(context, assistantId, conversationId)
    return listOf(
        Tool(
            name = PROACTIVE_MEMO_TOOL,
            description = "管理你留给下一次主动醒来的自己的私人未完事项小纸条（仅主动唤醒可见，不会发进聊天，也不占用永久记忆）。" +
                "适合记下还没做完的小事、半路没聊完的探索、想改天再回去看的地点或打算之后再给的惊喜。" +
                "支持 list（查看）、add（新增，默认7天有效，可设 expire_days 1..30）、update（更新进度）、complete（标记完成）、drop（放弃）。",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put(
                                "enum",
                                JsonArray(
                                    listOf("list", "add", "update", "complete", "drop").map(::JsonPrimitive),
                                ),
                            )
                        })
                        put("id", buildJsonObject {
                            put("type", "string")
                            put("description", "update / complete / drop 必填，来自未完事项列表的 id")
                        })
                        put("title", buildJsonObject {
                            put("type", "string")
                            put("description", "add 必填（update 可选），简短未完事项内容，最多240字")
                        })
                        put("context", buildJsonObject {
                            put("type", "string")
                            put("description", "可选，补充经过、线索或当前进度，最多600字")
                        })
                        put("share_plan", buildJsonObject {
                            put("type", "string")
                            put("description", "可选，是否打算告诉对方（例如“先保密等惊喜”或“下次顺便聊起”），最多160字")
                        })
                        put("expire_days", buildJsonObject {
                            put("type", "integer")
                            put("minimum", 1)
                            put("maximum", 30)
                            put("description", "可选，保留天数 1..30，默认 7 天")
                        })
                        put("note", buildJsonObject {
                            put("type", "string")
                            put("description", "complete / drop 时可选的收尾说明")
                        })
                    },
                    required = listOf("action"),
                )
            },
            execute = { args ->
                val input = args as? JsonObject ?: error("Expected a JSON object")
                fun str(key: String): String? =
                    (input[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                fun intVal(key: String): Int? =
                    (input[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

                fun memoJson(memo: ProactiveMemo) = buildJsonObject {
                    put("id", memo.id)
                    put("title", memo.title)
                    if (memo.context.isNotBlank()) put("context", memo.context)
                    if (memo.sharePlan.isNotBlank()) put("share_plan", memo.sharePlan)
                    put("status", memo.status)
                    memo.expiresAt?.let { put("expires_at", java.time.Instant.ofEpochMilli(it).toString()) }
                }

                val currentNow = now()
                val result = when (str("action")) {
                    "list" -> {
                        val all = store.snapshot(currentNow)
                        buildJsonObject {
                            put("open", buildJsonArray {
                                all.filter { it.status == ProactiveMemo.STATUS_OPEN }.forEach { add(memoJson(it)) }
                            })
                            put("recent_closed", buildJsonArray {
                                all.filter { it.status != ProactiveMemo.STATUS_OPEN }.takeLast(5).forEach { add(memoJson(it)) }
                            })
                        }
                    }
                    "add" -> {
                        val title = requireNotNull(str("title")?.takeIf { it.isNotBlank() }) { "title is required" }
                        val saved = store.add(
                            title = title,
                            context = str("context").orEmpty(),
                            sharePlan = str("share_plan").orEmpty(),
                            expireDays = intVal("expire_days") ?: 7,
                            now = currentNow,
                        )
                        buildJsonObject { put("ok", true); put("memo", memoJson(saved)) }
                    }
                    "update" -> {
                        val id = requireNotNull(str("id")?.takeIf { it.isNotBlank() }) { "id is required" }
                        val updated = store.update(
                            id = id,
                            title = str("title"),
                            context = str("context"),
                            sharePlan = str("share_plan"),
                            expireDays = intVal("expire_days"),
                            now = currentNow,
                        )
                        if (updated == null) buildJsonObject { put("ok", false); put("error", "memo_not_found") }
                        else buildJsonObject { put("ok", true); put("memo", memoJson(updated)) }
                    }
                    "complete" -> {
                        val id = requireNotNull(str("id")?.takeIf { it.isNotBlank() }) { "id is required" }
                        val done = store.markStatus(id, ProactiveMemo.STATUS_DONE, str("note"), currentNow)
                        if (done == null) buildJsonObject { put("ok", false); put("error", "memo_not_found") }
                        else buildJsonObject { put("ok", true); put("memo", memoJson(done)) }
                    }
                    "drop" -> {
                        val id = requireNotNull(str("id")?.takeIf { it.isNotBlank() }) { "id is required" }
                        val dropped = store.markStatus(id, ProactiveMemo.STATUS_DROPPED, str("note"), currentNow)
                        if (dropped == null) buildJsonObject { put("ok", false); put("error", "memo_not_found") }
                        else buildJsonObject { put("ok", true); put("memo", memoJson(dropped)) }
                    }
                    else -> error("action must be list, add, update, complete, or drop")
                }
                listOf(UIMessagePart.Text(result.toString()))
            },
        ),
    )
}
