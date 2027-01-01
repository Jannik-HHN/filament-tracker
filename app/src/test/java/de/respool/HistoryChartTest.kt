package de.respool

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import de.respool.data.INTERVAL_MS
import de.respool.data.Sample
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HistoryChartTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pinchChangesOnlyQuantityScaleAndKeepsOriginalReadout() {
        val now = System.currentTimeMillis()
        val samples = listOf(Sample(now - 6 * 3_600_000L, true, 1000, slot = now - 6 * 3_600_000L), Sample(now - 3_600_000L, true, 150, slot = now - 3_600_000L))
        compose.setContent { ReSpoolTheme { HistoryChart(samples, 8) } }
        val chart = compose.onNodeWithContentDescription("Mengenverlauf", substring = true)
        compose.onNodeWithText("1000").assertIsDisplayed()
        chart.performTouchInput {
            down(0, center.copy(x = width * 0.369f))
            down(1, center.copy(x = width * 0.631f))
            updatePointerTo(0, center.copy(x = width * 0.1f))
            updatePointerTo(1, center.copy(x = width * 0.9f))
            move()
            up(1)
            up(0)
        }
        // The gesture gives 327.5, rounded to the nearest ten.
        compose.onNodeWithText("330").assertIsDisplayed()
        chart.performTouchInput { click(center.copy(x = width * 0.25f)) }
        compose.onNodeWithText("1000 Stk. · ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Zoom zurücksetzen").performClick()
        compose.onNodeWithText("1000").assertIsDisplayed()
    }

    @Test fun soldOutLineMatchesDotsUntilRestock() {
        val now = System.currentTimeMillis()
        val samples = (0..36).map { index ->
            val time = now - (42 - index) * INTERVAL_MS
            val quantity = if (index < 27) 0 else 10
            Sample(time, quantity > 0, quantity, slot = time)
        }
        lateinit var view: View
        var soldOut = Color.Unspecified
        compose.setContent {
            ReSpoolTheme(dark = false) {
                view = LocalView.current
                soldOut = LocalReSpoolColors.current.onSoldOut
                HistoryChart(samples, 8)
            }
        }
        val chart = compose.onNodeWithContentDescription("Mengenverlauf", substring = true)
            .fetchSemanticsNode().boundsInRoot
        val pixels = compose.runOnIdle {
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val baseline = chart.bottom.toInt() - with(compose.density) { 6.dp.roundToPx() }
        // Between zero readings and again just before the jump to ten.
        for (fraction in listOf(0.33f, 0.6f)) {
            val x = (chart.left + chart.width * fraction).toInt()
            assertEquals(soldOut.toArgb(), pixels.getPixel(x, baseline))
        }
    }
}
