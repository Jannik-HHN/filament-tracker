package de.filamenttracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Keinen Restock verpassen"))
        compose.onNodeWithText("Keinen Restock verpassen").assertIsDisplayed()
        compose.onNodeWithText("+ Filament").performClick()
        compose.onNodeWithText("Filament auswählen").assertIsDisplayed()
        compose.onNodeWithText("EU-Produktlink oder Produktkennung").assertIsDisplayed()
        for (material in listOf("PETG Basic", "TPU for AMS")) {
            compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Varianten laden")))
                .performScrollToNode(hasText(material))
            compose.onNodeWithText(material).assertIsDisplayed()
        }
        compose.onNodeWithText("Schließen").performClick()
        compose.onNodeWithText("Deine Filamente").assertIsDisplayed()
    }

    @Test fun `wifi-only toggle persists and remains enabled after activity recreation`() {
        val app = compose.activity.application as TrackerApplication
        compose.onNodeWithContentDescription("Nur WLAN").assertIsOff().performClick()
        compose.waitUntil(5_000) { app.networkSettings.wifiOnly.value }
        assertTrue(NetworkSettings(app).wifiOnly.value)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Nur WLAN").assertIsOn()
    }

    @Test fun `interval choice persists and updates the summary`() {
        val app = compose.activity.application as TrackerApplication
        compose.onNodeWithText("Prüfung ca. alle 20 Minuten", substring = true).assertIsDisplayed()
        compose.onNodeWithText("1 Std").performClick()
        compose.waitUntil(5_000) { app.scheduleSettings.intervalMinutes.value == 60 }
        assertEquals(60, ScheduleSettings(app).intervalMinutes.value)
        compose.onNodeWithText("Prüfung ca. jede Stunde", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `picker actions remain reachable on a small screen`() {
        compose.onNodeWithText("+ Filament").performClick()
        compose.onNodeWithText("Filament auswählen").assertIsDisplayed()
        compose.onNodeWithText("Schließen").assertIsDisplayed()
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
            .performScrollToNode(hasText("Shop-Menge / Kauflimit: 20 Stück"))
        compose.onNodeWithText("Shop-Menge / Kauflimit: 20 Stück").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Tracking für Test PLA, Cyan / Spule")
            .performScrollTo().performClick()
        compose.waitUntil(5_000) { app.store.watches.value.singleOrNull()?.enabled == false }
        compose.onNodeWithText("Tracking pausiert").assertIsDisplayed()
    }
}
