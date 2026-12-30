package me.rerere.rikkahub.ui.components.ai

import android.app.Application
import android.net.Uri
import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.supportsDirectGif
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.filterAttachments
import me.rerere.rikkahub.data.interaction.reactionSegments
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.components.message.singleDisplayedToolImage
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.pages.chat.flattenExportMessages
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
    fun literalStickerLabelsStayEditableAndVisibleInReactionsAndExports() {
        val input = ChatInputState()
        val image = UIMessagePart.Image("file:///tmp/cat.gif")
        val question = "[表情包]这个标签怎么用？"
        val cases = listOf(
            UIMessage.user(question),
            UIMessage.user("示例\r\n[表情包]cat\r\n结束"),
            UIMessage.user("").copy(parts = listOf(image, UIMessagePart.Text(question))),
            UIMessage.user("").copy(parts = listOf(image, UIMessagePart.Text("[表情包]cat\n说明"))),
            UIMessage.assistant("").copy(parts = listOf(image, UIMessagePart.Text("[表情包]cat"))),
        )
        try {
            for (message in cases) {
                val body = (message.parts.last() as UIMessagePart.Text).text
                input.setContents(message.parts, message.role)
                assertEquals(body, input.textContent.text.toString())
                assertEquals(message.parts, input.getContents())
                assertEquals(listOf(body), reactionSegments(message, Assistant()))
                assertEquals(body, flattenExportMessages(listOf(message), false).last().text)
            }
        } finally { input.releaseDraft() }
    }

    @Test
    fun editingLegacyStickerRemovesItsCaptionAndLeavesOtherTextInPlace() {
        val input = ChatInputState()
        val caption = UIMessagePart.Text("[表情包]cat")
        val body = UIMessagePart.Text("[表情包]怎么用？")
        val image = UIMessagePart.Image("file:///tmp/cat.gif")
        val managed = UIMessagePart.Image("file:///data/files/upload/c14ba9a6-f510-447a-929c-e03547e65fc7.png")
        try {
            input.setContents(listOf(image, caption))
            assertEquals(1, input.messageContent.size)
            input.removeMessagePart(0)
            assertTrue(input.isEmpty())
            input.addOriginalSticker(Uri.parse(image.url), "dog")
            assertEquals("[表情包]dog", input.getContents().filterIsInstance<UIMessagePart.Text>().single().text)

            val original = listOf(body, managed, caption)
            input.setContents(original)
            input.removeMessagePart(0)
            assertEquals(listOf(body), input.getContents())
            assertEquals(3, original.size)
        } finally { input.releaseDraft() }
    }

    @Test
    fun rewrittenStickerCaptionRemainsBoundDuringHistoryEditing() {
        val input = ChatInputState()
        try {
            input.setMessageText("正文")
            input.addOriginalSticker(Uri.parse("file:///tmp/cat.gif"), "cat")
            val original = input.getContents()
            // User regexes rewrite text before the service saves a message, preserving its metadata.
            val caption = (original.last() as UIMessagePart.Text).copy(text = "猫咪")
            val saved = UIMessage.user("").copy(parts = original.dropLast(1) + caption)
            assertEquals(listOf("正文"), reactionSegments(saved, Assistant()))
            input.setContents(saved.parts)
            assertEquals(original, input.getContents())
            input.removeMessagePart(0)
            assertEquals(listOf(UIMessagePart.Text("正文")), input.getContents())
        } finally { input.releaseDraft() }
    }

    @Test
    fun deletingMultipleFilesAlsoRemovesOnlyTheirUserStickerCaptions() {
        val current = UIMessagePart.Image("file:///tmp/cat.gif").withStickerName("cat").expandSticker()
        val rewritten = current.dropLast(1) + (current.last() as UIMessagePart.Text).copy(text = "猫咪")
        val legacy = listOf(UIMessagePart.Image("file:///tmp/dog.gif"), UIMessagePart.Text("[表情包]dog"))
        val keep = UIMessagePart.Image("file:///tmp/keep.gif").withStickerName("keep").expandSticker()
        val legacyJpeg = listOf(
            UIMessagePart.Image("file:///tmp/upload/11111111-2222-3333-4444-555555555555.jpeg"),
            UIMessagePart.Text("[表情包]老图"),
        )
        assertEquals(1, legacyJpeg.collapseOriginalStickers(me.rerere.ai.core.MessageRole.USER).size)
        val ordinary = UIMessagePart.Text("[表情包]这个标签怎么用？")
        val user = UIMessage.user("").copy(
            parts = rewritten + legacy + UIMessagePart.Image("file:///tmp/photo.jpg") + ordinary + keep,
        )
        val assistant = UIMessage.assistant("").copy(parts = legacy)
        val messages = listOf(user, assistant)
        val cleaned = filterAttachments(messages) { it == keep.first() }
        assertEquals(listOf(ordinary) + keep, cleaned.first().parts)
        assertEquals(listOf(legacy.last()), cleaned.last().parts)
        assertEquals(8, user.parts.size)
    }

    @Test
    fun serializedStickerPairsStayDistinctWhenImageUrlsRepeat() {
        val input = ChatInputState()
        val uri = Uri.parse("file:///tmp/same.gif")
        val body = UIMessagePart.Text("[表情包]这行是正文")
        try {
            input.setMessageText(body.text)
            input.addOriginalSticker(uri, "first")
            input.addOriginalSticker(uri, "second")
            input.addImages(listOf(uri))
            val sent = UIMessage.user("").copy(parts = input.getContents())
            val saved = Json.decodeFromString<UIMessage>(Json.encodeToString(sent))
            assertEquals(listOf(body), saved.visibleTextParts())
            assertEquals(listOf(body.text), reactionSegments(saved, Assistant()))
            assertEquals(listOf(body.text), flattenExportMessages(listOf(saved), false)
                .drop(1).map { it.text }.filter(String::isNotEmpty).toList())
            input.setContents(saved.parts)
            assertEquals(3, input.messageContent.size)
            assertEquals(saved.parts, input.getContents())
            val removed = input.messageContent.first()
            input.removeMessagePart(0)
            assertFalse(input.shouldDeleteFileOnRemove(removed))
            assertEquals(listOf(body) + saved.parts.drop(3), input.getContents())
            input.removeMessagePart(0)
            assertEquals(listOf(body, UIMessagePart.Image(uri.toString())), input.getContents())
        } finally { input.releaseDraft() }
    }

    @Test
    fun urlStickerMarkdownFormatAndParserMatchLegacyFormat() {
        val url = "https://damiomjhwyugvibakfqo.supabase.co/storage/v1/object/public/stickers/1790259312478_7bv7sn.jpg"
        val md = requireNotNull(buildStickerMarkdown("给我摸一下下", url))
        assertEquals("![给我摸一下下]($url)", md)
        assertEquals("给我摸一下下" to url, parseStandaloneStickerMarkdown(md))
        val legacy = "https://example.invalid/cat(1).gif"
        assertEquals("cat" to legacy, parseStandaloneStickerMarkdown("![cat]($legacy)"))
        assertNull(parseStandaloneStickerMarkdown("hello world"))
    }

    @Test
    fun urlStickerEncodesParenthesesWithoutDoubleEscapingAndRejectsUnrenderableSources() {
        val input = ChatInputState()
        val url = "https://example.invalid/cat(1) x.gif?q=%2B&n=(2)#p"
        val encoded = "https://example.invalid/cat%281%29%20x.gif?q=%2B&n=%282%29#p"
        try {
            assertTrue(input.addUrlSticker("猫\n猫", url))
            val markdown = (input.messageContent.single() as UIMessagePart.Text).text
            assertEquals("猫 猫" to encoded, parseStandaloneStickerMarkdown(markdown))
            input.setContents(input.getContents())
            assertEquals(1, input.messageContent.size)
            input.removeMessagePart(0)
            assertTrue(input.isEmpty())
            for (bad in listOf("file:///tmp/cat.gif", "content://cat", "data:image/png;base64,x", "https://")) {
                assertFalse(input.addUrlSticker("cat", bad))
                assertTrue(input.isEmpty())
            }
            assertNull(parseStandaloneStickerMarkdown("![a](https://a.com)![b](https://b.com)"))
        } finally { input.releaseDraft() }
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
        assertEquals("file:///tmp/bunny.gif", (parts[1] as UIMessagePart.Image).url)
        assertEquals("[表情包]一起摇兔兔", (parts[2] as UIMessagePart.Text).text)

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
