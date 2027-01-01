package de.respool.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ReSpoolStoreTest {
    private lateinit var context: Application
    private val sub = Subscription("pla", "1", "PLA", "Red", true, 0)
    private val selection = Selection(1, mapOf("1" to sub))
    private val now = 20_000 * DAY_MS
    private val page = SyncPage(now, 1, now, null, now, true,
        listOf(Observation(now, now, mapOf("1" to 10), null)))

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("respool.db")
    }

    private fun withStore(block: (ReSpoolStore) -> Unit) {
        val store = ReSpoolStore(context)
        try {
            block(store)
        } finally {
            store.close()
        }
    }

    @Test fun versionChangeRebuildsCacheFromServerOnly() {
        context.openOrCreateDatabase("respool.db", 0, null).use { db ->
            db.execSQL("CREATE TABLE watches(id TEXT PRIMARY KEY)")
            db.execSQL("INSERT INTO watches VALUES ('old')")
            db.execSQL("CREATE TABLE samples(watch_id TEXT REFERENCES watches(id))")
            db.execSQL("INSERT INTO samples VALUES ('old')")
            db.execSQL("CREATE TABLE tracking_groups(id TEXT PRIMARY KEY)")
            db.version = 4
        }
        withStore { store ->
            store.reload()
            assertTrue(store.watches.value.isEmpty())
            assertTrue(store.groups.value.isEmpty())
            store.mirror(selection, emptySet())
            store.applyPage(listOf("1"), page)
            assertEquals(10, store.watches.value.single().latest?.quantity)
        }
    }

    @Test fun cachePreservesSwatchAndSamplesAcrossPauseAndRestartUntilRemoved() {
        val red = Swatch(listOf(0xff0000))
        withStore { store ->
            store.mirror(selection, emptySet())
            store.applyPage(listOf("1"), page)
            store.setSwatches(mapOf("1" to red))
            store.mirror(Selection(2, mapOf("1" to sub.copy(enabled = false))), emptySet())
        }
        withStore { store ->
            store.reload()
            val watch = store.watches.value.single()
            assertFalse(watch.enabled)
            assertEquals(red, watch.swatch)
            assertEquals(10, watch.latest?.quantity)
            store.mirror(Selection(), emptySet())
            store.mirror(selection, emptySet())
            assertTrue(store.watches.value.single().samples.isEmpty())
        }
    }

    @Test fun pagesDeduplicateSlotsExpireOldRowsAndPreserveErrors() {
        withStore { store ->
            store.mirror(selection, emptySet())
            val rows = listOf(now - 31 * DAY_MS, now - INTERVAL_MS).map {
                Observation(it, it, mapOf("1" to 1), null)
            } + Observation(now, now, emptyMap(), "Timeout")
            repeat(2) { store.applyPage(listOf("1"), page.copy(rows = rows)) }
            assertEquals(1, store.watches.value.single().samples.size)
            store.showHistory("1", true)
            val samples = store.watches.value.single().samples
            assertEquals(listOf(1, null), samples.map { it.quantity })
            assertNull(samples.last().available)
            assertEquals("Timeout", samples.last().error)
        }
    }
}
