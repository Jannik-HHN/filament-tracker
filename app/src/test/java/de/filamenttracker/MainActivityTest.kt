package de.filamenttracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import de.filamenttracker.data.Sample
import de.filamenttracker.data.ShopVariant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TrackerApplication::class, qualifiers = "w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun `fresh app opens variant picker without requiring a server or account`() {
        compose.onNodeWithText("Keinen Restock verpassen").assertIsDisplayed()
        compose.onNodeWithText("Erstes Filament auswaehlen").performClick()
        compose.onNodeWithText("Filament auswaehlen").assertIsDisplayed()
        compose.onNodeWithText("EU-Produktlink oder Produktkennung").assertIsDisplayed()
        compose.onNodeWithText("Schliessen").performClick()
        compose.onNodeWithText("Deine Filamente").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `picker actions remain reachable on a small screen`() {
        compose.onNodeWithText("+ Filament").performClick()
        compose.onNodeWithText("Filament auswaehlen").assertIsDisplayed()
        compose.onNodeWithText("Schliessen").assertIsDisplayed()
        compose.onNodeWithText("Auswahl speichern").assertIsDisplayed()
    }

    @Test fun `tracked quantity is shown and tracking can be paused from its card`() {
        val app = compose.activity.application as TrackerApplication
        val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", true, 20)
        compose.runOnIdle {
            app.store.select(listOf(variant), setOf(variant.id))
            app.store.record(variant.id, Sample(System.currentTimeMillis(), true, 20))
            assertEquals(20, app.store.watches.value.single().latest?.quantity)
            val model = ViewModelProvider(compose.activity)[TrackerViewModel::class.java]
            assertSame(app.store.watches, model.watches)
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Test PLA").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText("Shop-Menge / Kauflimit: 20 Stueck"))
        compose.onNodeWithText("Shop-Menge / Kauflimit: 20 Stueck").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Tracking fuer Test PLA, Cyan / Spule")
            .performScrollTo().performClick()
        compose.waitUntil(5_000) { app.store.watches.value.singleOrNull()?.enabled == false }
        compose.onNodeWithText("Tracking pausiert").assertIsDisplayed()
    }
}
