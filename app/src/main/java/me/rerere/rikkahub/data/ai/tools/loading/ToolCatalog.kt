/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.ai.tools.LocalMomentsContract
import java.security.MessageDigest
import kotlin.uuid.Uuid

enum class ToolSourceKind(val sortOrder: Int, val prefix: String) {
    BUILTIN(0, "builtin"),
    MCP(1, "mcp"),
    PLUGIN(2, "plugin"),
}

/**
 * Lightweight, immutable metadata describing one authorized candidate tool in the current run.
 * Built where original source identity is still known — never reverse-engineered from hashes or display names.
 */
data class ToolDescriptor(
    val toolKey: String,
    val groupKey: String,
    val sourceKind: ToolSourceKind,
    val sourceId: String,
    val rawName: String,
    val providerName: String,
    val legacyNames: Set<String> = emptySet(),
    val displayName: String,
    val groupDisplayName: String,
    val summary: String,
    val keywords: Set<String>,
    val definitionVersion: String,
    val dependencyToolKeys: Set<String> = emptySet(),
    val alwaysResident: Boolean = false,
    val recommendedPinned: Boolean = false,
    val pluginIdForPrompt: String? = null,
    val groupDescription: String? = null,
)

/**
 * Pairs lightweight [descriptor] with the runtime executable [tool] bound strictly to the current run scope.
 */
data class ToolCandidate(
    val descriptor: ToolDescriptor,
    val tool: Tool,
)

/**
 * One non-empty, authorized group exposed in the compact tool catalog.
 */
data class ToolGroupDescriptor(
    val groupKey: String,
    val shortRef: String,
    val sourceKind: ToolSourceKind,
    val displayName: String,
    val oneLineSummary: String,
    val toolKeys: List<String>,
) {
    val totalCount: Int get() = toolKeys.size
}

/**
 * Immutable catalog constructed exclusively from already-authorized [ToolCandidate]s for one step/scope.
 */
class ToolCatalog internal constructor(
    val candidates: List<ToolCandidate>,
    val groups: List<ToolGroupDescriptor>,
    private val byToolKey: Map<String, ToolCandidate>,
    private val byProviderName: Map<String, ToolCandidate>,
    private val byGroupKey: Map<String, ToolGroupDescriptor>,
    private val byGroupShortRef: Map<String, ToolGroupDescriptor>,
    val toolShortRefs: Map<String, String>,
    private val byToolShortRef: Map<String, ToolCandidate>,
) {
    fun candidateByKey(toolKey: String): ToolCandidate? = byToolKey[toolKey]

    fun candidateByProviderName(providerName: String): ToolCandidate? = byProviderName[providerName]

    fun groupByKey(groupKey: String): ToolGroupDescriptor? = byGroupKey[groupKey]

    fun groupByRef(ref: String): ToolGroupDescriptor? {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return null
        return byGroupShortRef[trimmed]
            ?: byGroupKey[trimmed]
            ?: groups.singleOrNull { it.displayName.equals(trimmed, ignoreCase = true) }
    }

    fun candidateByRef(ref: String): ToolCandidate? {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return null
        return byToolShortRef[trimmed]
            ?: byToolKey[trimmed]
            ?: byProviderName[trimmed]
            ?: candidates.singleOrNull { it.descriptor.rawName.equals(trimmed, ignoreCase = true) }
    }

    fun shortRefOfTool(toolKey: String): String = toolShortRefs[toolKey] ?: toolKey

    fun candidatesInGroup(groupKey: String): List<ToolCandidate> =
        byGroupKey[groupKey]?.toolKeys?.mapNotNull { byToolKey[it] }.orEmpty()

    companion object {
        val EMPTY = ToolCatalog(
            candidates = emptyList(),
            groups = emptyList(),
            byToolKey = emptyMap(),
            byProviderName = emptyMap(),
            byGroupKey = emptyMap(),
            byGroupShortRef = emptyMap(),
            toolShortRefs = emptyMap(),
            byToolShortRef = emptyMap(),
        )
    }
}

object ToolCatalogBuilder {
    private val schemaJson = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    private val CONTROL_AND_BIDI_REGEX = Regex("[\\p{Cc}\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val TOKEN_SPLIT_REGEX = Regex("[^\\p{L}\\p{N}]+")
    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "that", "this", "into", "your", "when", "only",
        "use", "used", "using", "tool", "tools", "call", "action", "actions", "get", "set",
        "returns", "return", "current", "data", "info", "list", "read", "write", "run",
        "一个", "当前", "用于", "支持", "可以", "获取", "返回", "工具", "操作", "参数",
    )

    private data class BuiltinModuleMeta(
        val moduleId: String,
        val displayName: String,
        val description: String,
    )

    private val BUILTIN_MODULES = mapOf(
        "memory" to BuiltinModuleMeta("memory", "记忆与场景", "读写助手记忆、检索本地记忆与场景记录"),
        "proactive" to BuiltinModuleMeta("proactive", "主动与后台记录", "约定下次唤醒、查阅后台活动历史与未完事项小纸条"),
        "interaction" to BuiltinModuleMeta("interaction", "聊天互动", "回应表情、拍一拍互动、形象自定与红包转账卡片"),
        "search" to BuiltinModuleMeta("search", "联网搜索", "网页搜索、抓取页面与读取链接"),
        "media" to BuiltinModuleMeta("media", "图片与语音", "生图、图库浏览、聊天图片查看与语音消息合成"),
        "gongdu" to BuiltinModuleMeta("gongdu", "共度空间", "小红书共逛、一起读共读书房与一起听点歌"),
        "moments" to BuiltinModuleMeta("moments", "本机朋友圈", "浏览、评论、搜索与发布本机朋友圈动态"),
        "workspace" to BuiltinModuleMeta("workspace", "工作区与技能", "工作区文件读写编辑、命令执行、文件打包与技能调用"),
        "local" to BuiltinModuleMeta("local", "本地实用工具", "时间日历、纪念日、图表、脚本计算、剪贴板与工作流"),
        "device" to BuiltinModuleMeta("device", "设备与系统工具", "应用使用情况、位置、通知、电量与系统硬件控制"),
        "other" to BuiltinModuleMeta("other", "其他内置工具", "其他已启用的内置辅助工具"),
    )

    private val ALWAYS_RESIDENT_BUILTINS = setOf(
        "memory_tool",
        "search_local_memory",
        "local_scene_search",
        "local_scene_read",
        "get_time_info",
        "schedule_proactive_wakeup",
        "activity_history",
        "proactive_memo",
        "message_reaction",
        "avatar_interaction",
        "ask_user",
    )

    private val RECOMMENDED_PINNED_BUILTINS = ALWAYS_RESIDENT_BUILTINS + setOf(
        "search_web",
        "text_to_speech",
    )

    fun mcpGroupKey(serverId: Uuid): String = "mcp:$serverId"
    fun mcpToolKey(serverId: Uuid, rawName: String): String = "mcp:$serverId:$rawName"
    fun pluginGroupKey(pluginId: String): String = "plugin:$pluginId"
    fun pluginToolKey(pluginId: String, rawName: String): String = "plugin:$pluginId:$rawName"
    fun builtinGroupKey(moduleId: String): String = "builtin:$moduleId"
    fun builtinToolKey(moduleId: String, rawName: String): String = "builtin:$moduleId:$rawName"

    fun stableGroupShortRef(sourceKind: ToolSourceKind, sourceId: String): String = when (sourceKind) {
        ToolSourceKind.BUILTIN -> "b_$sourceId"
        ToolSourceKind.MCP -> "m_${sha256Hex(sourceId).take(6)}"
        ToolSourceKind.PLUGIN -> "p_${sha256Hex(sourceId).take(6)}"
    }

    fun classifyBuiltinModule(rawName: String): String = when {
        rawName in setOf("memory_tool", "search_local_memory", "local_scene_search", "local_scene_read") -> "memory"
        rawName in setOf("schedule_proactive_wakeup", "activity_history", "proactive_memo") -> "proactive"
        rawName in setOf(
            "message_reaction", "avatar_interaction", "reaction_preset",
            "respond_to_payment", "request_voice_call",
        ) || rawName.startsWith("customize_") ||
            rawName.startsWith("send_wallet_") ||
            rawName.startsWith("send_virtual_") -> "interaction"
        rawName in setOf("search_web", "scrape_web", "web_fetch") -> "search"
        rawName in setOf("generate_image", "image_hub", "chat_images", "text_to_speech") -> "media"
        rawName.startsWith("gongdu_") || rawName in setOf("reading_tool", "music_tool") -> "gongdu"
        rawName in LocalMomentsContract.toolNames || rawName.startsWith("local_moments_") -> "moments"
        rawName.startsWith("workspace_") || rawName in setOf("write_files", "list_zip_contents", "use_skill") -> "workspace"
        rawName in setOf(
            "get_time_info", "eval_javascript", "chart_display", "clipboard_tool",
            "calendar_tool", "anniversary_manage", "ask_user",
        ) || rawName.startsWith("workflow_") -> "local"
        rawName in setOf(
            "get_app_usage", "get_location", "get_notifications", "explore_nearby",
            "camera_capture", "get_gadgetbridge_data", "set_alarm", "set_timer",
            "get_battery_info", "control_music", "read_sms", "set_torch", "show_toast",
            "vibrate", "get_brightness", "set_brightness", "get_volume", "set_volume",
            "get_wifi_info", "get_telephony_info", "share", "set_wallpaper", "wake_screen",
            "scan_media", "post_notification", "get_storage_info", "app_switch", "app_lock",
            "verify_fingerprint",
            "tap", "long_press", "swipe", "read_window_tree", "find_node", "click_node",
            "set_text", "scroll", "global_action", "take_screenshot",
            "ssh_exec", "save_ssh_host", "list_ssh_hosts", "delete_ssh_host",
            "ssh_forget_host_key", "ssh_exec_saved", "ssh_upload", "ssh_download",
        ) -> "device"
        else -> "other"
    }

    fun mcpCandidate(
        serverId: Uuid,
        serverName: String,
        rawName: String,
        tool: Tool,
        customGroupLabel: String? = null,
    ): ToolCandidate {
        val cleanGroup = sanitizeCatalogText(serverName, 48).ifBlank { "未命名 MCP 服务" }
        val cleanSummary = sanitizeCatalogText(tool.description, 140)
        return ToolCandidate(
            descriptor = ToolDescriptor(
                toolKey = mcpToolKey(serverId, rawName),
                groupKey = mcpGroupKey(serverId),
                sourceKind = ToolSourceKind.MCP,
                sourceId = serverId.toString(),
                rawName = rawName,
                providerName = tool.name,
                legacyNames = tool.legacyNames,
                displayName = sanitizeCatalogText(rawName, 64),
                groupDisplayName = cleanGroup,
                summary = cleanSummary,
                keywords = extractKeywords(rawName, cleanGroup, cleanSummary, customGroupLabel.orEmpty()),
                definitionVersion = computeDefinitionVersion(tool),
                groupDescription = customGroupLabel?.let { sanitizeCatalogText(it, 90) }?.takeIf { it.isNotBlank() },
            ),
            tool = tool,
        )
    }

    fun pluginCandidate(
        pluginId: String,
        pluginName: String,
        pluginDescription: String?,
        rawName: String,
        tool: Tool,
        dependencyToolKeys: Set<String> = emptySet(),
    ): ToolCandidate {
        val cleanGroup = sanitizeCatalogText(pluginName, 48).ifBlank { sanitizeCatalogText(pluginId, 48) }
        val cleanSummary = sanitizeCatalogText(tool.description, 140)
        return ToolCandidate(
            descriptor = ToolDescriptor(
                toolKey = pluginToolKey(pluginId, rawName),
                groupKey = pluginGroupKey(pluginId),
                sourceKind = ToolSourceKind.PLUGIN,
                sourceId = pluginId,
                rawName = rawName,
                providerName = tool.name,
                legacyNames = tool.legacyNames,
                displayName = sanitizeCatalogText(rawName, 64),
                groupDisplayName = cleanGroup,
                summary = cleanSummary,
                keywords = extractKeywords(rawName, cleanGroup, cleanSummary, pluginDescription.orEmpty()),
                definitionVersion = computeDefinitionVersion(tool),
                dependencyToolKeys = dependencyToolKeys,
                pluginIdForPrompt = pluginId,
                groupDescription = pluginDescription?.let { sanitizeCatalogText(it, 90) }?.takeIf { it.isNotBlank() },
            ),
            tool = tool,
        )
    }

    fun builtinCandidate(
        tool: Tool,
        moduleOverride: String? = null,
        dependencyToolKeys: Set<String> = emptySet(),
        alwaysResidentOverride: Boolean? = null,
    ): ToolCandidate {
        val moduleId = moduleOverride ?: classifyBuiltinModule(tool.name)
        val meta = BUILTIN_MODULES[moduleId] ?: BUILTIN_MODULES.getValue("other")
        val cleanSummary = sanitizeCatalogText(tool.description, 140)
        val alwaysResident = alwaysResidentOverride ?: (tool.name in ALWAYS_RESIDENT_BUILTINS)
        val recommendedPinned = alwaysResident || (tool.name in RECOMMENDED_PINNED_BUILTINS)
        return ToolCandidate(
            descriptor = ToolDescriptor(
                toolKey = builtinToolKey(meta.moduleId, tool.name),
                groupKey = builtinGroupKey(meta.moduleId),
                sourceKind = ToolSourceKind.BUILTIN,
                sourceId = meta.moduleId,
                rawName = tool.name,
                providerName = tool.name,
                legacyNames = tool.legacyNames,
                displayName = sanitizeCatalogText(tool.name, 64),
                groupDisplayName = meta.displayName,
                summary = cleanSummary,
                keywords = extractKeywords(tool.name, meta.displayName, meta.description, cleanSummary),
                definitionVersion = computeDefinitionVersion(tool),
                dependencyToolKeys = dependencyToolKeys,
                alwaysResident = alwaysResident,
                recommendedPinned = recommendedPinned,
                groupDescription = meta.description,
            ),
            tool = tool,
        )
    }

    /**
     * Build a deduplicated, stably-sorted [ToolCatalog] strictly from the authorized [candidates].
     * Empty groups are omitted; group summaries follow:
     * user short label -> existing trusted description -> local keywords from authorized tools -> name + count.
     */
    fun build(
        candidates: List<ToolCandidate>,
        customGroupLabels: Map<String, String> = emptyMap(),
    ): ToolCatalog {
        if (candidates.isEmpty()) return ToolCatalog.EMPTY

        // Deduplicate by providerName and toolKey while preserving first-registered priority.
        val deduped = linkedMapOf<String, ToolCandidate>()
        val seenKeys = hashSetOf<String>()
        for (candidate in candidates) {
            if (candidate.descriptor.providerName !in deduped && seenKeys.add(candidate.descriptor.toolKey)) {
                deduped[candidate.descriptor.providerName] = candidate
            }
        }
        val uniqueCandidates = deduped.values.toList()

        // Group stably by (sourceKind.sortOrder, groupKey)
        val grouped = uniqueCandidates.groupBy { it.descriptor.groupKey }
        val sortedGroupKeys = grouped.keys.sortedWith(
            compareBy<String> { key -> grouped.getValue(key).first().descriptor.sourceKind.sortOrder }
                .thenBy { it },
        )

        val usedShortRefs = hashSetOf<String>()
        val groupDescriptors = mutableListOf<ToolGroupDescriptor>()
        val toolShortRefs = linkedMapOf<String, String>()
        val byToolShortRef = linkedMapOf<String, ToolCandidate>()

        for (groupKey in sortedGroupKeys) {
            val members = grouped.getValue(groupKey)
                .sortedWith(compareBy<ToolCandidate> { it.descriptor.rawName }.thenBy { it.descriptor.toolKey })
            if (members.isEmpty()) continue
            val first = members.first().descriptor
            val baseRef = stableGroupShortRef(first.sourceKind, first.sourceId)
            val shortRef = allocateUniqueShortRef(baseRef, groupKey, usedShortRefs)
            val summary = resolveGroupSummary(
                groupKey = groupKey,
                displayName = first.groupDisplayName,
                trustedDescription = first.groupDescription,
                members = members,
                customGroupLabels = customGroupLabels,
            )
            groupDescriptors += ToolGroupDescriptor(
                groupKey = groupKey,
                shortRef = shortRef,
                sourceKind = first.sourceKind,
                displayName = first.groupDisplayName,
                oneLineSummary = summary,
                toolKeys = members.map { it.descriptor.toolKey },
            )
            val usedToolRefs = hashSetOf<String>()
            for (member in members) {
                var candidateRef = "$shortRef.${member.descriptor.rawName}"
                if (!usedToolRefs.add(candidateRef)) {
                    candidateRef = "$shortRef.${member.descriptor.providerName}"
                }
                toolShortRefs[member.descriptor.toolKey] = candidateRef
                byToolShortRef[candidateRef] = member
            }
        }

        return ToolCatalog(
            candidates = uniqueCandidates,
            groups = groupDescriptors,
            byToolKey = uniqueCandidates.associateBy { it.descriptor.toolKey },
            byProviderName = uniqueCandidates.associateBy { it.descriptor.providerName },
            byGroupKey = groupDescriptors.associateBy { it.groupKey },
            byGroupShortRef = groupDescriptors.associateBy { it.shortRef },
            toolShortRefs = toolShortRefs,
            byToolShortRef = byToolShortRef,
        )
    }

    private fun allocateUniqueShortRef(baseRef: String, groupKey: String, used: MutableSet<String>): String {
        if (used.add(baseRef)) return baseRef
        val extended = "${baseRef}_${sha256Hex(groupKey).take(4)}"
        if (used.add(extended)) return extended
        var i = 2
        while (true) {
            val candidate = "${baseRef}_$i"
            if (used.add(candidate)) return candidate
            i++
        }
    }

    private fun resolveGroupSummary(
        groupKey: String,
        displayName: String,
        trustedDescription: String?,
        members: List<ToolCandidate>,
        customGroupLabels: Map<String, String>,
    ): String {
        // Priority 1: User-authored custom short label
        customGroupLabels[groupKey]?.let { sanitizeCatalogText(it, 84) }
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        // Priority 2: Existing trusted service/plugin/module description
        trustedDescription?.let { sanitizeCatalogText(it, 84) }
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        // Priority 3: Local keyword extraction strictly from currently authorized & enabled tools in this group
        val extracted = extractGroupKeywordsFromMembers(members, limit = 5)
        if (extracted.isNotEmpty()) {
            return sanitizeCatalogText("含 ${extracted.joinToString("、")} 等能力", 84)
        }

        // Priority 4: Fallback to sanitized name + count
        return sanitizeCatalogText("$displayName（${members.size}项工具）", 84)
    }

    private fun extractGroupKeywordsFromMembers(members: List<ToolCandidate>, limit: Int): List<String> {
        val result = linkedSetOf<String>()
        for (member in members) {
            val rawTokens = member.descriptor.rawName
                .split(TOKEN_SPLIT_REGEX)
                .map { it.trim().lowercase() }
                .filter { it.length >= 2 && it !in STOP_WORDS && !it.all(Char::isDigit) }
            for (token in rawTokens) {
                result += token
                if (result.size >= limit) return result.toList()
            }
        }
        return result.toList()
    }

    internal fun computeDefinitionVersion(tool: Tool): String {
        val schemaStr = tool.parameters()?.let {
            runCatching { schemaJson.encodeToString(it) }.getOrNull()
        }.orEmpty()
        val material = "${tool.name}\u0000${tool.description}\u0000$schemaStr\u0000${tool.needsApproval}"
        return sha256Hex(material).take(16)
    }

    /**
     * Treat every external MCP/plugin title or description as untrusted data:
     * remove URLs/control chars/bidi overrides, escape markup boundaries, and truncate safely.
     */
    internal fun sanitizeCatalogText(raw: String?, maxChars: Int): String {
        if (raw.isNullOrBlank() || maxChars <= 0) return ""
        val cleaned = URL_REGEX.replace(raw, "")
            .replace(CONTROL_AND_BIDI_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("|", "/")
            .replace("｜", "/")
        return safeTruncateChars(cleaned, maxChars)
    }

    internal fun safeTruncateChars(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
            end--
        }
        return text.substring(0, end).trimEnd()
    }

    internal fun extractKeywords(vararg inputs: String): Set<String> {
        val out = linkedSetOf<String>()
        for (input in inputs) {
            if (input.isBlank()) continue
            val lower = sanitizeCatalogText(input, 200).lowercase()
            TOKEN_SPLIT_REGEX.split(lower).forEach { token ->
                val t = token.trim()
                if (t.length >= 2 && t !in STOP_WORDS) {
                    out += t
                }
            }
        }
        return out
    }

    private fun sha256Hex(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
