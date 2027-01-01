/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.ai.registry

/**
 * Normalizes relay / proxy wrapped model IDs (e.g. `[kiro自营-个人号-量c]claude-opus-4-6-thinking`,
 * `【官转】gpt-5.4-mini`, `自营-gemini-2.5-pro-thinking`) into canonical lookup candidates
 * while preserving the user's original `modelId` for API requests.
 */
object ModelIdNormalizer {
    private val OPEN_TO_CLOSE_BRACKETS = mapOf(
        '[' to ']',
        '(' to ')',
        '{' to '}',
        '【' to '】',
        '（' to '）',
        '「' to '」',
        '『' to '』',
    )
    private val CLOSE_TO_OPEN_BRACKETS = OPEN_TO_CLOSE_BRACKETS.entries.associate { (open, close) ->
        close to open
    }

    private val KNOWN_VENDOR_NAMESPACES = setOf(
        "anthropic",
        "openai",
        "google",
        "deepseek",
        "qwen",
        "alibaba",
        "aliyun",
        "moonshot",
        "moonshotai",
        "kimi",
        "xai",
        "x-ai",
        "zhipu",
        "zhipuai",
        "zai",
        "glm",
        "minimax",
        "bytedance",
        "doubao",
        "volcengine",
        "mistral",
        "mistralai",
        "meta",
        "meta-llama",
        "stepfun",
        "xiaomi",
        "internlm",
        "cohere",
        "perplexity",
    )

    private val NO_THINKING_SUFFIX = Regex(
        """(?:[-_:/](?:no[-_]?thinking|non[-_]?thinking|nothink))$""",
        RegexOption.IGNORE_CASE,
    )
    private val THINKING_SUFFIX = Regex(
        """(?:[-_:/](?:thinking|think))$""",
        RegexOption.IGNORE_CASE,
    )
    private val RELAY_MODE_SUFFIX = Regex(
        """(?:[-_:/](?:no[-_]?thinking|non[-_]?thinking|nothink|thinking|think|search|online|web|free|nitro|exacto|extended|max|high|medium|low|minimal|xhigh|fast|1m|200k|vip|cc))$""",
        RegexOption.IGNORE_CASE,
    )
    private val DATE_SNAPSHOT_SUFFIX = Regex("""[-_](?:20\d{6}|20\d{2}-\d{2}-\d{2})$""")
    private val CLAUDE_VERSION_FIRST = Regex(
        """^(claude)-(\d+)[-.](\d+)-(opus|sonnet|haiku)(.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val CLAUDE_FAMILY_FIRST = Regex(
        """^(claude)-(opus|sonnet|haiku)-(\d+)[-.](\d+)(.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val VERSION_DOT_BETWEEN_DIGITS = Regex("""(\d)\.(\d)""")
    private val VERSION_DASH_BETWEEN_DIGITS = Regex("""(\d)-(\d)""")
    private val O_SERIES_PREFIX = Regex("""^o[134](?:$|[-_.])""")

    private fun isRelaySeparator(ch: Char): Boolean =
        ch.isWhitespace() || ch == '-' || ch == '_' || ch == ':' || ch == '|' || ch == '/' || ch == '·' || ch == '•'

    private fun stripLeadingBracketTag(value: String): String {
        val trimmed = value.trimStart()
        val open = trimmed.firstOrNull() ?: return trimmed
        val close = OPEN_TO_CLOSE_BRACKETS[open] ?: return trimmed
        val closeIndex = trimmed.indexOf(close, startIndex = 1)
        if (closeIndex <= 0) return trimmed
        val nestedOpen = trimmed.indexOf(open, startIndex = 1)
        if (nestedOpen in 1 until closeIndex) return trimmed
        return trimmed.substring(closeIndex + 1).trimStart()
    }

    private fun stripTrailingBracketTag(value: String): String {
        val trimmed = value.trimEnd()
        val close = trimmed.lastOrNull() ?: return trimmed
        val open = CLOSE_TO_OPEN_BRACKETS[close] ?: return trimmed
        val openIndex = trimmed.lastIndexOf(open, startIndex = trimmed.lastIndex - 1)
        if (openIndex < 0) return trimmed
        val nestedClose = trimmed.lastIndexOf(close, startIndex = trimmed.lastIndex - 1)
        if (nestedClose > openIndex) return trimmed
        return trimmed.substring(0, openIndex).trimEnd()
    }

    private fun stripLeadingNonAsciiLabel(value: String): String {
        if (value.isEmpty() || value.first().code <= 0x7F) return value
        var i = 0
        while (i < value.length && value[i].code > 0x7F) i++
        while (i < value.length && isRelaySeparator(value[i])) i++
        return value.substring(i)
    }

    private fun stripTrailingNonAsciiLabel(value: String): String {
        if (value.isEmpty() || value.last().code <= 0x7F) return value
        var end = value.length
        while (end > 0 && value[end - 1].code > 0x7F) end--
        while (end > 0 && isRelaySeparator(value[end - 1])) end--
        return value.substring(0, end)
    }

    /**
     * Strips outer relay bracket tags and leading/trailing non-ASCII labels.
     * Returns the trimmed original string if stripping would remove everything.
     */
    fun stripRelayWrappers(rawModelId: String): String {
        val trimmed = rawModelId.trim()
        if (trimmed.isEmpty()) return trimmed

        var current = trimmed
        repeat(8) {
            val next = stripTrailingBracketTag(stripLeadingBracketTag(current))
                .trim()
                .trimStart('-', '_', ':', '|', '·', '•', ' ')
                .trimEnd('-', '_', ':', '|', '·', '•', ' ')
            if (next == current || next.isEmpty()) return@repeat
            current = next
        }

        val asciiTrimmed = stripTrailingNonAsciiLabel(stripLeadingNonAsciiLabel(current)).trim()
        if (asciiTrimmed.any { it in 'a'..'z' || it in 'A'..'Z' }) {
            current = asciiTrimmed
        }

        return current.ifBlank { trimmed }
    }

    fun hasExplicitNoThinkingSuffix(rawModelId: String): Boolean = explicitThinking(rawModelId) == false

    fun hasExplicitThinkingSuffix(rawModelId: String): Boolean = explicitThinking(rawModelId) == true

    private fun explicitThinking(rawModelId: String): Boolean? {
        var remaining = stripRelayWrappers(rawModelId)
        repeat(4) {
            if (NO_THINKING_SUFFIX.containsMatchIn(remaining)) return false
            if (THINKING_SUFFIX.containsMatchIn(remaining)) return true
            val suffix = RELAY_MODE_SUFFIX.find(remaining) ?: return null
            remaining = remaining.take(suffix.range.first)
        }
        return null
    }

    /**
     * Generates ordered lookup candidates for online catalog resolution.
     * Exact [rawModelId] is always first.
     */
    fun catalogCandidates(
        rawModelId: String,
        allowArbitraryNamespaceStrip: Boolean,
    ): List<String> {
        val trimmed = rawModelId.trim()
        if (trimmed.isEmpty()) return emptyList()

        val result = LinkedHashSet<String>()
        result.add(trimmed)

        val stripped = stripRelayWrappers(trimmed)
        val hasWrapper = stripped != trimmed

        val baseSeeds = LinkedHashSet<String>()
        baseSeeds.add(stripped)
        if (stripped.lowercase() != stripped) baseSeeds.add(stripped.lowercase())

        // Namespace stripping: allowed on unknown/relay endpoints, or for recognized vendor namespaces.
        for (seed in baseSeeds.toList()) {
            val slashIndex = seed.indexOf('/')
            if (slashIndex > 0 && slashIndex < seed.lastIndex) {
                val prefix = seed.substring(0, slashIndex).lowercase()
                val tail = seed.substring(slashIndex + 1).trim()
                if (tail.isNotEmpty() && (allowArbitraryNamespaceStrip || hasWrapper || prefix in KNOWN_VENDOR_NAMESPACES)) {
                    baseSeeds.add(tail)
                    val tailAfterLastSlash = tail.substringAfterLast('/').trim()
                    if (tailAfterLastSlash.isNotEmpty()) baseSeeds.add(tailAfterLastSlash)
                }
            }
        }

        fun addVariants(seed: String) {
            if (seed.isBlank()) return
            result.add(seed)
            val lower = seed.lowercase()
            result.add(lower)

            // Peel relay suffixes iteratively (e.g. "-thinking", "-search", "-high", ":free")
            var peeled = lower
            repeat(4) {
                val next = peeled.replace(RELAY_MODE_SUFFIX, "").trim('-', '_', ':', '/')
                if (next == peeled || next.isEmpty()) return@repeat
                peeled = next
                result.add(peeled)
            }

            // Snapshot date stripping (e.g. claude-sonnet-4-5-20250929 -> claude-sonnet-4-5)
            for (item in result.toList()) {
                val noDate = item.replace(DATE_SNAPSHOT_SUFFIX, "")
                if (noDate != item && noDate.isNotBlank()) result.add(noDate)
            }
        }

        baseSeeds.forEach(::addVariants)

        // Dot/dash version & Claude family-order equivalence (e.g. claude-4-6-opus <-> claude-opus-4-6)
        for (candidate in result.toList()) {
            CLAUDE_VERSION_FIRST.matchEntire(candidate)?.let { m ->
                val (c, maj, min, fam, rest) = m.destructured
                result.add("$c-$fam-$maj-$min$rest")
                result.add("$c-$fam-$maj.$min$rest")
                result.add("$c-$maj-$min-$fam$rest")
                result.add("$c-$maj.$min-$fam$rest")
            }
            CLAUDE_FAMILY_FIRST.matchEntire(candidate)?.let { m ->
                val (c, fam, maj, min, rest) = m.destructured
                result.add("$c-$fam-$maj-$min$rest")
                result.add("$c-$fam-$maj.$min$rest")
                result.add("$c-$maj-$min-$fam$rest")
                result.add("$c-$maj.$min-$fam$rest")
            }
            if (VERSION_DOT_BETWEEN_DIGITS.containsMatchIn(candidate)) {
                result.add(candidate.replace(VERSION_DOT_BETWEEN_DIGITS, "$1-$2"))
            }
            if (VERSION_DASH_BETWEEN_DIGITS.containsMatchIn(candidate)) {
                result.add(candidate.replace(VERSION_DASH_BETWEEN_DIGITS, "$1.$2"))
            }
        }

        return result.toList()
    }

    /**
     * Infers the canonical first-party `models.dev` provider ID for well-known model families
     * so conflicting reseller entries on an unknown proxy endpoint don't block resolution.
     */
    fun canonicalProviderId(normalizedModelId: String): String? {
        val lower = stripRelayWrappers(normalizedModelId).substringAfterLast('/').lowercase()
        return when {
            lower.startsWith("claude-") || lower.startsWith("claude_") -> "anthropic"
            lower.startsWith("gemini-") || lower.startsWith("gemini_") -> "google"
            lower.startsWith("gpt-") || O_SERIES_PREFIX.containsMatchIn(lower) -> "openai"
            lower.startsWith("deepseek-") || lower.startsWith("deepseek_") -> "deepseek"
            lower.startsWith("grok-") || lower.startsWith("grok_") -> "xai"
            lower.startsWith("kimi-") || lower.startsWith("moonshot-") -> "moonshotai"
            lower.startsWith("qwen") -> "alibaba"
            lower.startsWith("glm-") -> "zhipuai"
            lower.startsWith("minimax-") -> "minimax"
            else -> null
        }
    }
}
