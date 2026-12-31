/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.ai.tools.loading

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage

/**
 * Privacy-safe, zero-network request payload snapshot for comparing tool loading strategies.
 * Records only counts, UTF-8 byte sizes, explicitly labeled heuristic token estimates, and
 * anonymized group bucket counts — never credentials, URLs, conversations, or tool receipts.
 */
data class ToolRequestPayloadMetrics(
    val scenario: String,
    val strategy: String,
    val toolCount: Int,
    val toolSchemaBytes: Int,
    val catalogPromptBytes: Int,
    val toolSystemPromptBytes: Int,
    val pluginOverviewPromptBytes: Int,
    val totalToolOverheadBytes: Int,
    val estimatedToolOverheadTokens: Int,
    val tokenCountIsEstimate: Boolean = true,
    val anonymizedGroupBuckets: Map<String, Int> = emptyMap(),
) {
    val catalogAndToolPromptBytes: Int
        get() = catalogPromptBytes + toolSystemPromptBytes + pluginOverviewPromptBytes
}

/**
 * Multi-turn task rollup for A/B comparison across strategies.
 */
data class ToolTaskMetricsSummary(
    val scenario: String,
    val strategy: String,
    val modelRoundTrips: Int,
    val cumulativeToolOverheadBytes: Int,
    val cumulativeEstimatedOverheadTokens: Int,
    val cumulativePromptInputBytes: Int,
    val estimatedCacheablePrefixBytes: Int,
    val estimatedOutputBytes: Int,
    val simulatedLatencyMs: Long,
    val failedTurns: Int,
    val succeeded: Boolean,
)

internal object ToolPayloadMetrics {
    private val compactJson = Json {
        encodeDefaults = false
        explicitNulls = false
    }

    /**
     * Serialize tool definitions into the exact OpenAI-style wire JSON shape sent to providers,
     * returning the UTF-8 byte count without logging or persisting any sensitive content.
     */
    fun serializedToolSchemaBytes(tools: List<Tool>): Int {
        if (tools.isEmpty()) return 0
        val wireArray = buildJsonArray {
            tools.forEach { tool ->
                val schemaJson = tool.parameters()?.let {
                    runCatching { compactJson.encodeToJsonElement(me.rerere.ai.core.InputSchema.serializer(), it) }
                        .getOrNull()
                } ?: JsonObject(emptyMap())
                add(buildJsonObject {
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", schemaJson)
                    })
                })
            }
        }
        return compactJson.encodeToString(wireArray).toByteArray(Charsets.UTF_8).size
    }

    /**
     * Measure tool-related overhead for one outbound request snapshot.
     */
    fun measure(
        scenario: String,
        strategy: String,
        tools: List<Tool>,
        model: Model,
        messages: List<UIMessage>,
        catalogPrompt: String = "",
        pluginOverviewPrompts: List<String> = emptyList(),
        groupBucketOf: ((Tool) -> String)? = null,
    ): ToolRequestPayloadMetrics {
        val schemaBytes = serializedToolSchemaBytes(tools)
        val catalogBytes = catalogPrompt.toByteArray(Charsets.UTF_8).size
        val toolSysPromptBytes = tools.sumOf { tool ->
            tool.systemPrompt(model, messages).toByteArray(Charsets.UTF_8).size
        }
        val pluginPromptBytes = pluginOverviewPrompts.sumOf { it.toByteArray(Charsets.UTF_8).size }
        val totalBytes = schemaBytes + catalogBytes + toolSysPromptBytes + pluginPromptBytes
        val allTextForEstimate = buildString {
            append(catalogPrompt)
            tools.forEach { tool ->
                append(tool.name).append(' ').append(tool.description)
                tool.parameters()?.let {
                    runCatching { append(compactJson.encodeToString(it)) }
                }
                append(tool.systemPrompt(model, messages))
            }
            pluginOverviewPrompts.forEach { append(it) }
        }
        val buckets = if (groupBucketOf != null) {
            tools.groupingBy(groupBucketOf).eachCount().toSortedMap()
        } else {
            emptyMap()
        }
        return ToolRequestPayloadMetrics(
            scenario = scenario,
            strategy = strategy,
            toolCount = tools.size,
            toolSchemaBytes = schemaBytes,
            catalogPromptBytes = catalogBytes,
            toolSystemPromptBytes = toolSysPromptBytes,
            pluginOverviewPromptBytes = pluginPromptBytes,
            totalToolOverheadBytes = totalBytes,
            estimatedToolOverheadTokens = estimateTokensHeuristic(allTextForEstimate),
            tokenCountIsEstimate = true,
            anonymizedGroupBuckets = buckets,
        )
    }

    /**
     * Clearly labeled heuristic token estimator (not an exact model tokenizer):
     * CJK characters ~1.3 chars/token; ASCII/JSON ~3.6 chars/token.
     */
    fun estimateTokensHeuristic(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var ascii = 0
        for (ch in text) {
            if (ch.code >= 0x2E80) cjk++ else ascii++
        }
        val cjkTokens = (cjk * 10 + 12) / 13
        val asciiTokens = (ascii * 10 + 35) / 36
        return (cjkTokens + asciiTokens).coerceAtLeast(1)
    }

    fun reductionPercent(fullBytes: Int, candidateBytes: Int): Double {
        if (fullBytes <= 0) return 0.0
        return ((fullBytes - candidateBytes).toDouble() / fullBytes.toDouble()) * 100.0
    }
}
