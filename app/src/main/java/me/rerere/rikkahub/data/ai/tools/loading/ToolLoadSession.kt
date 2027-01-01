/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.listen.ListenSearchCheckpoint

enum class ToolLoadScope {
    FOREGROUND,
    PROACTIVE,
}

/**
 * Immutable step snapshot computed before each model turn in `toolsForStep`.
 * The exact same [mountedTools] list MUST be used for provider serialization, tool name resolution,
 * argument validation, and approval checks — never falling back to the unmounted registry.
 */
data class ToolStepSnapshot(
    val catalog: ToolCatalog,
    val mountedTools: List<Tool>,
    val mountedToolKeys: Set<String>,
    val mountedDefinitionVersions: Map<String, String>,
    val mountedPluginIds: Set<String>,
    val catalogPrompt: String,
    val isOnDemandActive: Boolean,
)

/**
 * Lightweight serializable checkpoint persisted when a foreground turn pauses for user approval.
 * Stores stable tool keys, definition versions and optional search receipt references.
 * No closures, credentials, full schemas or song metadata.
 */
@Serializable
data class ToolLoadSessionCheckpoint(
    val assistantId: String,
    val conversationId: String,
    val scope: String,
    val branchAnchorId: String,
    val loadedToolKeys: List<String> = emptyList(),
    val loadedDefinitionVersions: Map<String, String> = emptyMap(),
    val listenSearch: ListenSearchCheckpoint? = null,
)

/**
 * Shared foreground & proactive on-demand tool loading session.
 * One instance per independent generation run, bound to `(assistantId, conversationId, runId, scope)`.
 * Stores stable tool key references (never cross-turn Tool closures); dynamically mounted tools
 * survive across tool-continuation steps in the same run and clear when the run finishes.
 */
class ToolLoadSession(
    val assistantId: String,
    val conversationId: String,
    val runId: String,
    val scope: ToolLoadScope,
    val config: AssistantToolLoadingConfig,
    private val newGroupsNoticeProvider: (ToolCatalog) -> Pair<String, List<String>> = { "" to emptyList() },
) {
    private val loadedToolKeys = linkedSetOf<String>()
    private val pinnedTools = config.resolvedPinnedTools
    private val loadedDefinitionVersions = linkedMapOf<String, String>()
    private val lock = Any()

    @Volatile
    private var latestCatalog: ToolCatalog = ToolCatalog.EMPTY

    @Volatile
    private var latestMountedKeys: Set<String> = emptySet()

    @Volatile
    private var latestRemainingSteps: Int = Int.MAX_VALUE

    @Volatile
    private var latestStepSnapshot: ToolStepSnapshot? = null

    private var consecutiveEmptySearches = 0
    private var consecutiveNoOpLoads = 0
    private var lastSearchSignature: String? = null
    private var pendingAckGroupKeys: List<String> = emptyList()
    private var discoveryNoticeConsumed = false

    fun currentSnapshot(): ToolStepSnapshot? = latestStepSnapshot

    fun loadedKeysSnapshot(): Set<String> = synchronized(lock) { loadedToolKeys.toSet() }

    fun pendingDiscoveryGroupKeys(): List<String> = synchronized(lock) { pendingAckGroupKeys.toList() }

    /**
     * Restore previously loaded refs from an approval-paused checkpoint within the same branch.
     * Actual mounting on resume still intersects strictly with live authorized candidates.
     */
    fun restoreFromCheckpoint(checkpoint: ToolLoadSessionCheckpoint) = synchronized(lock) {
        if (checkpoint.assistantId != assistantId ||
            checkpoint.conversationId != conversationId ||
            checkpoint.scope != scope.name
        ) return@synchronized
        loadedToolKeys.clear()
        loadedToolKeys.addAll(checkpoint.loadedToolKeys)
        loadedDefinitionVersions.clear()
        loadedDefinitionVersions.putAll(checkpoint.loadedDefinitionVersions)
    }

    fun exportCheckpoint(branchAnchorId: String): ToolLoadSessionCheckpoint = synchronized(lock) {
        ToolLoadSessionCheckpoint(
            assistantId = assistantId,
            conversationId = conversationId,
            scope = scope.name,
            branchAnchorId = branchAnchorId,
            loadedToolKeys = loadedToolKeys.toList(),
            loadedDefinitionVersions = loadedDefinitionVersions.toMap(),
        )
    }

    /**
     * Verify whether a previously paused tool call's schema definition version still matches
     * the live mounted tool before executing on approval resume.
     */
    fun isDefinitionVersionUnchanged(providerName: String, expectedVersion: String?): Boolean {
        if (expectedVersion.isNullOrBlank()) return true
        val snapshot = latestStepSnapshot ?: return false
        val candidate = snapshot.catalog.candidateByProviderName(providerName) ?: return false
        return candidate.descriptor.definitionVersion == expectedVersion
    }

    /**
     * Resolve the immutable tool surface for one model step.
     * - [ToolLoadingMode.FULL] or empty candidates or [isFinalTurn]: returns full authorized tools (or empty on final turn) with zero catalog/meta overhead.
     * - [ToolLoadingMode.ON_DEMAND]: intersects resident + pinned + dynamically loaded keys + dependencies with live [candidates],
     *   appending newly loaded tools in stable order and exposing `search_tools` / `load_tools` when loadable groups remain and [remainingToolSteps] > 0.
     */
    fun resolveStepSnapshot(
        candidates: List<ToolCandidate>,
        remainingToolSteps: Int,
        isFinalTurn: Boolean = false,
        activeScenarioToolNames: Set<String> = emptySet(),
    ): ToolStepSnapshot = synchronized(lock) {
        latestRemainingSteps = remainingToolSteps
        val catalog = ToolCatalogBuilder.build(candidates, config.customGroupLabels)
        latestCatalog = catalog

        // Even a completely empty authorized catalog invalidates previously loaded references.
        loadedToolKeys.retainAll { catalog.candidateByKey(it) != null }
        loadedDefinitionVersions.keys.retainAll(loadedToolKeys)

        if (isFinalTurn || catalog.candidates.isEmpty()) {
            val emptySnapshot = ToolStepSnapshot(
                catalog = catalog,
                mountedTools = emptyList(),
                mountedToolKeys = emptySet(),
                mountedDefinitionVersions = emptyMap(),
                mountedPluginIds = emptySet(),
                catalogPrompt = "",
                isOnDemandActive = config.mode == ToolLoadingMode.ON_DEMAND,
            )
            latestMountedKeys = emptySet()
            latestStepSnapshot = emptySnapshot
            return@synchronized emptySnapshot
        }

        if (config.mode == ToolLoadingMode.FULL) {
            val fullMounted = catalog.candidates
            val fullKeys = fullMounted.mapTo(linkedSetOf()) { it.descriptor.toolKey }
            val fullSnapshot = ToolStepSnapshot(
                catalog = catalog,
                mountedTools = fullMounted.map { it.tool },
                mountedToolKeys = fullKeys,
                mountedDefinitionVersions = fullMounted.associate { it.descriptor.toolKey to it.descriptor.definitionVersion },
                mountedPluginIds = fullMounted.mapNotNullTo(linkedSetOf()) { it.descriptor.pluginIdForPrompt },
                catalogPrompt = "",
                isOnDemandActive = false,
            )
            latestMountedKeys = fullKeys
            latestStepSnapshot = fullSnapshot
            return@synchronized fullSnapshot
        }

        // Stable ordering: 1) essential & pinned resident tools (in catalog order),
        // 2) dynamically loaded tools (in insertion order so prompt cache prefix grows append-only),
        // 3) authorized dependencies of mounted tools,
        // 4) meta-tools (search_tools, load_tools) at a stable position when loadable tools remain.
        val mountedOrdered = linkedMapOf<String, ToolCandidate>()

        fun mountWithDependencies(candidate: ToolCandidate) {
            if (mountedOrdered.containsKey(candidate.descriptor.toolKey)) return
            mountedOrdered[candidate.descriptor.toolKey] = candidate
            candidate.descriptor.dependencyToolKeys.forEach { depKey ->
                catalog.candidateByKey(depKey)?.let { dep ->
                    if (!mountedOrdered.containsKey(dep.descriptor.toolKey)) {
                        mountedOrdered[dep.descriptor.toolKey] = dep
                    }
                }
            }
        }

        // 1. Resident essentials + active scenario cards + user pins (or recommended defaults)
        val residentCandidates = catalog.candidates.filter { candidate ->
            val d = candidate.descriptor
            d.alwaysResident ||
                d.rawName in activeScenarioToolNames ||
                d.providerName in activeScenarioToolNames ||
                d.groupKey in config.pinnedGroups || d.toolKey in pinnedTools ||
                (!config.customizedPins && d.recommendedPinned)
        }
        residentCandidates.forEach(::mountWithDependencies)

        // 2. Dynamically loaded tools (in append order)
        loadedToolKeys.forEach { key ->
            catalog.candidateByKey(key)?.let { candidate ->
                mountWithDependencies(candidate)
                loadedDefinitionVersions[key] = candidate.descriptor.definitionVersion
            }
        }

        val mountedKeys = mountedOrdered.keys.toSet()
        latestMountedKeys = mountedKeys

        val hasUnmountedLoadable = catalog.candidates.any { it.descriptor.toolKey !in mountedKeys }
        val exposeDiscovery = hasUnmountedLoadable && remainingToolSteps > 0

        val mountedTools = buildList {
            addAll(mountedOrdered.values.map { it.tool })
            if (exposeDiscovery) {
                add(
                    buildSearchToolsMetaTool(
                        catalogProvider = { latestCatalog },
                        mountedToolKeysProvider = { latestMountedKeys },
                        onEmptyOrRepeatCheck = ::recordSearchCall,
                    ),
                )
                add(
                    buildLoadToolsMetaTool(
                        onLoadRequest = ::handleLoadRequest,
                    ),
                )
            }
        }

        val notice = if (exposeDiscovery && config.notifyNewTools && !discoveryNoticeConsumed) {
            val (text, keys) = newGroupsNoticeProvider(catalog)
            if (keys.isNotEmpty()) {
                pendingAckGroupKeys = keys
                discoveryNoticeConsumed = true
            }
            text
        } else {
            ""
        }

        val catalogPrompt = if (exposeDiscovery) {
            renderToolCatalogPrompt(
                catalog = catalog,
                mountedToolKeys = mountedKeys,
                newGroupsNotice = notice,
            )
        } else {
            ""
        }

        val snapshot = ToolStepSnapshot(
            catalog = catalog,
            mountedTools = mountedTools,
            mountedToolKeys = mountedKeys,
            mountedDefinitionVersions = mountedOrdered.values.associate {
                it.descriptor.toolKey to it.descriptor.definitionVersion
            },
            mountedPluginIds = mountedOrdered.values.mapNotNullTo(linkedSetOf()) { it.descriptor.pluginIdForPrompt },
            catalogPrompt = catalogPrompt,
            isOnDemandActive = true,
        )
        latestStepSnapshot = snapshot
        snapshot
    }

    private fun recordSearchCall(query: String, group: String?, cursor: String?, matchCount: Int): String? =
        synchronized(lock) {
            val sig = "$query\u0000${group.orEmpty()}\u0000${cursor.orEmpty()}"
            val isRepeatSamePage = sig == lastSearchSignature
            lastSearchSignature = sig
            if (matchCount == 0 || isRepeatSamePage) {
                consecutiveEmptySearches++
            } else {
                consecutiveEmptySearches = 0
            }
            when {
                consecutiveEmptySearches >= 3 ->
                    "已连续 $consecutiveEmptySearches 次未发现新工具结果；请更换关键词、改用目录短引用直接 load_tools，或直接结束本轮回答。"
                matchCount == 0 ->
                    "未找到匹配工具；可尝试更短关键词或留空 query 浏览全部可见组。"
                else -> null
            }
        }

    private fun handleLoadRequest(groups: List<String>, tools: List<String>): JsonObject = synchronized(lock) {
        val catalog = latestCatalog
        val added = linkedSetOf<String>()
        val alreadyLoaded = linkedSetOf<String>()
        val unavailable = linkedSetOf<String>()

        if (latestRemainingSteps <= 0) {
            val allRequested = (groups + tools).distinct()
            return@synchronized buildJsonObject {
                put("added", buildJsonArray {})
                put("already_loaded", buildJsonArray {})
                put("unavailable", buildJsonArray {})
                put("over_budget", buildJsonArray { allRequested.forEach { add(JsonPrimitive(it)) } })
                put("next_step_hint", "本轮已无剩余工具步数，无法挂载新工具；请直接基于已有信息完成回复。")
            }
        }

        // A model can issue multiple load requests before the next snapshot. Keep those
        // requests idempotent without exposing newly registered tools to the current step.
        fun register(candidate: ToolCandidate) {
            val descriptor = candidate.descriptor
            val key = descriptor.toolKey
            if (key in latestMountedKeys || !loadedToolKeys.add(key)) return
            loadedDefinitionVersions[key] = descriptor.definitionVersion
            added += catalog.shortRefOfTool(key)
        }

        fun load(ref: String, keys: List<String>) {
            val before = loadedToolKeys.size
            for (key in keys) {
                val candidate = catalog.candidateByKey(key) ?: continue
                register(candidate)
                for (dependency in candidate.descriptor.dependencyToolKeys) {
                    catalog.candidateByKey(dependency)?.let(::register)
                }
            }
            if (loadedToolKeys.size == before) alreadyLoaded += ref
        }

        for (ref in groups) {
            val group = catalog.groupByRef(ref)
            if (group == null) unavailable += ref else load(group.shortRef, group.toolKeys)
        }
        for (ref in tools) {
            val key = catalog.candidateByRef(ref)?.descriptor?.toolKey
            if (key == null) unavailable += ref else load(catalog.shortRefOfTool(key), listOf(key))
        }

        if (added.isEmpty()) {
            consecutiveNoOpLoads++
        } else {
            consecutiveNoOpLoads = 0
        }

        val hint = buildString {
            when {
                added.isNotEmpty() -> {
                    append("已登记加载 ${added.size} 项工具，将在下一步自动挂载真实定义；请在下一步直接调用对应工具。")
                }
                consecutiveNoOpLoads >= 3 -> {
                    append("已连续 $consecutiveNoOpLoads 次加载无新增工具；请直接使用已挂载工具或直接回复，不要继续重复加载。")
                }
                alreadyLoaded.isNotEmpty() -> {
                    append("请求的工具已挂载或已登记，将在下一步可用。")
                }
                else -> {
                    append("所选引用不可用或未获授权；可调用 search_tools 查看当前可见工具。")
                }
            }
        }

        buildJsonObject {
            put("added", buildJsonArray { added.forEach { add(JsonPrimitive(it)) } })
            put("already_loaded", buildJsonArray { alreadyLoaded.forEach { add(JsonPrimitive(it)) } })
            put("unavailable", buildJsonArray { unavailable.forEach { add(JsonPrimitive(it)) } })
            put("over_budget", buildJsonArray {})
            put("next_step_hint", hint)
        }
    }

    companion object {
        private val checkpointJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encodeCheckpoint(checkpoint: ToolLoadSessionCheckpoint): String =
            checkpointJson.encodeToString(checkpoint)

        fun decodeCheckpoint(raw: String): ToolLoadSessionCheckpoint? =
            runCatching { checkpointJson.decodeFromString<ToolLoadSessionCheckpoint>(raw) }.getOrNull()
    }
}
