package de.filamenttracker.data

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
class TrackerStoreTest {
    private lateinit var context: Application
    private lateinit var store: TrackerStore
    private val variant = ShopVariant("123", "test-pla", "Test PLA", "Cyan / Spule", false, 0)
    private val now = System.currentTimeMillis()

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("tracker.db")
        store = TrackerStore(context)
        store.select(listOf(variant), setOf(variant.id))
    }

    @After fun cleanup() { store.close() }

    @Test fun `notify initially and on restock but not on repeated availability or network error`() {
        var count = 0
        fun sample(available: Boolean?, error: String? = null) {
            store.record(variant.id, Sample(now + count, available, if (available == true) 20 else null, error))
            store.deliverPending(variant.id) { count++; true }
        }
        sample(true)
        sample(true)
        sample(null, "Timeout")
        sample(true)
        assertEquals(1, count)
        sample(false)
        sample(true)
        assertEquals(2, count)
        assertEquals(6, store.watches.value.single().samples.size)
    }

    @Test fun `denied notifications survive restart but sold-out clears pending delivery`() {
        store.record(variant.id, Sample(now, true, 20))
        store.deliverPending(variant.id) { false }
        store.close()
        store = TrackerStore(context)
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
        assertTrue(delivered)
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
}
