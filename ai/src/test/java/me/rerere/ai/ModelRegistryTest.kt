/*
 * 西瓜瓣 WatermelonChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.ai

import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.registry.ModelRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRegistryTest {
    @Test
    fun explicitThinkingSurvivesOuterRelaySuffixes() {
        val abilities = ModelRegistry.MODEL_ABILITIES
        assertFalse(ModelAbility.REASONING in abilities.getData("[中转]claude-opus-4-6-nothinking:free"))
        assertTrue(ModelAbility.REASONING in abilities.getData("deepseek-chat-thinking-search:free"))
        assertFalse(ModelAbility.REASONING in abilities.getData("claude-opus-4-6-no-thinking-high:free"))
    }

    @Test
    fun audioFamiliesDoNotInheritOrdinaryGpt4oVision() {
        listOf("gpt-4o-audio-preview", "gpt-4o-mini-audio-preview-2024-12-17",
            "gpt-4o-audio-preview-2024-12-17", "openai/gpt-4o-audio-preview", "gpt-audio", "gpt-audio-mini").forEach { id ->
            assertEquals(id, listOf(Modality.TEXT), ModelRegistry.MODEL_INPUT_MODALITIES.getData(id))
        }
        listOf("gpt-4o", "gpt-4o-mini", "openai/gpt-4o").forEach { id ->
            assertTrue(id, Modality.IMAGE in ModelRegistry.MODEL_INPUT_MODALITIES.getData(id))
        }
    }

    @Test
    fun testGPT5() {
        assertTrue(ModelRegistry.GPT_5.match("gpt-5"))
        assertFalse(ModelRegistry.GPT_5.match("gpt-5-chat"))
        assertTrue(ModelRegistry.GPT_5.match("gpt-5-mini"))
        assertFalse(ModelRegistry.GPT_5.match("deepseek-v3"))
        assertFalse(ModelRegistry.GPT_5.match("gemini-2.0-flash"))
        assertFalse(ModelRegistry.GPT_5.match("gpt-5.1"))
        assertFalse(ModelRegistry.GPT_5.match("gpt-4o"))
        assertFalse(ModelRegistry.GPT_5.match("gpt-5.0"))
        assertFalse(ModelRegistry.GPT_5.match("gpt-6"))
    }

    @Test
    fun testGemini25() {
        assertTrue(ModelRegistry.GEMINI_LATEST.match("gemini-flash-latest"))
        assertTrue(ModelRegistry.GEMINI_LATEST.match("gemini-pro-latest"))
        assertTrue(ModelRegistry.GEMINI_2_5_FLASH.match("gemini-2.5-flash"))
        assertFalse(ModelRegistry.GEMINI_2_5_FLASH.match("gemini-2.5-pro"))
        assertFalse(ModelRegistry.GEMINI_2_5_FLASH.match("gemini-2.5-flash-image-preview"))
        assertTrue(ModelRegistry.GEMINI_2_5_IMAGE.match("gemini-2.5-flash-image"))
        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE),
            ModelRegistry.MODEL_OUTPUT_MODALITIES.getData("gemini-2.5-flash-image")
        )
        assertEquals(
            listOf(Modality.TEXT),
            ModelRegistry.MODEL_OUTPUT_MODALITIES.getData("gemini-2.5-flash")
        )
    }

    @Test
    fun testClaudeSeries() {
        assertTrue(ModelRegistry.CLAUDE_SERIES.match("claude-sonnet-4.5-20250929"))
        assertTrue(ModelRegistry.CLAUDE_SERIES.match("claude-4.5-sonnet"))
        assertTrue(ModelRegistry.CLAUDE_SERIES.match("claude-sonnet-4-20250929"))
        assertTrue(ModelRegistry.CLAUDE_SERIES.match("claude-4-sonnet"))
        assertTrue(ModelRegistry.CLAUDE_SERIES.match("claude-3.5-sonnet"))
    }

    @Test
    fun testSpecificityPriority() {
        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData("kimi-k2.5")
        )
        assertEquals(
            listOf(Modality.TEXT),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData("kimi-k2")
        )
    }

    @Test
    fun testKimiK3OfficialAndBareIds() {
        assertTrue(ModelRegistry.KIMI_K3.match("kimi-k3"))
        assertTrue(ModelRegistry.KIMI_K3.match("moonshot-kimi-k3-preview"))
        assertFalse(ModelRegistry.KIMI_K3.match("k3"))
        assertTrue(ModelRegistry.KIMI_K3_ALIAS.match("k3"))
        assertFalse(ModelRegistry.KIMI_K3_ALIAS.match("k3-preview"))

        listOf("kimi-k3", "k3").forEach { modelId ->
            assertEquals(
                listOf(Modality.TEXT, Modality.IMAGE),
                ModelRegistry.MODEL_INPUT_MODALITIES.getData(modelId)
            )
            assertEquals(
                listOf(ModelAbility.TOOL, ModelAbility.REASONING),
                ModelRegistry.MODEL_ABILITIES.getData(modelId)
            )
        }
    }

    @Test
    fun testOpenAIOModels() {
        assertTrue(ModelRegistry.OPENAI_O_MODELS.match("o1"))
        assertTrue(ModelRegistry.OPENAI_O_MODELS.match("o3-mini"))
        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData("o3-mini")
        )
    }

    @Test
    fun testGlm5AndMinimaxM25() {
        assertEquals(
            listOf(Modality.TEXT),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData("glm-5")
        )
        assertEquals(
            listOf(Modality.TEXT),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData("minimax-m2.5")
        )
        assertEquals(
            listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            ModelRegistry.MODEL_ABILITIES.getData("glm-5")
        )
        assertEquals(
            listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            ModelRegistry.MODEL_ABILITIES.getData("minimax-m2.5")
        )
    }

    @Test
    fun testDeepseekV4() {
        val reasonerAbilities = ModelRegistry.MODEL_ABILITIES.getData("deepseek-reasoner")
        assertEquals(
            reasonerAbilities,
            ModelRegistry.MODEL_ABILITIES.getData("deepseek-v4-flash")
        )
        assertEquals(
            reasonerAbilities,
            ModelRegistry.MODEL_ABILITIES.getData("deepseek-v4-pro")
        )
    }

    @Test
    fun testRelayWrappedModelNames() {
        val kiroClaude = "[kiro自营-个人号-量c]claude-opus-4-6-thinking"
        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData(kiroClaude)
        )
        assertEquals(
            listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            ModelRegistry.MODEL_ABILITIES.getData(kiroClaude)
        )

        // CJK prefix glued directly to ASCII model name must still tokenize cleanly.
        val glued = "自营claude-opus-4-6"
        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData(glued)
        )
        assertEquals(
            listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            ModelRegistry.MODEL_ABILITIES.getData(glued)
        )

        // Relay tag containing o1 must not misclassify a text-only DeepSeek chat model as OpenAI o1.
        val bracketNoise = "[o1线路-4号]deepseek-chat"
        assertEquals(
            listOf(Modality.TEXT),
            ModelRegistry.MODEL_INPUT_MODALITIES.getData(bracketNoise)
        )
        assertEquals(
            listOf(ModelAbility.TOOL),
            ModelRegistry.MODEL_ABILITIES.getData(bracketNoise)
        )

        // Explicit -thinking / -nothinking suffixes adjust reasoning ability.
        assertTrue(ModelAbility.REASONING in ModelRegistry.MODEL_ABILITIES.getData("[中转]deepseek-chat-thinking"))
        assertFalse(ModelAbility.REASONING in ModelRegistry.MODEL_ABILITIES.getData("[中转]claude-opus-4-6-nothinking"))

        // Every supported bracket wrapper style strips cleanly without ICU-incompatible regexes.
        listOf(
            "[tag]claude-opus-4-6",
            "(tag)claude-opus-4-6",
            "{tag}claude-opus-4-6",
            "【官转】claude-opus-4-6",
            "（渠道A）claude-opus-4-6",
            "「特惠」claude-opus-4-6",
            "『满血』claude-opus-4-6",
            "claude-opus-4-6（稳定版）",
            "[线路1]【官转】claude-opus-4-6-满血版",
        ).forEach { wrapped ->
            assertEquals(wrapped, "claude-opus-4-6", me.rerere.ai.registry.ModelIdNormalizer.stripRelayWrappers(wrapped))
        }
    }

    @Test
    fun testModelIdNormalizerRegexesAreAndroidIcuSafe() {
        // Android ART uses ICU regex, which rejects unescaped literal '}' or ']' outside character classes.
        val regexFields = me.rerere.ai.registry.ModelIdNormalizer::class.java.declaredFields
            .filter { it.type == Regex::class.java }
        regexFields.forEach { field ->
            field.isAccessible = true
            val pattern = (field.get(me.rerere.ai.registry.ModelIdNormalizer) as Regex).pattern
            assertFalse(
                "Regex ${field.name} contains unescaped '}' outside quantifier: $pattern",
                hasUnescapedClosingBraceOutsideQuantifier(pattern),
            )
            assertFalse(
                "Regex ${field.name} contains unescaped ']' outside character class: $pattern",
                hasUnescapedClosingBracketOutsideCharClass(pattern),
            )
        }
    }

    private fun hasUnescapedClosingBraceOutsideQuantifier(pattern: String): Boolean {
        var inCharClass = false
        var inQuantifier = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (!inCharClass && ch == '[') {
                inCharClass = true
            } else if (inCharClass && ch == ']') {
                inCharClass = false
            } else if (!inCharClass && ch == '{') {
                inQuantifier = true
            } else if (!inCharClass && ch == '}') {
                if (!inQuantifier) return true
                inQuantifier = false
            }
            i++
        }
        return false
    }

    private fun hasUnescapedClosingBracketOutsideCharClass(pattern: String): Boolean {
        var inCharClass = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (!inCharClass && ch == '[') {
                inCharClass = true
            } else if (ch == ']') {
                if (!inCharClass) return true
                inCharClass = false
            }
            i++
        }
        return false
    }
}
