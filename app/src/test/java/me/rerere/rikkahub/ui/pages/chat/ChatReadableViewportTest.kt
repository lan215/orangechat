package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "w360dp-h640dp-xxhdpi")
class ChatReadableViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun glassBarsExcludeCoveredRowsAndCaptureDoesNotSubtractTheInputTwice() {
        val state = LazyListState()
        val capture = mutableStateOf(false)
        lateinit var density: Density
        compose.setContent {
            density = LocalDensity.current
            LazyColumn(
                state = state,
                modifier = Modifier.width(120.dp).height(if (capture.value) 140.dp else 200.dp),
                contentPadding = PaddingValues(top = 56.dp, bottom = if (capture.value) 32.dp else 92.dp),
            ) {
                items(30, key = { it }) { Spacer(Modifier.height(20.dp)) }
            }
        }
        compose.runOnIdle {
            // The first 4dp of row 4 are visible. Row 5 is already composed, behind the input.
            assertTrue(state.layoutInfo.visibleItemsInfo.any { it.key == 5 })
            val viewport = ChatReadableViewport(state.layoutInfo, density)
            assertEquals((0..4).toList(), viewport.visibleKeys)
            assertEquals(with(density) { 84.dp.roundToPx() }, viewport.pageHeightPx)
            state.dispatchRawDelta(with(density) { 56.dp.toPx() })
        }
        compose.runOnIdle {
            // Exactly touching the upper or lower edge is not a visible intersection.
            assertEquals((2..6).toList(), ChatReadableViewport(state.layoutInfo, density).visibleKeys)
            capture.value = true
        }
        compose.runOnIdle {
            val viewport = ChatReadableViewport(state.layoutInfo, density)
            assertEquals((2..6).toList(), viewport.visibleKeys)
            assertEquals(with(density) { 84.dp.roundToPx() }, viewport.pageHeightPx)
        }
    }
}
