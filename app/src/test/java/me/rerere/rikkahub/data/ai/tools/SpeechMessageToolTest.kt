package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.AiVoiceSwitchEntry
import me.rerere.rikkahub.data.datastore.AiVoiceSwitchSetting
import me.rerere.rikkahub.data.datastore.ResolvedAiVoice
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getEnabledAiSwitchVoices
import me.rerere.tts.model.SpeechStyle
import me.rerere.tts.provider.TTSProviderSetting
import org.junit.Assert.*
import org.junit.Test

class SpeechMessageToolTest {
    @Test fun `every offered name selects exactly one voice even with numbered names`() = runBlocking {
        val providers = listOf("A", "A", "A #2", "A #2").mapIndexed { i, name ->
            TTSProviderSetting.ElevenLabs(name = name, modelId = "eleven_v4", voiceId = "voice-$i")
        }
        val spoken = mutableListOf<TTSProviderSetting>()
        val tool = speechMessageTool(
            selectedProvider = { providers.first() },
            switchableVoices = { providers.map { ResolvedAiVoice(it, "") } },
            generate = { selected, _, _ ->
                spoken += selected
                listOf(UIMessagePart.Audio("file:///synthetic.mp3"))
            },
        )
        val names = (tool.parameters() as InputSchema.Obj).properties.getValue("voice").jsonObject
            .getValue("enum").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(providers.size, names.distinct().size)
        for (name in names) tool.execute(Json.parseToJsonElement("""{"voice":"$name","text":"[whispers]hi"}"""))
        assertEquals(providers, spoken)
    }

    @Test fun `tool refreshes capabilities and refuses an in-flight provider switch before spending`() = runBlocking {
        var provider: TTSProviderSetting = TTSProviderSetting.MiniMax()
        var calls = 0
        val generate: suspend (TTSProviderSetting, String, SpeechStyle) -> List<UIMessagePart.Audio> = { _, _, _ -> calls++; listOf(UIMessagePart.Audio("file:///saved.mp3")) }
        val old = speechMessageTool({ provider }, generate)
        assertTrue((old.parameters() as InputSchema.Obj).properties.containsKey("emotion"))
        provider = TTSProviderSetting.ElevenLabs(modelId = "eleven_v4")
        val rejected = old.execute(Json.parseToJsonElement("""{"text":"hello"}"""))
        assertEquals(0, calls)
        assertTrue((rejected.first() as UIMessagePart.Text).text.contains("已切换"))
        val fresh = speechMessageTool({ provider }, generate)
        assertEquals(setOf("text", "stability", "similarity_boost"), (fresh.parameters() as InputSchema.Obj).properties.keys)
        val result = fresh.execute(Json.parseToJsonElement("""{"text":"[whispers]hello","stability":0.4}"""))
        assertEquals(1, calls)
        assertTrue((result.first() as UIMessagePart.Text).text.contains("\"autoplay\":false"))
        assertEquals("file:///saved.mp3", (result.last() as UIMessagePart.Audio).url)
    }

    @Test fun `legacy or invalid fields are rejected without a model call`() = runBlocking {
        val provider = TTSProviderSetting.ElevenLabs(modelId = "eleven_v4")
        var calls = 0
        val tool = speechMessageTool({ provider }) { _, _, _ -> calls++; emptyList() }
        for (json in listOf("""{"text":"hi","emotion":"happy"}""", """{"text":"hi","speed":0.8}""",
            """{"text":"hi","stability":2}""", """{"text":"hi","stability":"0.5"}""", """{"text":""}""")) {
            assertTrue((tool.execute(Json.parseToJsonElement(json)).first() as UIMessagePart.Text).text.contains("\"success\":false"))
        }
        assertEquals(0, calls)
    }

    @Test fun `optional eleven settings reach synthesis and failures are not automatically retried`() = runBlocking {
        val provider = TTSProviderSetting.ElevenLabs(modelId = "eleven_v4")
        var calls = 0
        val tool = speechMessageTool({ provider }) { _, text, style ->
            calls++; assertEquals("[whispers]hi", text)
            assertEquals(SpeechStyle(stability = .4f, similarityBoost = .7f), style)
            error("synthetic network failure")
        }
        val result = tool.execute(Json.parseToJsonElement("""{"text":"[whispers]hi","stability":0.4,"similarity_boost":0.7}"""))
        assertEquals(1, calls)
        assertTrue((result.first() as UIMessagePart.Text).text.contains("未自动重试"))
    }

    @Test fun `switch off preserves zero extra parameters and preserves saved selections when re-enabled`() {
        val cn = TTSProviderSetting.ElevenLabs(name = "小熊说中文", modelId = "eleven_v4")
        val en = TTSProviderSetting.ElevenLabs(name = "小熊说英语", modelId = "eleven_v4")
        val savedVoices = listOf(
            AiVoiceSwitchEntry(providerId = cn.id, enabled = true, usageNote = "普通话自然，日常聊天"),
            AiVoiceSwitchEntry(providerId = en.id, enabled = true, usageNote = "英语自然，低沉性感"),
        )
        val settingsOff = Settings(
            ttsProviders = listOf(cn, en),
            selectedTTSProviderId = cn.id,
            aiVoiceSwitchSetting = AiVoiceSwitchSetting(enabled = false, voices = savedVoices),
        )
        assertTrue(settingsOff.getEnabledAiSwitchVoices().isEmpty())
        val toolOff = speechMessageTool(
            selectedProvider = { cn },
            generate = { _, _, _ -> emptyList() },
            switchableVoices = { settingsOff.getEnabledAiSwitchVoices() },
        )
        val propsOff = (toolOff.parameters() as InputSchema.Obj).properties
        assertFalse(propsOff.containsKey("voice"))
        assertEquals(setOf("text", "stability", "similarity_boost"), propsOff.keys)

        // Turning back ON restores both checked voices & their notes without re-selecting.
        val settingsOn = settingsOff.copy(aiVoiceSwitchSetting = settingsOff.aiVoiceSwitchSetting.copy(enabled = true))
        val resolved = settingsOn.getEnabledAiSwitchVoices()
        assertEquals(2, resolved.size)
        assertEquals("普通话自然，日常聊天", resolved[0].usageNote)
        assertEquals("英语自然，低沉性感", resolved[1].usageNote)
    }

    @Test fun `multi-provider voice switch exposes notes and syntax, overrides per-message only, and validates target syntax`() = runBlocking {
        val cnEleven = TTSProviderSetting.ElevenLabs(name = "小熊说中文", modelId = "eleven_v4", voiceId = "v-cn")
        val enEleven = TTSProviderSetting.ElevenLabs(name = "小熊说英语", modelId = "eleven_v4", voiceId = "v-en")
        val nanzhiMiniMax = TTSProviderSetting.MiniMax(name = "南枳", model = "speech-2.8-hd", voiceId = "mm-1")
        var defaultProvider: TTSProviderSetting = cnEleven
        var switchable = listOf(
            ResolvedAiVoice(cnEleven, "普通话自然，日常聊天"),
            ResolvedAiVoice(enEleven, "英语自然，低沉性感"),
            ResolvedAiVoice(nanzhiMiniMax, "已退休老干部"),
        )
        val usedProviders = mutableListOf<TTSProviderSetting>()
        val tool = speechMessageTool(
            selectedProvider = { defaultProvider },
            generate = { prov, _, _ ->
                usedProviders += prov
                listOf(UIMessagePart.Audio("file:///voice_${prov.name}.mp3"))
            },
            switchableVoices = { switchable },
        )

        val props = (tool.parameters() as InputSchema.Obj).properties
        assertTrue(props.containsKey("voice"))
        assertTrue(props.containsKey("stability"))
        assertTrue(props.containsKey("emotion"))
        val voiceEnum = props.getValue("voice").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("小熊说中文", "小熊说英语", "南枳"), voiceEnum)
        assertTrue(tool.description.contains("普通话自然，日常聊天"))
        assertTrue(tool.description.contains("英语自然，低沉性感"))
        assertTrue(tool.description.contains("已退休老干部"))
        // ElevenLabs syntax deduplicated across both ElevenLabs voices, and MiniMax syntax included for 南枳.
        assertTrue(tool.description.contains("[小熊说中文、小熊说英语]"))
        assertTrue(tool.description.contains("[南枳]"))

        // 1) Explicit switch to MiniMax voice works without mutating global default.
        val r1 = tool.execute(Json.parseToJsonElement("""{"text":"你好啊","voice":"南枳","emotion":"calm"}"""))
        assertTrue((r1.first() as UIMessagePart.Text).text.contains("\"success\":true"))
        assertEquals(nanzhiMiniMax, usedProviders.last())
        assertEquals(cnEleven, defaultProvider)

        // 2) Omitting voice uses default provider.
        val r2 = tool.execute(Json.parseToJsonElement("""{"text":"[whispers]晚安","stability":0.4}"""))
        assertTrue((r2.first() as UIMessagePart.Text).text.contains("\"success\":true"))
        assertEquals(cnEleven, usedProviders.last())

        // 3) Cross-vendor wrong parameter (MiniMax emotion passed to ElevenLabs voice) rejected BEFORE paid call.
        val countBefore = usedProviders.size
        val r3 = tool.execute(Json.parseToJsonElement("""{"text":"hello","voice":"小熊说英语","emotion":"happy"}"""))
        assertTrue((r3.first() as UIMessagePart.Text).text.contains("\"success\":false"))
        assertEquals(countBefore, usedProviders.size)

        // 4) Unchecked/unknown voice rejected BEFORE paid call.
        val r4 = tool.execute(Json.parseToJsonElement("""{"text":"hello","voice":"不存在的声线"}"""))
        assertTrue((r4.first() as UIMessagePart.Text).text.contains("\"success\":false"))
        assertEquals(countBefore, usedProviders.size)

        // 5) Turning off voice switching mid-turn rejects stale tool execution before spending.
        switchable = emptyList()
        val r5 = tool.execute(Json.parseToJsonElement("""{"text":"hello","voice":"小熊说英语"}"""))
        assertTrue((r5.first() as UIMessagePart.Text).text.contains("\"success\":false"))
        assertEquals(countBefore, usedProviders.size)
    }
}
