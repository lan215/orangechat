/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

internal const val TOOL_NAME_SEARCH_TOOLS = "search_tools"
internal const val TOOL_NAME_LOAD_TOOLS = "load_tools"
internal val TOOL_LOADING_META_NAMES: Set<String> = setOf(TOOL_NAME_SEARCH_TOOLS, TOOL_NAME_LOAD_TOOLS)

internal const val MAX_CATALOG_DIRECTORY_UTF8_BYTES = 2048
private const val SEARCH_PAGE_SIZE = 12
private const val MAX_SEARCH_QUERY_CHARS = 120

/**
 * Render the compact first-screen tool directory strictly within [maxDirectoryUtf8Bytes] UTF-8 bytes
 * without ever splitting a character or surrogate pair.
 *
 * Only non-empty authorized groups that still have at least one unmounted (loadable) tool are listed;
 * groups whose tools are all already resident/loaded do not waste directory bytes.
 */
internal fun renderToolCatalogPrompt(
    catalog: ToolCatalog,
    mountedToolKeys: Set<String>,
    maxDirectoryUtf8Bytes: Int = MAX_CATALOG_DIRECTORY_UTF8_BYTES,
    newGroupsNotice: String = "",
): String {
    val loadableGroups = catalog.groups.mapNotNull { group ->
        val loadableCount = group.toolKeys.count { it !in mountedToolKeys }
        if (loadableCount > 0) group to loadableCount else null
    }
    if (loadableGroups.isEmpty()) return ""

    val header = "<tool_catalog>\n" +
        "以下为本轮可按需加载的工具组目录（短引用｜名称｜一句话能力｜可加载数）；目录不是本步已挂载工具。\n" +
        "已知组名可直接调用 load_tools(groups=[\"短引用\"])；不确定时先调用 search_tools 查找。\n" +
        "加载后下一轮才会获得真实工具定义；请勿在同一回复中同时调用 load_tools 与尚未挂载的业务工具，也勿把加载成功当作任务完成。无需要时直接自然聊天即可。\n"
    val footerReserved = "\n…还有 999 个工具组未展开，可调用 search_tools(query=\"\") 分页查看全部。\n</tool_catalog>"
    val headerBytes = header.toByteArray(Charsets.UTF_8).size
    val footerReserveBytes = footerReserved.toByteArray(Charsets.UTF_8).size
    val bodyBudget = (maxDirectoryUtf8Bytes - headerBytes - footerReserveBytes).coerceAtLeast(160)

    val lines = mutableListOf<String>()
    var usedBodyBytes = 0
    var omittedCount = 0

    for ((index, pair) in loadableGroups.withIndex()) {
        val (group, loadableCount) = pair
        val line = "${group.shortRef}｜${group.displayName}｜${group.oneLineSummary}｜$loadableCount"
        val lineBytes = line.toByteArray(Charsets.UTF_8).size + 1
        if (usedBodyBytes + lineBytes <= bodyBudget) {
            lines += line
            usedBodyBytes += lineBytes
        } else {
            omittedCount = loadableGroups.size - index
            break
        }
    }

    return buildString {
        append(header)
        lines.forEach { appendLine(it) }
        if (omittedCount > 0) {
            appendLine("…还有 $omittedCount 个工具组未展开，可调用 search_tools(query=\"\") 分页查看全部。")
        }
        append("</tool_catalog>")
        if (newGroupsNotice.isNotBlank()) {
            appendLine()
            append(newGroupsNotice)
        }
    }
}

internal fun buildSearchToolsMetaTool(
    catalogProvider: () -> ToolCatalog,
    mountedToolKeysProvider: () -> Set<String>,
    onEmptyOrRepeatCheck: (query: String, group: String?, cursor: String?, matchCount: Int) -> String?,
): Tool = Tool(
    name = TOOL_NAME_SEARCH_TOOLS,
    description = "在当前本轮已授权的本地工具目录中搜索可按需加载的工具，不执行任何业务工具，也不返回完整参数 schema。" +
        "支持中文、英文、工具名、关键词、按组浏览（传 group 短引用或名称）及空查询分页（传 cursor）。",
    needsApproval = false,
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", "可选，搜索关键词；留空则按稳定顺序分页浏览所有可见工具")
                })
                put("group", buildJsonObject {
                    put("type", "string")
                    put("description", "可选，限定在某个工具组内浏览（支持目录中的短引用或组名）")
                })
                put("cursor", buildJsonObject {
                    put("type", "string")
                    put("description", "可选，上一页返回的 next_cursor，用于翻页")
                })
            },
            required = emptyList(),
        )
    },
    execute = { args ->
        val input = args as? JsonObject ?: error("Expected a JSON object")
        val query = (input["query"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.trim()?.take(MAX_SEARCH_QUERY_CHARS).orEmpty()
        val groupFilter = (input["group"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.trim()?.take(MAX_SEARCH_QUERY_CHARS)?.takeIf { it.isNotBlank() }
        val cursorStr = (input["cursor"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?.trim()?.takeIf { it.isNotBlank() }
        val offset = cursorStr?.toIntOrNull()?.coerceAtLeast(0) ?: 0

        val catalog = catalogProvider()
        val mounted = mountedToolKeysProvider()

        val matchedCandidates: List<ToolCandidate> = if (groupFilter != null) {
            val targetGroup = catalog.groupByRef(groupFilter)
                ?: catalog.groups.firstOrNull { it.displayName.contains(groupFilter, ignoreCase = true) }
            if (targetGroup == null) {
                emptyList()
            } else {
                catalog.candidatesInGroup(targetGroup.groupKey)
            }
        } else {
            catalog.groups.flatMap { catalog.candidatesInGroup(it.groupKey) }
        }.let { pool ->
            if (query.isBlank()) {
                pool
            } else {
                val tokens = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
                pool.mapNotNull { candidate ->
                    val score = scoreCandidateMatch(candidate, catalog, query.lowercase(), tokens)
                    if (score > 0) score to candidate else null
                }.sortedWith(
                    compareByDescending<Pair<Int, ToolCandidate>> { it.first }
                        .thenBy { it.second.descriptor.sourceKind.sortOrder }
                        .thenBy { it.second.descriptor.groupKey }
                        .thenBy { it.second.descriptor.rawName },
                ).map { it.second }
            }
        }

        val page = matchedCandidates.drop(offset).take(SEARCH_PAGE_SIZE)
        val hasMore = offset + page.size < matchedCandidates.size
        val nextCursor = if (hasMore) (offset + page.size).toString() else null
        val guardHint = onEmptyOrRepeatCheck(query, groupFilter, cursorStr, matchedCandidates.size)

        val response = buildJsonObject {
            put("total_matches", matchedCandidates.size)
            put("items", buildJsonArray {
                page.forEach { candidate ->
                    val d = candidate.descriptor
                    val group = catalog.groupByKey(d.groupKey)
                    add(buildJsonObject {
                        put("tool_ref", catalog.shortRefOfTool(d.toolKey))
                        put("name", d.displayName)
                        put("group_ref", group?.shortRef.orEmpty())
                        put("group_name", d.groupDisplayName)
                        put("summary", d.summary)
                        put("loaded", d.toolKey in mounted)
                    })
                }
            })
            if (query.isBlank() && groupFilter == null && offset == 0) {
                put("groups", buildJsonArray {
                    catalog.groups.forEach { g ->
                        add(buildJsonObject {
                            put("group_ref", g.shortRef)
                            put("name", g.displayName)
                            put("summary", g.oneLineSummary)
                            put("loadable_count", g.toolKeys.count { it !in mounted })
                        })
                    }
                })
            }
            put("has_more", hasMore)
            if (nextCursor != null) put("next_cursor", nextCursor)
            if (guardHint != null) put("hint", guardHint)
        }
        listOf(UIMessagePart.Text(response.toString()))
    },
)

internal fun buildLoadToolsMetaTool(
    onLoadRequest: (groups: List<String>, tools: List<String>) -> JsonObject,
): Tool = Tool(
    name = TOOL_NAME_LOAD_TOOLS,
    description = "按组或按单个工具引用加载本轮已授权的工具定义，供下一步真实调用；不执行任何业务工具。" +
        "支持一次跨组加载多个组和指定单个工具，至少提供 groups 或 tools 中的一项。",
    needsApproval = false,
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("groups", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "可选，要加载的工具组短引用数组（来自目录或 search_tools）")
                })
                put("tools", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "可选，要精确加载的单个工具引用数组（来自 search_tools 的 tool_ref）")
                })
            },
            required = emptyList(),
        )
    },
    execute = { args ->
        val input = args as? JsonObject ?: error("Expected a JSON object")
        fun stringList(key: String): List<String> {
            val arr = input[key] as? JsonArray ?: return emptyList()
            return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(32)
        }
        val groups = stringList("groups")
        val tools = stringList("tools")
        require(groups.isNotEmpty() || tools.isNotEmpty()) {
            "At least one item in groups or tools is required"
        }
        val result = onLoadRequest(groups, tools)
        listOf(UIMessagePart.Text(result.toString()))
    },
)

private fun scoreCandidateMatch(
    candidate: ToolCandidate,
    catalog: ToolCatalog,
    queryLower: String,
    tokens: List<String>,
): Int {
    val d = candidate.descriptor
    val group = catalog.groupByKey(d.groupKey)
    val rawLower = d.rawName.lowercase()
    val displayLower = d.displayName.lowercase()
    val groupNameLower = d.groupDisplayName.lowercase()
    val groupSummaryLower = group?.oneLineSummary?.lowercase().orEmpty()
    val summaryLower = d.summary.lowercase()
    val shortRefLower = catalog.shortRefOfTool(d.toolKey).lowercase()

    var score = 0
    if (rawLower == queryLower || displayLower == queryLower || shortRefLower == queryLower) score += 100
    if (group?.shortRef?.lowercase() == queryLower || groupNameLower == queryLower) score += 80
    if (rawLower.contains(queryLower) || displayLower.contains(queryLower)) score += 45
    if (groupNameLower.contains(queryLower)) score += 35
    if (summaryLower.contains(queryLower) || groupSummaryLower.contains(queryLower)) score += 25

    if (score == 0 && tokens.size > 1) {
        val haystack = "$rawLower $displayLower $groupNameLower $groupSummaryLower $summaryLower ${d.keywords.joinToString(" ")}"
        val hitCount = tokens.count { it in haystack }
        if (hitCount == tokens.size) score += 20
        else if (hitCount > 0) score += hitCount * 5
    } else if (score == 0) {
        if (d.keywords.any { it.contains(queryLower) || queryLower.contains(it) }) score += 15
    }
    return score
}
