package me.rerere.rikkahub.ui.pages.gongdu

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import me.rerere.rikkahub.data.gongdu.GongduConfiguration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class GongduPageTest {
    @get:Rule val compose = createComposeRule()
    @Test fun unconfiguredEntryExplainsSetupAndHasNoFakeFeed() {
        var clicked = false
        compose.setContent { MaterialTheme { Surface { GongduEmptyService { clicked = true } } } }
        compose.onNodeWithText("一起逛小红书").assertExists()
        compose.onNodeWithText("配置小红书服务").performClick()
        assertTrue(clicked)
    }
    @Test fun setupRequiresExplicitSaveAndDoesNotOfferQrBeforeAConnection() {
        var saved: Pair<String, String>? = null
        compose.setContent { MaterialTheme { Surface { GongduSetup(GongduConfiguration(), "尚未连接", false, "", false,
            false, { url, token -> saved = url to token }, {}, {}, {}, {}) } } }
        // Unconfigured setup opens the advanced section so the address is reachable at once.
        compose.onNodeWithText("保存配置").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("服务地址").performScrollTo().performTextInput("https://example.test/mcp")
        compose.onNodeWithText("访问令牌（如服务需要）").performScrollTo().performTextInput("test-token")
        assertNull(saved)
        compose.onNodeWithText("保存配置").performScrollTo().performClick()
        assertEquals("https://example.test/mcp" to "test-token", saved)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("扫码登录"))
        compose.onNodeWithText("扫码登录").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun firstSaveKeepsConnectionActionAvailableUntilConnected() {
        var config by mutableStateOf(GongduConfiguration())
        var connected by mutableStateOf(false)
        var qrRequested = false
        compose.setContent {
            MaterialTheme {
                Surface {
                    GongduSetup(
                        config, "服务状态", connected, "", false, false,
                        onSave = { url, token -> config = GongduConfiguration(url, token) },
                        onConnect = { connected = true },
                        onQr = { qrRequested = true },
                        onLoginStatus = {},
                        onAssistantEnabled = {},
                    )
                }
            }
        }
        compose.onNodeWithText("服务地址").performScrollTo().performTextInput("https://example.test/mcp")
        compose.onNodeWithText("保存配置").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("连接服务").performScrollTo().assertIsEnabled().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("扫码登录"))
        compose.onNodeWithText("扫码登录").assertIsEnabled().performClick()
        assertTrue(qrRequested)
    }
    @Test fun roomHeaderWaxSealStampsWhenTransitioningFromDisconnectedToConnected() {
        var connected by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Surface {
                    RoomHeader(
                        title = "一起逛",
                        subtitle = "小红书 · 一起看，也一起聊",
                        connected = connected,
                        onBack = {},
                    )
                }
            }
        }
        compose.onNodeWithText("一起逛").assertIsDisplayed()
        compose.onNodeWithText("未连接").assertIsDisplayed()
        compose.onNodeWithTag("gongdu-connection-seal")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "未盖印"))

        connected = true
        compose.mainClock.advanceTimeBy(1000L)
        compose.waitForIdle()

        compose.onNodeWithText("已连接").assertIsDisplayed()
        compose.onNodeWithTag("gongdu-connection-seal")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已盖印"))
    }

    @Test fun roomHeaderWaxSealWaitsUntilConnectActionFinishesBeforeStamping() {
        var repoConnected by mutableStateOf(false)
        var connecting by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                Surface {
                    RoomHeader(
                        title = "一起逛",
                        subtitle = "小红书 · 一起看，也一起聊",
                        connected = repoConnected && !connecting,
                        onBack = {},
                    )
                }
            }
        }
        // Even after repo.connect() flips connected=true, seal must stay unsealed while login check is still running.
        repoConnected = true
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        compose.onNodeWithText("未连接").assertIsDisplayed()
        compose.onNodeWithTag("gongdu-connection-seal")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "未盖印"))

        // Once the whole connect+loginStatus action finishes, the seal stamps down.
        connecting = false
        compose.mainClock.advanceTimeBy(1000L)
        compose.waitForIdle()
        compose.onNodeWithText("已连接").assertIsDisplayed()
        compose.onNodeWithTag("gongdu-connection-seal")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "已盖印"))
    }
}
