package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ResolvedAiVoice
import me.rerere.tts.model.SpeechStyle
import me.rerere.tts.provider.TTSProviderSetting
import me.rerere.tts.provider.speechCapabilities

private data class SwitchableVoiceOption(
    val key: String,
    val provider: TTSProviderSetting,
    val usageNote: String,
)

private fun ttsProviderVendorLabel(provider: TTSProviderSetting): String = when (provider) {
    is TTSProviderSetting.OpenAI -> "OpenAI"
    is TTSProviderSetting.Gemini -> "Gemini"
    is TTSProviderSetting.MiniMax -> "MiniMax"
    is TTSProviderSetting.SystemTTS -> "System TTS"
    is TTSProviderSetting.Qwen -> "Qwen"
    is TTSProviderSetting.Groq -> "Groq"
    is TTSProviderSetting.XAI -> "xAI"
    is TTSProviderSetting.MiMo -> "MiMo"
    is TTSProviderSetting.ElevenLabs -> "ElevenLabs"
}

private fun ttsProviderMetaLabel(provider: TTSProviderSetting): String = when (provider) {
    is TTSProviderSetting.MiniMax -> "MiniMax / ${provider.model}"
    is TTSProviderSetting.ElevenLabs -> "ElevenLabs / ${provider.modelId}"
    is TTSProviderSetting.OpenAI -> "OpenAI / ${provider.model}"
    is TTSProviderSetting.Gemini -> "Gemini / ${provider.model}"
    is TTSProviderSetting.Qwen -> "Qwen / ${provider.model}"
    is TTSProviderSetting.Groq -> "Groq / ${provider.model}"
    is TTSProviderSetting.XAI -> "xAI"
    is TTSProviderSetting.MiMo -> "MiMo / ${provider.model}"
    is TTSProviderSetting.SystemTTS -> "System TTS"
}

private fun buildSwitchableVoiceOptions(voices: List<ResolvedAiVoice>): List<SwitchableVoiceOption> {
    val usedKeys = mutableSetOf<String>()
    val nextSuffix = mutableMapOf<String, Int>()
    return voices.map { voice ->
        val base = voice.provider.name.trim().ifBlank { ttsProviderVendorLabel(voice.provider) }
        var key = base
        var suffix = nextSuffix[base] ?: 2
        while (!usedKeys.add(key)) key = "$base #${suffix++}"
        nextSuffix[base] = suffix
        SwitchableVoiceOption(
            key = key,
            provider = voice.provider,
            usageNote = voice.usageNote.trim(),
        )
    }
}

private fun mergeMultiVoiceParameters(
    voiceOptions: List<SwitchableVoiceOption>,
    defaultProvider: TTSProviderSetting?,
): JsonObject {
    val candidates = buildList {
        voiceOptions.forEach { add(it.provider) }
        if (defaultProvider != null && voiceOptions.none { it.provider.id == defaultProvider.id }) {
            add(defaultProvider)
        }
    }
    val allCapParams = candidates.map { speechCapabilities(it).parameters }
    val merged = LinkedHashMap<String, JsonElement>()
    merged["text"] = buildJsonObject {
        put("type", "string")
        put("description", "要转为语音的口语文本，按所选声线对应供应商支持的语法编写。")
    }
    merged["voice"] = buildJsonObject {
        put("type", "string")
        put("enum", buildJsonArray { voiceOptions.forEach { add(it.key) } })
        put("description", "可选，为本条语音临时指定声线名称（仅对本条语音生效，不改全局默认；省略则使用默认声线）。")
    }

    // Merge optional style parameters across candidate providers; execution still validates strictly against the chosen provider.
    val styleKeys = linkedSetOf("emotion", "speed", "pitch", "volume", "stability", "similarity_boost")
    for (paramName in styleKeys) {
        val defs = allCapParams.mapNotNull { it[paramName]?.jsonObject }
        if (defs.isEmpty()) continue
        merged[paramName] = when (paramName) {
            "emotion" -> {
                val allowed = LinkedHashSet<String>()
                defs.forEach { def ->
                    def["enum"]?.jsonArray?.forEach { elem ->
                        elem.jsonPrimitive.contentOrNull?.let(allowed::add)
                    }
                }
                buildJsonObject {
                    put("type", "string")
                    if (allowed.isNotEmpty()) {
                        put("enum", buildJsonArray { allowed.forEach { add(it) } })
                    }
                    put("description", "仅 MiniMax 声线支持的情绪控制。")
                }
            }
            "stability" -> {
                val allEnumOnly = defs.all { it["enum"] is JsonArray }
                if (allEnumOnly && defs.size == 1) {
                    defs.first()
                } else if (allEnumOnly) {
                    val values = LinkedHashSet<JsonElement>()
                    defs.forEach { def -> def["enum"]?.jsonArray?.forEach(values::add) }
                    buildJsonObject {
                        put("type", "number")
                        put("enum", JsonArray(values.toList()))
                        put("description", "仅 ElevenLabs 声线支持。")
                    }
                } else {
                    buildJsonObject {
                        put("type", "number")
                        put("minimum", 0.0)
                        put("maximum", 1.0)
                        put("description", "仅 ElevenLabs 声线支持（eleven_v3 仅支持 0、0.5、1）。")
                    }
                }
            }
            else -> defs.first()
        }
    }
    return JsonObject(merged)
}

/** Build anew for each chat request. Execution checks the same snapshot before any paid work. */
internal fun speechMessageTool(
    selectedProvider: () -> TTSProviderSetting?,
    generate: suspend (TTSProviderSetting, String, SpeechStyle) -> List<UIMessagePart.Audio>,
): Tool = speechMessageTool(
    selectedProvider = selectedProvider,
    switchableVoices = { emptyList() },
    generate = generate,
)

/** Build anew for each chat request. Execution checks the same snapshot before any paid work. */
internal fun speechMessageTool(
    selectedProvider: () -> TTSProviderSetting?,
    switchableVoices: () -> List<ResolvedAiVoice>,
    generate: suspend (TTSProviderSetting, String, SpeechStyle) -> List<UIMessagePart.Audio>,
): Tool {
    val provider = selectedProvider()
    val voiceOptions = buildSwitchableVoiceOptions(switchableVoices())

    // Switch OFF or no checked voices: keep exact existing schema & description (0 extra tokens).
    if (voiceOptions.isEmpty()) {
        val capabilities = speechCapabilities(provider)
        return Tool(
            name = "text_to_speech",
            description = "生成并发送一条语音消息，生成可能计费。音频保存后等待用户点击播放，不自动播放；重播使用已保存音频，无需再次调用本工具。" +
                "只使用以下当前模型能力，忽略历史消息里其他提供商的示例。" + capabilities.description,
            parameters = { InputSchema.Obj(capabilities.parameters, required = listOf("text")) },
            execute = { arguments ->
                try {
                    check(provider != null) { "未选择语音提供商，请先配置。" }
                    check(selectedProvider() == provider) { "语音提供商或配置已切换，请依据新工具参数重新发送；本次未请求语音服务。" }
                    val args = arguments.jsonObject
                    val style = speechToolStyle(args, capabilities.parameters)
                    val text = (args["text"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                        ?.takeIf { it.isNotBlank() } ?: error("text 必须是非空文字")
                    val clips = generate(provider, text, style)
                    check(clips.isNotEmpty()) { "语音服务未返回音频" }
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("success", true); put("saved", true); put("autoplay", false)
                        put("message", "语音已保存，等待用户点击播放。重播无需重新调用此工具。")
                    }.toString())) + clips
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("success", false)
                        put("error", e.message ?: "语音生成或保存失败")
                        put("message", "未自动重试。若请求已发出，服务商可能已计费，请勿为播放反复调用工具。")
                    }.toString())) + ((e as? SavedSpeechFailure)?.saved ?: emptyList())
                }
            },
        )
    }

    // Switch ON with >= 1 checked voice: dynamically expose checked voices, per-voice notes, and deduplicated vendor syntax.
    val description = buildString {
        append("生成并发送一条语音消息，生成可能计费。音频保存后等待用户点击播放，不自动播放；重播使用已保存音频，无需再次调用本工具。")
        append("可根据对话内容、语言与情境，通过 voice 参数从以下可用声线中临时择声（仅对本条语音生效，不改全局默认；省略则使用默认声线）：")
        voiceOptions.forEach { option ->
            append("\n- ").append(option.key)
            append("（").append(ttsProviderMetaLabel(option.provider))
            if (provider != null && option.provider.id == provider.id) {
                append("，默认")
            }
            append("）")
            if (option.usageNote.isNotBlank()) {
                append("：").append(option.usageNote)
            }
        }
        val syntaxCandidates = buildList {
            voiceOptions.forEach { add(it.key to it.provider) }
            if (provider != null && voiceOptions.none { it.provider.id == provider.id }) {
                val defaultLabel = provider.name.trim().ifBlank { ttsProviderVendorLabel(provider) }
                add("默认声线：$defaultLabel" to provider)
            }
        }
        val groupedCapabilities = LinkedHashMap<String, MutableList<String>>()
        syntaxCandidates.forEach { (label, candProvider) ->
            val capDesc = speechCapabilities(candProvider).description
            groupedCapabilities.getOrPut(capDesc) { mutableListOf() }.add(label)
        }
        append("\n各声线支持的语法与参数（严格只使用所选声线对应的语法和参数，忽略历史消息里其他供应商的示例）：")
        groupedCapabilities.forEach { (capDesc, labels) ->
            append("\n[").append(labels.joinToString("、")).append("] ").append(capDesc)
        }
    }
    val parametersSchema = mergeMultiVoiceParameters(voiceOptions, provider)

    return Tool(
        name = "text_to_speech",
        description = description,
        parameters = { InputSchema.Obj(parametersSchema, required = listOf("text")) },
        execute = { arguments ->
            try {
                val args = arguments.jsonObject
                val rawVoiceElem = args["voice"]
                val requestedVoice: String? = when (rawVoiceElem) {
                    null -> null
                    is JsonPrimitive -> {
                        if (!rawVoiceElem.isString) error("voice 必须是字符串")
                        rawVoiceElem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    }
                    else -> error("voice 参数类型错误")
                }

                val targetProvider: TTSProviderSetting = if (requestedVoice == null) {
                    check(provider != null) { "未选择语音提供商，请先配置。" }
                    check(selectedProvider() == provider) { "语音提供商或配置已切换，请依据新工具参数重新发送；本次未请求语音服务。" }
                    provider
                } else {
                    val matched = voiceOptions.firstOrNull { it.key == requestedVoice }
                        ?: voiceOptions.firstOrNull { it.provider.id.toString() == requestedVoice }
                        ?: error("未找到允许使用的声线「$requestedVoice」，请从当前可用声线中选择；本次未请求语音服务。")
                    val liveVoices = switchableVoices()
                    check(liveVoices.any { it.provider == matched.provider }) {
                        "声线配置或开关已变更，请依据新工具参数重新发送；本次未请求语音服务。"
                    }
                    matched.provider
                }

                val targetCapabilities = speechCapabilities(targetProvider)
                val styleArgs = JsonObject(args.filterKeys { it != "voice" })
                val style = speechToolStyle(styleArgs, targetCapabilities.parameters)
                val text = (args["text"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: error("text 必须是非空文字")
                val clips = generate(targetProvider, text, style)
                check(clips.isNotEmpty()) { "语音服务未返回音频" }
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", true); put("saved", true); put("autoplay", false)
                    put("voice", targetProvider.name.trim().ifBlank { ttsProviderVendorLabel(targetProvider) })
                    put("message", "语音已保存，等待用户点击播放。重播无需重新调用此工具。")
                }.toString())) + clips
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("success", false)
                    put("error", e.message ?: "语音生成或保存失败")
                    put("message", "未自动重试。若请求已发出，服务商可能已计费，请勿为播放反复调用工具。")
                }.toString())) + ((e as? SavedSpeechFailure)?.saved ?: emptyList())
            }
        },
    )
}

internal fun speechToolStyle(args: JsonObject, schema: JsonObject): SpeechStyle {
    require(args.keys.all { it in schema }) { "当前模型不支持参数：${(args.keys - schema.keys).joinToString()}；本次未请求语音服务。" }
    for ((name, value) in args) {
        if (name == "text") continue
        val rule = schema.getValue(name).jsonObject
        val primitive = value as? JsonPrimitive ?: error("$name 参数类型错误")
        rule["enum"]?.jsonArray?.let { allowed ->
            require(allowed.any { it == value || (!primitive.isString && it.jsonPrimitive.doubleOrNull == primitive.doubleOrNull) }) {
                "$name 参数不在当前模型支持范围内"
            }
        }
        if (rule["type"]?.jsonPrimitive?.content != "string") {
            val number = primitive.takeIf { !it.isString }?.doubleOrNull?.takeIf(Double::isFinite)
                ?: error("$name 必须是数字")
            rule["minimum"]?.jsonPrimitive?.doubleOrNull?.let { require(number >= it) { "$name 小于允许范围" } }
            rule["maximum"]?.jsonPrimitive?.doubleOrNull?.let { require(number <= it) { "$name 大于允许范围" } }
            if (rule["type"]?.jsonPrimitive?.content == "integer") require(primitive.intOrNull != null) { "$name 必须是整数" }
        }
    }
    fun number(name: String) = (args[name] as? JsonPrimitive)?.doubleOrNull?.toFloat()
    return SpeechStyle(
        emotion = (args["emotion"] as? JsonPrimitive)?.contentOrNull,
        speed = number("speed"), pitch = (args["pitch"] as? JsonPrimitive)?.intOrNull,
        volume = number("volume"), stability = number("stability"), similarityBoost = number("similarity_boost"),
    )
}
