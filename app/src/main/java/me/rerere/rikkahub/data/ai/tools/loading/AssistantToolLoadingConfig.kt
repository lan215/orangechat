/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.tools.LocalMomentsContract

/**
 * Per-assistant tool schema loading strategy.
 * Orthogonal to tool authorization/permissions:
 * - [FULL]: sends all authorized tool schemas on every turn (legacy & default behavior).
 * - [ON_DEMAND]: sends resident/pinned tools + compact ≤2 KiB directory + `search_tools`/`load_tools`,
 *   mounting requested tool definitions dynamically on subsequent steps within the same run.
 */
@Serializable
enum class ToolLoadingMode {
    @SerialName("full")
    FULL,

    @SerialName("on_demand")
    ON_DEMAND,
}

/**
 * Serializable per-assistant on-demand tool loading configuration.
 * Stores ONLY stable group/tool keys (never cached schemas, URLs, credentials, or closures).
 */
@Serializable
data class AssistantToolLoadingConfig(
    val mode: ToolLoadingMode = ToolLoadingMode.FULL,
    /** User-pinned group keys (e.g. `mcp:<uuid>`, `plugin:<manifestId>`, `builtin:memory`). */
    val pinnedGroups: Set<String> = emptySet(),
    /** User-pinned single tool keys (e.g. `mcp:<uuid>:<rawName>`, `builtin:local:get_time_info`). */
    val pinnedTools: Set<String> = emptySet(),
    /**
     * When false, recommended resident defaults apply automatically alongside essential tools.
     * Once the user customizes pinned groups/tools, only essential tools + explicit pins are resident.
     */
    val customizedPins: Boolean = false,
    /** Optional short notice once per scope when a newly authorized tool group appears. */
    val notifyNewTools: Boolean = true,
    /** Optional user-authored short labels by groupKey (highest priority in catalog summary). */
    val customGroupLabels: Map<String, String> = emptyMap(),
) {
    /** Read the first settings screen's placeholder keys and write real keys on the next edit. */
    val resolvedPinnedTools: Set<String>
        get() = pinnedTools.mapTo(linkedSetOf()) { key ->
            when (key) {
                "builtin:moments:local_moments_feed" -> ToolCatalogBuilder.builtinToolKey("moments", LocalMomentsContract.TOOL_LIST)
                "builtin:moments:local_moments_comment" -> ToolCatalogBuilder.builtinToolKey("moments", LocalMomentsContract.TOOL_COMMENTS)
                "builtin:moments:local_moments_publish" -> ToolCatalogBuilder.builtinToolKey("moments", LocalMomentsContract.TOOL_PUBLISH)
                else -> key
            }
        }
}
