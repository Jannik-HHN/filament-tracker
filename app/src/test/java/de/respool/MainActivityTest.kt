package de.respool

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import de.respool.data.INTERVAL_MS
import de.respool.data.AVAILABLE
import de.respool.data.Observation
import kotlinx.coroutines.runBlocking
import de.respool.data.ShopVariant
import de.respool.data.Swatch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = SignedInApplication::class, qualifiers = "w411dp-h891dp")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun sync(vararg variants: ShopVariant, history: List<Observation> = emptyList()) {
        val app = compose.activity.application as TestApplication
        compose.runOnIdle {
            app.server.variants = variants.toList()
            app.server.observations = history
            app.server.account = app.server.account.copy(
                watches = variants.associate { it.id to it.subscription() })
            runBlocking { app.cloud.sync() }
        }
        compose.waitForIdle()
    }

    @Test
    @Config(application = TestApplication::class)
    fun signedOutAppRequiresLogin() {
        compose.onNodeWithText("ReSpool").assertIsDisplayed()
        compose.onNodeWithText("Anmelden").assertIsDisplayed()
        compose.onNodeWithContentDescription("Filament hinzufügen").assertDoesNotExist()
        compose.onNodeWithContentDescription("Aktualisieren").assertDoesNotExist()
        compose.onNodeWithText("Gruppen").assertDoesNotExist()
        assertEquals(0, (compose.activity.application as TestApplication).server.catalogRequests)
    }

    @Test fun signedInPickerUsesServerCatalog() {
        val app = compose.activity.application as TestApplication
        compose.waitUntil(5_000) { app.cloud.families.value.isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Keinen Restock verpassen"))
        compose.onNodeWithText("Keinen Restock verpassen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Filament hinzufügen").performClick()
        compose.onNodeWithText("Filament auswählen").assertIsDisplayed()
        compose.onNodeWithText("EU-Produktlink oder Produktkennung").assertIsDisplayed()
        for (material in listOf("PLA Matte", "PLA Palette")) {
            compose.onNodeWithTag("picker-list").performScrollToNode(hasText(material))
            compose.onNodeWithText(material).assertIsDisplayed()
        }
        compose.onNodeWithText("PLA Palette").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Rot").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Rot").performClick()
        compose.onNodeWithText("Auswahl speichern").performClick()
        compose.waitUntil(5_000) { app.store.watches.value.singleOrNull()?.id == "456" }
        assertEquals(setOf("456"), app.server.account.watches.keys)
        assertEquals(1, app.server.modifications)
    }

    @Test fun createGroupAcrossFamiliesWithSingleAlertsOff() {
        val store = (compose.activity.application as ReSpoolApplication).store
        val a = ShopVariant("123", "pla-matte", "PLA Matte", "Blau", false, 0)
        val b = ShopVariant("456", "pla-palette", "PLA Palette", "Rot", true, 1)
        sync(a, b)
        compose.onNodeWithText("Gruppen").performClick()
        compose.onNodeWithText("Gruppe erstellen").performScrollTo().performClick()
        compose.onNodeWithText("Gruppenname").performTextReplacement("Einkauf")
        compose.onNodeWithText("PLA Matte · Blau").performScrollTo().performClick()
        compose.onNodeWithText("PLA Palette · Rot").performScrollTo().performClick()
        compose.onNodeWithText("Speichern").performClick()
        compose.waitUntil(5_000) { store.groups.value.size == 1 }
        assertTrue(store.watches.value.none { it.enabled })
        assertEquals(setOf("123", "456"), store.groups.value.single().members)
        compose.onNodeWithContentDescription("Gruppenalarm für Einkauf").assertIsOn()

        val c = ShopVariant("789", "pla-palette", "PLA Palette", "Grün", true, 1)
        val app = compose.activity.application as TestApplication
        compose.runOnIdle {
            app.server.variants += c
            val account = app.server.account
            app.server.account = account.copy(watches = account.watches + (c.id to c.subscription()))
            runBlocking { app.cloud.sync() }
        }
        compose.onNodeWithText("Bearbeiten").performScrollTo().performClick()
        compose.onNodeWithText("Einzelalarme für diese Auswahl ausschalten").assertIsOn()
        compose.onNodeWithText("PLA Palette · Grün").performScrollTo().performClick()
        compose.onNodeWithText("Speichern").performClick()
        compose.waitUntil(5_000) { store.groups.value.single().members.size == 3 }
        assertTrue(store.watches.value.none { it.enabled })
        compose.onNodeWithText("Einzeltracking").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Nur Gruppe"))
    }

    @Test fun `wifi-only toggle persists and remains enabled after activity recreation`() {
        val app = compose.activity.application as ReSpoolApplication
        compose.onNodeWithContentDescription("Einstellungen öffnen").performClick()
        compose.onNodeWithContentDescription("Nur WLAN").assertIsOff().performClick()
        compose.waitUntil(5_000) { app.networkSettings.wifiOnly.value }
        assertTrue(NetworkSettings(app).wifiOnly.value)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Nur WLAN").assertIsOn()
    }

    @Test fun serverIntervalIsFixed() {
        compose.onNodeWithContentDescription("Einstellungen öffnen").performClick()
        compose.onNodeWithText("Prüfintervall").assertDoesNotExist()
        compose.onNodeWithText("Der Server prüft freigegebene Familien alle zehn Minuten.").performScrollTo().assertIsDisplayed()
    }

    @Test fun `opening another filament closes details across product groups`() {
        val pla = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", false, 0)
        val petg = ShopVariant("456", "test-petg", "Test PETG", "Rot / Spule", false, 0)
        sync(pla, petg)
        fun tapCard(color: String) {
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(color))
            compose.onNodeWithText(color).performClick()
        }
        val cyanDetails = compose.onNodeWithContentDescription("Tracking für Test PLA, Cyan / Spule")
        val redDetails = compose.onNodeWithContentDescription("Tracking für Test PETG, Rot / Spule")
        tapCard("Cyan")
        cyanDetails.performScrollTo().assertIsDisplayed()
        tapCard("Rot")
        redDetails.performScrollTo().assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cyan"))
        cyanDetails.assertDoesNotExist()
        tapCard("Rot")
        redDetails.assertDoesNotExist()
    }

    @Test fun `last availability uses the entire history even in the eight hour view`() {
        val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", false, 0)
        val now = System.currentTimeMillis()
        val lastAvailable = now - 14 * 3_600_000L
        fun row(time: Long, quantity: Int) = Observation(time, time, mapOf(variant.id to quantity), null)
        sync(variant, history = listOf(row(lastAvailable - INTERVAL_MS, 10), row(lastAvailable, AVAILABLE),
            row(now - 2 * INTERVAL_MS, 0), row(now - INTERVAL_MS, 0), row(now, 0)))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cyan").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("seit ${formatTime(now - 20 * 60_000L)}").assertIsDisplayed()
        compose.onNodeWithText("Zuletzt aktualisiert", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Cyan").performClick()
        compose.onNodeWithText("Zuletzt aktualisiert am ${formatTime(now)} Uhr").assertIsDisplayed()
        compose.onNodeWithText("8 Std").performClick()
        compose.onNodeWithText("Zuletzt verfügbar am ${formatTime(lastAvailable)} Uhr")
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Geprüft ", substring = true).assertDoesNotExist()
    }

    @Test fun `eight hour range filters history and the chart shows values on touch`() {
        val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", true, 20)
        val now = System.currentTimeMillis()
        val first = now - 14 * 3_600_000L
        val last = now - 3_600_000L
        sync(variant, history = listOf(Observation(first, first, mapOf(variant.id to 0), null),
            Observation(last, last, mapOf(variant.id to 20), null)))
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Cyan").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Cyan").performClick()
        val chart = compose.onNodeWithContentDescription("Mengenverlauf", substring = true, useUnmergedTree = true)
        chart.performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Prüfungen verfügbar", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Zuletzt verfügbar", substring = true).assertDoesNotExist()
        compose.onNodeWithText("8 Std").performClick()
        val recent = compose.onNodeWithContentDescription("1 Messungen, 1 verfügbar", substring = true,
            useUnmergedTree = true)
        recent.performScrollTo().assertIsDisplayed()
        chart.performTouchInput { click(centerRight) }
        compose.onNodeWithText("20 Stk. · ", substring = true, useUnmergedTree = true).assertIsDisplayed()
        chart.assertIsDisplayed()

        // Holding before dragging keeps the readout active instead of moving the window.
        chart.performTouchInput {
            down(center)
            advanceEventTime(1000)
            moveTo(centerRight.copy(x = width - 2f))
            up()
        }
        compose.onNodeWithText("20 Stk. · ", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // Drag through a gap in both directions. The chart must stay interactive.
        chart.performTouchInput { swipe(center, centerRight) }
        compose.onNodeWithText("Keine Messungen · Weiterwischen").assertIsDisplayed()
        chart.performTouchInput { swipe(centerRight.copy(x = width - 2f), centerLeft) }
        recent.assertIsDisplayed()

        // Drag the eight-hour window back to the first check, then return to live data.
        chart.performTouchInput { swipe(centerLeft.copy(x = 1f), centerRight) }
        compose.onNodeWithContentDescription("1 Messungen, 0 verfügbar, 1 ausverkauft", substring = true,
            useUnmergedTree = true).assertIsDisplayed()
        chart.performTouchInput { click(centerLeft.copy(x = 1f)) }
        compose.onNodeWithText("Ausverkauft · ", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Jetzt").performScrollTo().assertIsDisplayed().performClick()
        recent.assertIsDisplayed()

        compose.onNodeWithText("24 Std").performClick()
        chart.performTouchInput { swipe(center, centerLeft.copy(x = 1f)) }
        compose.onNodeWithText("Ausverkauft · ", substring = true, useUnmergedTree = true).assertIsDisplayed()
        chart.performTouchInput { swipe(centerLeft.copy(x = 1f), centerRight) }
        compose.onNodeWithText("20 Stk. · ", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // A vertical swipe starting on the chart must still scroll the list.
        val top = chart.fetchSemanticsNode().boundsInWindow.top
        chart.performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(chart.fetchSemanticsNode().boundsInWindow.top < top)
    }

    @Test fun `theme choice overrides the system setting and persists`() {
        val app = compose.activity.application as ReSpoolApplication
        compose.onNodeWithContentDescription("Einstellungen öffnen").performClick()
        compose.onNodeWithText("System").assertIsSelected()
        compose.onNodeWithText("Dunkel").performScrollTo().performClick()
        compose.waitUntil(5_000) { app.themeSettings.mode.value == ThemeMode.DARK }
        assertEquals(ThemeMode.DARK, ThemeSettings(app).mode.value)
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Dunkel").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `picker actions remain reachable on a small screen`() {
        compose.onNodeWithContentDescription("Filament hinzufügen").performClick()
        compose.onNodeWithText("Filament auswählen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Schließen").assertIsDisplayed()
        compose.onNodeWithText("Auswahl speichern").assertIsDisplayed()
    }

    @Test fun `tracked quantity is shown and tracking can be paused from its card`() {
        val app = compose.activity.application as ReSpoolApplication
        val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan (18600) / Spule", true, 20)
        val now = System.currentTimeMillis()
        sync(variant, history = listOf(Observation(now, now, mapOf(variant.id to 20), null)))
        compose.runOnIdle {
            app.store.setSwatches(mapOf(variant.id to Swatch(listOf(0x0090DA))))
            assertEquals(20, app.store.watches.value.single().latest?.quantity)
            val model = ViewModelProvider(compose.activity)[ReSpoolViewModel::class.java]
            assertSame(app.store.watches, model.watches)
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Test PLA").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("20 Stk."))
        compose.onNodeWithText("20 Stk.").assertIsDisplayed()
        compose.onNodeWithText("18600", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cyan").performClick()
        compose.onNodeWithContentDescription("Tracking für Test PLA, Cyan (18600) / Spule")
            .performScrollTo().performClick()
        compose.waitUntil(5_000) { app.store.watches.value.singleOrNull()?.enabled == false }
        compose.onNodeWithText("Pausiert").assertIsDisplayed()
    }
}
