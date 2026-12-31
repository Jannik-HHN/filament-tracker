package de.respool.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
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
    private lateinit var store: ReSpoolStore
    private val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", false, 0)
    private val now = System.currentTimeMillis()

    @Test fun groupOnlyTrackingSurvivesRestartAndRetriesOnlyOnCompleteRounds() {
        val other = variant.copy(id = "456", slug = "pla-palette")
        store.select(listOf(other), setOf(other.id))
        val group = TrackingGroup("test-group", "Test", setOf(variant.id, other.id))
        store.editGroup(GroupEdit(group.id, group), true)
        assertTrue(store.hasEnabledWatches())
        assertTrue(store.watches.value.none { it.enabled })
        var attempts = 0
        fun run(first: Boolean, second: Boolean?) {
            val samples = mapOf(variant.id to Sample(now, first, null), other.id to Sample(now, second, null))
            store.recordAll(samples)
            store.evaluateGroups(store.groups.value, samples, { ++attempts > 1 }, {})
            store.deliverPending(variant.id) { fail("Unexpected individual alert"); true }
        }
        run(true, true)
        run(false, true)
        store.close()
        store = ReSpoolStore(context)
        store.reload()
        run(true, null)
        assertEquals(0, attempts)
        run(true, true)
        run(true, null)
        assertEquals(1, attempts)
        run(true, true)
        run(true, true)
        assertEquals(2, attempts)
        store.editGroup(GroupEdit(group.id), false)
        assertFalse(store.hasEnabledWatches())
    }

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("respool.db")
        store = ReSpoolStore(context)
        store.select(listOf(variant), setOf(variant.id))
    }

    @After fun cleanup() { store.close() }

    @Test fun `notify only after confirmed sold out then available`() {
        var count = 0
        fun sample(available: Boolean?, error: String? = null) {
            store.record(variant.id, Sample(now + count, available, if (available == true) 20 else null, error))
            store.deliverPending(variant.id) { count++; true }
        }
        sample(true)
        sample(true)
        sample(null, "Timeout")
        sample(true)
        assertEquals(0, count)
        sample(false)
        sample(null, "Timeout")
        sample(true)
        sample(true)
        assertEquals(1, count)
        assertEquals(8, store.watches.value.single().samples.size)
    }

    @Test fun `denied notifications survive restart but sold-out clears pending delivery`() {
        store.record(variant.id, Sample(now - 1, false, 0))
        store.record(variant.id, Sample(now, true, 20))
        store.deliverPending(variant.id) { false }
        store.close()
        store = ReSpoolStore(context)
        store.reload()
        var count = 0
        store.deliverPending(variant.id) { count++; true }
        store.deliverPending(variant.id) { count++; true }
        assertEquals(1, count)
        store.record(variant.id, Sample(now + 1, false, 0))
        store.record(variant.id, Sample(now + 2, true, 10))
        store.record(variant.id, Sample(now + 3, false, 0))
        store.deliverPending(variant.id) { count++; true }
        assertEquals(1, count)
    }

    @Test fun `pausing during a fetch prevents samples and notifications and keeps history`() {
        store.record(variant.id, Sample(now, false, 0))
        store.setEnabled(variant.id, false)
        store.record(variant.id, Sample(now + 1, true, 20))
        store.deliverPending(variant.id) { fail("Paused watches must not notify"); true }
        assertEquals(1, store.watches.value.single().samples.size)
        assertFalse(store.watches.value.single().enabled)
        store.setEnabled(variant.id, true)
        store.record(variant.id, Sample(now + 2, true, 20))
        var delivered = false
        store.deliverPending(variant.id) { delivered = true; true }
        assertFalse(delivered)
    }

    @Test fun `selection preserves other products and deletion cascades to samples`() {
        val other = variant.copy(id = "789", slug = "other-pla", product = "Other PLA")
        store.select(listOf(other), setOf(other.id))
        store.record(variant.id, Sample(now, true, 20))
        store.select(listOf(variant), emptySet())
        assertTrue(store.watches.value.first { it.id == other.id }.enabled)
        assertFalse(store.watches.value.first { it.id == variant.id }.enabled)
        store.remove(variant.id)
        assertEquals(listOf(other.id), store.watches.value.map { it.id })
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null).use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
    }

    @Test fun `history is retained for thirty days and failed samples are not zeros`() {
        store.record(variant.id, Sample(now - 31L * 24 * 60 * 60 * 1000, false, 0))
        store.record(variant.id, Sample(now, null, null, "HTTP 503"))
        val sample = store.watches.value.single().samples.single()
        assertNull(sample.available)
        assertNull(sample.quantity)
        assertEquals("HTTP 503", sample.error)
    }

    @Test fun `batch recording stores every enabled watch and skips paused ones`() {
        val other = variant.copy(id = "456", label = "Rot / Spule")
        val paused = variant.copy(id = "789", label = "Blau / Spule")
        store.select(listOf(variant, other, paused), setOf(variant.id, other.id, paused.id))
        store.setEnabled(paused.id, false)
        store.recordAll(mapOf(variant.id to Sample(now, true, 5), other.id to Sample(now, false, 0),
            paused.id to Sample(now, true, 7)))
        val byId = store.watches.value.associateBy { it.id }
        assertEquals(5, byId.getValue(variant.id).latest?.quantity)
        assertEquals(false, byId.getValue(other.id).latest?.available)
        assertTrue(byId.getValue(paused.id).samples.isEmpty())
        assertTrue(store.hasEnabledWatches())
    }

    @Test fun `swatches are stored on selection and backfilled for existing watches`() {
        val blue = Swatch(listOf(0x0090DA))
        val other = variant.copy(id = "456", label = "Rot / Spule")
        store.select(listOf(variant, other), setOf(variant.id, other.id), mapOf(other.id to blue))
        assertNull(store.watches.value.first { it.id == variant.id }.swatch)
        assertEquals(blue, store.watches.value.first { it.id == other.id }.swatch)
        val split = Swatch(listOf(0x3A913F, 0x720062))
        store.setSwatches(mapOf(variant.id to split))
        store.close()
        store = ReSpoolStore(context)
        store.reload()
        assertEquals(split, store.watches.value.first { it.id == variant.id }.swatch)
    }

    @Test fun `version 1 database is migrated without losing watches or history`() {
        store.close()
        context.deleteDatabase("respool.db")
        context.openOrCreateDatabase("respool.db", 0, null).use { db ->
            db.execSQL("CREATE TABLE watches (id TEXT PRIMARY KEY, slug TEXT NOT NULL, product TEXT NOT NULL, " +
                "label TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, previous INTEGER, " +
                "pending INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE samples (id INTEGER PRIMARY KEY AUTOINCREMENT, watch_id TEXT NOT NULL " +
                "REFERENCES watches(id) ON DELETE CASCADE, time INTEGER NOT NULL, available INTEGER, " +
                "quantity INTEGER, error TEXT)")
            db.execSQL("INSERT INTO watches (id, slug, product, label) VALUES ('123', 'test-pla', 'Test PLA', 'Cyan')")
            db.execSQL("INSERT INTO samples (watch_id, time, available, quantity) VALUES ('123', $now, 1, 20)")
            db.version = 1
        }
        store = ReSpoolStore(context)
        store.reload()
        val watch = store.watches.value.single()
        assertNull(watch.swatch)
        assertEquals(20, watch.latest?.quantity)
        store.setSwatches(mapOf(watch.id to Swatch(listOf(0x0090DA))))
        assertEquals(0x0090DA, store.watches.value.single().swatch?.colors?.single())
    }

    @Test fun `unknown schema upgrade or downgrade resets data instead of crashing`() {
        store.record(variant.id, Sample(now, true, 20))
        store.close()
        store = ReSpoolStore(context, ReSpoolStore.SCHEMA_VERSION + 1)
        store.reload()
        assertTrue(store.watches.value.isEmpty())
        store.select(listOf(variant), setOf(variant.id))
        store.close()
        store = ReSpoolStore(context)
        store.reload()
        assertTrue(store.watches.value.isEmpty())
        assertFalse(store.hasEnabledWatches())
    }
}
