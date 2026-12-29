package me.rerere.rikkahub.ui.pages.setting

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.ui.theme.CustomTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class CustomThemeImportTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun pastingLegacyAndCurrentExportsAddsIndependentCopies() {
        val imported = mutableListOf<CustomTheme>()
        compose.setContent {
            MaterialTheme { CustomThemeImportButton(onImport = { imported += it }) }
        }
        val old = CustomTheme(id = "old", name = "薄荷", primaryColorArgb = 4281558681L, tertiaryColorArgb = 4294967295L)
        val legacy = """{"id":"old","name":"薄荷","primaryColorArgb":4281558681,"tertiaryColorArgb":4294967295}"""
        val current = CustomTheme(id = "old", name = "配色", secondaryColorArgb = 0xFF008080L)
        for (json in listOf(legacy, Json.encodeToString(current))) {
            compose.onNodeWithText("导入 JSON").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement(json)
            compose.onNodeWithText("导入").performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf(old, current), imported.map { it.copy(id = "old") })
            assertNotEquals(imported.first().id, imported.last().id)
            assertTrue(imported.none { it.id == "old" })
        }
    }

    @Test fun invalidTextAndThemePackagesNeverAddADefaultPalette() {
        val imported = mutableListOf<CustomTheme>()
        compose.setContent {
            MaterialTheme { CustomThemeImportButton(onImport = { imported += it }) }
        }
        compose.onNodeWithText("导入 JSON").performClick()
        for (json in listOf(
            "bad", "{}", "[]", """{"format":"watermelonchat-theme"}""",
            """{"packageTokens":null}""", """{"name":"主题包","packageTokens":{}}""",
        )) {
            compose.onNode(hasSetTextAction()).performTextReplacement(json)
            compose.onNodeWithText("导入").performClick()
            compose.onNodeWithText("请粘贴导出的自定义配色 JSON").assertExists()
        }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(imported.isEmpty()) }
    }
}
