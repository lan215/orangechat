package me.rerere.rikkahub.ui.components.message

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.material3.Text
import me.rerere.ai.ui.GroupReceipt
import me.rerere.highlight.HighlightToken
import me.rerere.highlight.Highlighter
import me.rerere.highlight.LocalHighlighter
import org.mockito.Mockito
import me.rerere.rikkahub.service.GROUP_PAT
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.ui.components.ui.ChainOfThought
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalDisplaySettings
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.Navigator
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class ChatMessageToolsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun groupReceiptsUseOneQuietSummaryAndKeepImagesAndPatsSeparate() {
        // RouteActivity supplies this in the app. Render real JSON UI without starting the
        // Android-only QuickJS runtime inside the host JVM. Preserve the text verbatim.
        val highlighter = Mockito.mock(Highlighter::class.java, org.mockito.stubbing.Answer<Any?> { call ->
            if (call.method.name == "highlight") {
                arrayListOf<HighlightToken>(HighlightToken.Plain(call.arguments[0] as String))
            } else Mockito.RETURNS_DEFAULTS.answer(call)
        })
        val search = GroupReceipt("mcp", "action", "source_message_search", "ARG",
            listOf(UIMessagePart.Text("RESULT"), UIMessagePart.Image("hidden")), "done")
        val photo = GroupReceipt("gallery", "public", "查看照片", "{}", listOf(UIMessagePart.Image("shown")), "done")
        val pat = GroupReceipt(GROUP_PAT, "public", "拍一拍", "", listOf(UIMessagePart.Text("PAT")), "done")
        val denied = search.copy(action = "读取邮件", state = "denied", output = emptyList())
        compose.setContent {
            MaterialTheme {
                val settings = Settings.dummy()
                CompositionLocalProvider(LocalSettings provides settings,
                    LocalDisplaySettings provides settings.displaySetting,
                    LocalHighlighter provides highlighter,
                    LocalNavController provides Navigator(mutableListOf())) {
                    androidx.compose.foundation.layout.Column {
                        GroupToolRecords("A", listOf(search, pat, photo, denied)) { images, _ ->
                            images.forEach { Text(it.url) }
                        }
                    }
                }
            }
        }
        val summary = compose.onNodeWithText("A · 工具记录（3）")
        summary.assertIsDisplayed()
        compose.onNodeWithText("PAT").assertIsDisplayed()
        compose.onNodeWithText("shown").assertIsDisplayed()
        compose.onNodeWithText("hidden").assertDoesNotExist()
        compose.onNodeWithText("搜索历史消息").assertDoesNotExist()
        summary.performClick()
        compose.onNodeWithText("读取邮件 · 未执行").assertIsDisplayed()
        compose.onNodeWithText("source_message_search · 仅动作可见").assertDoesNotExist()
        compose.onNodeWithText("ARG").assertDoesNotExist()
        compose.onNodeWithText("RESULT").assertDoesNotExist()
        compose.onNodeWithText("hidden").assertDoesNotExist()
        compose.onNodeWithText("搜索历史消息").performClick()
        compose.onNodeWithText("ARG").assertExists()
        compose.onNodeWithText("source_message_search · 仅动作可见").assertIsDisplayed()
        compose.onNodeWithText("RESULT").assertExists()
        compose.onNodeWithText("hidden").assertExists()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("hidden").assertDoesNotExist()
        compose.onNodeWithText("RESULT").assertDoesNotExist()
        compose.onNodeWithText("查看照片").performClick()
        compose.onNodeWithText("查看照片 · 公开").assertExists()
        compose.onNodeWithText("json", useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("shown").assertCountEquals(1)
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("读取邮件 · 未执行").performClick()
        compose.onNodeWithText("未执行").assertExists()
        compose.onNodeWithText("关闭").performClick()
        summary.performClick()
        compose.onNodeWithText("hidden").assertDoesNotExist()
        compose.onNodeWithText("shown").assertIsDisplayed()
    }

    @Test fun groupPreviewDoesNotExposePrivateOrStructuredPayloads() {
        val record = GroupReceipt("mcp", "public", "查询记忆", "PRIVATE_ARGS",
            listOf(UIMessagePart.Text("第一行\n第二行")), "done")
        org.junit.Assert.assertEquals("第一行", record.rowPreview())
        for (mode in listOf("private", "action", "unknown")) {
            org.junit.Assert.assertNull(record.copy(visibility = mode).rowPreview())
        }
        org.junit.Assert.assertNull(record.copy(state = "started").rowPreview())
        org.junit.Assert.assertNull(record.copy(state = "denied").rowPreview())
        org.junit.Assert.assertNull(record.copy(source = GROUP_PAT).rowPreview())
        org.junit.Assert.assertEquals("一张照片", record.copy(
            output = listOf(UIMessagePart.Text("""{"title":"一张照片","id":12}"""))).rowPreview())
        org.junit.Assert.assertEquals("查看返回内容", record.copy(
            output = listOf(UIMessagePart.Text("""{"key":"value"}"""))).rowPreview())
    }

    @Test fun groupLongTextCanExpandAndCollapseWithoutHidingShortText() {
        val long = "工具记录正文".repeat(150) + "最后一行"
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column {
                    ReceiptText("短参数")
                    ReceiptText(long)
                }
            }
        }
        compose.onNodeWithText("短参数").assertIsDisplayed()
        compose.onNodeWithText(long).assertDoesNotExist()
        compose.onNodeWithText("展开全文").performClick()
        compose.onNodeWithText(long).assertExists()
        compose.onNodeWithText("收起全文").performClick()
        compose.onNodeWithText(long).assertDoesNotExist()
        compose.onNodeWithText("展开全文").assertIsDisplayed()
    }

    @Test fun speechPreviewShowsWordsBeforeTruncationWithoutChangingTheCall() {
        val input = """{"text":"[whispers][short pause]晚安呀[laughs]。"}"""
        val tool = UIMessagePart.Tool("speech", "text_to_speech", input, approvalState = ToolApprovalState.Pending)
        renderHistories(listOf(tool))
        compose.onNodeWithText("语音：晚安呀。").assertIsDisplayed()
        org.junit.Assert.assertEquals(input, tool.input)
    }

    @Test fun failedWorkspaceWritesDoNotShowFileDownloadChips() {
        val header = UIMessagePart.Text("腾讯云 · ubuntu@host:22").apply {
            metadata = kotlinx.serialization.json.buildJsonObject {
                put("machine", kotlinx.serialization.json.JsonPrimitive(text))
                put("workspace_id", kotlinx.serialization.json.JsonPrimitive("cloud"))
                put("workspace_root", kotlinx.serialization.json.JsonPrimitive("/srv/chat"))
            }
        }
        val calls = listOf("workspace_write_file", "workspace_edit_file", "workspace_transfer_file").map { name ->
            UIMessagePart.Tool(name, name,
                """{"path":"/srv/chat/failed.txt","destination_path":"/srv/chat/failed.txt"}""",
                listOf(header, UIMessagePart.Text("""{"ok":false,"isError":true,"error":"offline"}""")))
        }
        compose.setContent { MaterialTheme { EditedFilesList(calls, assistant = null) } }
        compose.onNodeWithText("failed.txt").assertDoesNotExist()
    }

    @Test fun remoteWorkspaceFailureIsVisibleInToolCard() {
        val error = "腾讯云 · ubuntu@host:22\nSSH offline; no local fallback"
        renderHistories(listOf(UIMessagePart.Tool("remote-failure", "workspace_shell", """{"workspace_id":"cloud","command":"python mail.py"}""",
            listOf(UIMessagePart.Text(kotlinx.serialization.json.buildJsonObject {
                put("error", kotlinx.serialization.json.JsonPrimitive(error))
            }.toString())))))
        compose.onNodeWithText(error).assertIsDisplayed()
    }

    @Test fun labeledWorkspaceFailureDisplaysMachineHeader() {
        val machine = "腾讯云 · ubuntu@host:22"
        val header = UIMessagePart.Text(machine).apply {
            metadata = kotlinx.serialization.json.buildJsonObject {
                put("machine", kotlinx.serialization.json.JsonPrimitive(machine))
            }
        }
        renderHistories(listOf(UIMessagePart.Tool("labeled-failure", "workspace_shell", "{}",
            listOf(header, UIMessagePart.Text("""{"ok":false,"error":"SSH offline"}""")))))
        compose.onNodeWithText(machine).assertIsDisplayed()
        compose.onNodeWithText("SSH offline").assertIsDisplayed()
    }

    // Exercise both recomposition and replacing the displayed assistant's history.
    private fun renderHistories(histories: List<UIMessagePart.Tool>) {
        val current = mutableStateOf(histories.first())
        val assistant = mutableStateOf(0)
        compose.setContent {
            KoinApplication(application = { modules(module { single { AppEventBus() } }) }) {
                CompositionLocalProvider(LocalSettings provides Settings()) {
                    MaterialTheme {
                        key(assistant.value) {
                            ChainOfThought(steps = listOf(current.value)) { ChatMessageToolStep(it) }
                        }
                    }
                }
            }
        }
        histories.forEachIndexed { index, tool ->
            compose.runOnIdle { current.value = tool }
            compose.waitForIdle()
            compose.runOnIdle { assistant.value = index + 1 }
            compose.waitForIdle()
        }
    }

    @Test fun scalarAndWrongShapeFileFieldsDoNotCrashOnHistorySwitch() {
        val invalid = listOf("null", "false", "42", "\"text\"", "[]", "{}")
        val histories = invalid.flatMapIndexed { index, value ->
            listOf("write_files", "zip_files").flatMap { name ->
                listOf(
                    UIMessagePart.Tool("$name-$index-root", name, value, listOf(UIMessagePart.Text(value))),
                    UIMessagePart.Tool(
                        "$name-$index-fields", name,
                        """{"files":$value,"edits":$value}""",
                        listOf(UIMessagePart.Text("""{"total_files":$value,"files":$value,"files_content":$value}""")),
                    ),
                )
            }
        }
        renderHistories(histories)
    }

    @Test fun scalarSearchResultsAndMixedEntriesDoNotCrashOnHistorySwitch() {
        val results = listOf("null", "true", "42", "\"text\"", "[]", "{}",
            """{"items":false}""", """{"items":"bad"}""", """{"items":[null,42,{},[]]}""")
        renderHistories(results.mapIndexed { index, result ->
            UIMessagePart.Tool("search-$index", "search_web", "{}", listOf(UIMessagePart.Text(result)))
        })
    }

    @Test fun malformedAnsweredQuestionStillRendersQuestionAndRawAnswer() {
        renderHistories(listOf(UIMessagePart.Tool(
            "question", "ask_user",
            """{"questions":[42,{"id":"q","question":"Choose a color","options":false}]}""",
            approvalState = ToolApprovalState.Answered("\"blue\""),
        )))
        // The question appears in both the card title and expanded body.
        compose.onAllNodesWithText("Choose a color").assertCountEquals(2)
        compose.onAllNodesWithText("Choose a color")[1].assertIsDisplayed()
        compose.onNodeWithText("\"blue\"").assertIsDisplayed()
    }

    @Test fun validFileHistoryKeepsItsFileCount() {
        renderHistories(listOf(UIMessagePart.Tool(
            "valid", "write_files", """{"files":[{"name":"a.txt","content":"hello"}]}""",
            listOf(UIMessagePart.Text("""{"files":["a.txt"],"files_content":{"a.txt":"hello"}}""")),
        )))
        compose.onNodeWithText("1 files").assertIsDisplayed()
    }
}
