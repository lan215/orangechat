package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.assistant.GroupPromptDialog
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.GroupContextLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConversationSettingsDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun continuePillKeepsATappableAreaAndDispatchesOneClick() {
        var calls = 0
        compose.setContent { MaterialTheme { GroupContinuePill { calls++ } } }
        assertEquals(226, groupPillLeft(400, 100))
        assertEquals(20, groupPillLeft(140, 120))
        assertEquals(0, groupPillLeft(95, 95))
        val node = compose.onNodeWithText("让他们聊").assertHeightIsEqualTo(48.dp)
        val pill = node.fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val expected = groupPillLeft(root.width.toInt(), pill.width.toInt())
        assertEquals(expected.toFloat(), pill.left, 1.5f)
        node.performClick()
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun resettingContinuationLeavesCommonDraftUntouched() {
        val group = Assistant(systemPrompt = "原场景", groupContinuationPrompt = "只聊星星")
        var saved: Assistant? = null
        compose.setContent { MaterialTheme { GroupPromptDialog(group, {}, { saved = it }) } }
        compose.onNodeWithText("共同场景与规则（可选）").performTextReplacement("新场景")
        compose.onNodeWithText("续聊提示词").performClick()
        compose.onNodeWithText("恢复默认").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals("新场景", saved?.systemPrompt)
            assertEquals("", saved?.groupContinuationPrompt)
        }
    }

    @Test fun groupOnlyOffersThreeCapsAndValidatesInput() {
        val chat = Conversation(assistantId = Assistant().id, messageNodes = emptyList())
        var saved: GroupContextLimits? = null
        compose.setContent { MaterialTheme { GroupLimitsDialog(chat, { saved = it }, {}) } }
        compose.onNodeWithText("温度，留空使用接口默认").assertDoesNotExist()
        compose.onNodeWithText("流式输出").assertDoesNotExist()
        val messages = compose.onNodeWithText("最近消息（条）")
        messages.performScrollTo().performTextReplacement("-1")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        messages.performTextReplacement("30")
        compose.onNodeWithText("最近图片（张，含工具回图）").performScrollTo().performTextReplacement("3")
        compose.onNodeWithText("最近原音（条）").performScrollTo().performTextReplacement("1")
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(GroupContextLimits(30, 3, 1), saved) }
    }

    @Test fun `invalid input blocks save and corrected value preserves opening assistant snapshot`() {
        val assistant = Assistant(name = "Role", temperature = 0.5f, systemPrompt = "Keep role")
        val chat = Conversation(assistantId = assistant.id, messageNodes = emptyList())
        var saved: Pair<Assistant, Assistant>? = null
        var dismissed = false
        compose.setContent { MaterialTheme {
            ConversationSettingsDialog(chat, assistant, { before, after -> saved = before to after }, {}, { dismissed = true })
        } }
        val temperature = compose.onNodeWithText("温度，留空使用接口默认")
        temperature.performScrollTo().performTextReplacement("NaN")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.runOnIdle { assertNull(saved); assertFalse(dismissed) }
        temperature.performScrollTo().performTextReplacement("0.8")
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(assistant, saved?.first)
            assertEquals(0.8f, saved?.second?.temperature)
            assertEquals("Keep role", saved?.second?.systemPrompt)
            assertTrue(dismissed)
        }
    }

    @Test fun `cancelling a changed draft leaves session untouched`() {
        val assistant = Assistant(temperature = 0.5f)
        val chat = Conversation(assistantId = assistant.id, messageNodes = emptyList())
        var saved = false
        var reset = false
        var dismissed = false
        compose.setContent { MaterialTheme {
            ConversationSettingsDialog(chat, assistant, { _, _ -> saved = true }, { reset = true }, { dismissed = true })
        } }
        compose.onNodeWithText("温度，留空使用接口默认").performScrollTo().performTextReplacement("1.2")
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertFalse(saved); assertFalse(reset); assertTrue(dismissed) }
    }

    @Test fun `reset requires explicit confirmation before restoring assistant defaults`() {
        val assistant = Assistant()
        val chat = Conversation(assistantId = assistant.id, messageNodes = emptyList())
        var saved = false
        var reset = false
        var dismissed = false
        compose.setContent { MaterialTheme {
            ConversationSettingsDialog(chat, assistant, { _, _ -> saved = true }, { reset = true }, { dismissed = true })
        } }
        compose.onNodeWithText("恢复助手默认").performScrollTo().performClick()
        compose.runOnIdle { assertFalse(reset); assertFalse(dismissed) }
        compose.onNodeWithText("恢复").performClick()
        compose.runOnIdle { assertTrue(reset); assertTrue(dismissed); assertFalse(saved) }
    }
}
