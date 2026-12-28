package me.rerere.rikkahub.ui.components.ai

import android.app.Application
import android.net.Uri
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.supportsDirectGif
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.message.singleDisplayedToolImage
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.utils.computeAIIconByName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class StickerAndGifBehaviorTest {
    @Test
    fun hiddenStickerTextStripsCleanlyWithoutTouchingOrdinaryText() {
        assertEquals("[表情包]给我摸一下下", buildHiddenStickerText("给我摸一下下"))
        assertEquals("", stripHiddenStickerTextForDisplay("[表情包]给我摸一下下"))
        assertEquals("摸摸头", stripHiddenStickerTextForDisplay("摸摸头\n[表情包]给我摸一下下"))
        assertTrue(isHiddenStickerTextPart(UIMessagePart.Text("[表情包]给我摸一下下")))
        assertFalse(isHiddenStickerTextPart(UIMessagePart.Text("你好呀")))
    }

    @Test
    fun urlStickerMarkdownFormatAndParserMatchLegacyFormat() {
        val url = "https://damiomjhwyugvibakfqo.supabase.co/storage/v1/object/public/stickers/1790259312478_7bv7sn.jpg"
        val md = buildStickerMarkdown("给我摸一下下", url)
        assertEquals("![给我摸一下下]($url)", md)
        assertEquals("给我摸一下下" to url, parseStandaloneStickerMarkdown(md))
        assertNull(parseStandaloneStickerMarkdown("hello world"))
    }

    @Test
    fun chatInputStateStagesOriginalAndUrlStickersWithText() {
        val state = ChatInputState()
        state.setMessageText("一起摇")
        val uri = Uri.parse("file:///tmp/bunny.gif")
        state.addOriginalSticker(uri, "一起摇兔兔")
        assertEquals("一起摇兔兔", state.stickerDisplayNameFor(uri.toString()))

        val parts = state.getContents()
        assertEquals(3, parts.size)
        assertEquals(UIMessagePart.Text("一起摇"), parts[0])
        assertEquals(UIMessagePart.Image("file:///tmp/bunny.gif"), parts[1])
        assertEquals(UIMessagePart.Text("[表情包]一起摇兔兔"), parts[2])

        // Removing the staged image must also remove its hidden annotation.
        state.removeMessagePart(0)
        assertNull(state.stickerDisplayNameFor(uri.toString()))
        assertEquals(listOf(UIMessagePart.Text("一起摇")), state.getContents())

        // URL mode compose with text.
        val url = "https://example.com/stickers/cat.jpg"
        state.addUrlSticker("猫猫", url)
        val urlParts = state.getContents()
        assertEquals(listOf(UIMessagePart.Text("一起摇"), UIMessagePart.Text("![猫猫]($url)")), urlParts)
    }

    @Test
    fun supportsDirectGifRoutesNativeAnimatedModelsDirectlyAndFallsBackOthersToContactSheet() {
        val openAi = ProviderSetting.OpenAI()
        val google = ProviderSetting.Google()
        val claude = ProviderSetting.Claude()

        assertTrue(Model(modelId = "qwen3-vl-plus").supportsDirectGif(openAi))
        assertTrue(Model(modelId = "[中转]qwen-3.5-plus").supportsDirectGif(openAi))
        assertTrue(Model(modelId = "kimi-k2.5").supportsDirectGif(openAi))
        assertTrue(Model(modelId = "doubao-1.6-vision").supportsDirectGif(openAi))

        // Gemini, Claude, GPT, and DeepSeek fall back to multi-frame contact sheet.
        assertFalse(Model(modelId = "gemini-2.5-pro").supportsDirectGif(google))
        assertFalse(Model(modelId = "gemini-2.5-pro").supportsDirectGif(openAi))
        assertFalse(Model(modelId = "[kiro自营-个人号-量c]claude-opus-4-6-thinking").supportsDirectGif(claude))
        assertFalse(Model(modelId = "gpt-5.4").supportsDirectGif(openAi))
        assertFalse(Model(modelId = "deepseek-v4.1-flash-1214").supportsDirectGif(openAi))
    }

    @Test
    fun relayPrefixDoesNotHijackAIIconDetection() {
        assertEquals("claude-color.svg", computeAIIconByName("[kiro自营-个人号-量c]claude-opus-4-6-thinking"))
        assertEquals("claude-color.svg", computeAIIconByName("[o1线路]claude-sonnet-4-6"))
    }

    @Test
    fun viewStickerIsExcludedFromStandaloneToolImageWhileSendStickerStillDisplays() {
        val sendTool = UIMessagePart.Tool(
            toolCallId = "1",
            toolName = "plg_0123456789abcdef_send_sticker",
            input = "{}",
            output = listOf(UIMessagePart.Image("file:///tmp/a.gif")),
        )
        val viewTool = UIMessagePart.Tool(
            toolCallId = "2",
            toolName = "plg_0123456789abcdef_view_sticker",
            input = "{}",
            output = listOf(UIMessagePart.Image("file:///tmp/b.gif")),
        )
        assertEquals("file:///tmp/a.gif", sendTool.singleDisplayedToolImage()?.url)
        assertNull(viewTool.singleDisplayedToolImage())
    }
}
