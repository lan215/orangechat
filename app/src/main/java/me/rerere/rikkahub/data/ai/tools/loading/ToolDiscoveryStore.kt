/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class ToolDiscoveryBaseline(
    val initialized: Boolean = false,
    val seenGroupKeys: Set<String> = emptySet(),
)

/**
 * Tracks seen stable tool group keys per assistant + scope ("fg" / "bg") for optional
 * new-tool discovery notices:
 * - First run in ON_DEMAND mode silently establishes a baseline (returns empty list).
 * - Later runs return only newly authorized stable group keys; renaming or reconnecting keeps
 *   the same groupKey (server UUID / plugin manifest ID) so there is zero spam.
 * - Call [acknowledge] only after the model turn completes successfully.
 */
internal class ToolDiscoveryStore(
    context: Context,
    assistantId: String,
    scope: String,
) {
    private val prefs = context.getSharedPreferences("tool_discovery_v1", Context.MODE_PRIVATE)
    private val key = "$assistantId/$scope"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun pendingNewGroups(currentCatalog: ToolCatalog): List<ToolGroupDescriptor> = synchronized(lock) {
        val currentKeys = currentCatalog.groups.mapTo(linkedSetOf()) { it.groupKey }
        val state = read()
        if (!state.initialized) {
            save(ToolDiscoveryBaseline(initialized = true, seenGroupKeys = currentKeys))
            return@synchronized emptyList()
        }
        val newKeys = currentKeys - state.seenGroupKeys
        if (newKeys.isEmpty()) return@synchronized emptyList()
        currentCatalog.groups.filter { it.groupKey in newKeys }
    }

    fun acknowledge(groupKeys: Collection<String>) = synchronized(lock) {
        if (groupKeys.isEmpty()) return@synchronized
        val state = read()
        save(
            state.copy(
                initialized = true,
                seenGroupKeys = state.seenGroupKeys + groupKeys,
            ),
        )
    }

    fun reset() = synchronized(lock) {
        prefs.edit().remove(key).commit()
    }

    fun formatNotice(newGroups: List<ToolGroupDescriptor>): String {
        if (newGroups.isEmpty()) return ""
        val labels = newGroups.take(4).joinToString("、") { "${it.displayName}(${it.shortRef})" }
        val suffix = if (newGroups.size > 4) " 等 ${newGroups.size} 组" else ""
        return "（本轮新发现可用工具组：$labels$suffix；有需要时可用 load_tools 加载，无需为它专门行动。）"
    }

    private fun read(): ToolDiscoveryBaseline =
        prefs.getString(key, null)?.let { raw ->
            runCatching { json.decodeFromString<ToolDiscoveryBaseline>(raw) }.getOrNull()
        } ?: ToolDiscoveryBaseline()

    private fun save(state: ToolDiscoveryBaseline) {
        prefs.edit().putString(key, json.encodeToString(state)).commit()
    }

    private companion object {
        val lock = Any()
    }
}
