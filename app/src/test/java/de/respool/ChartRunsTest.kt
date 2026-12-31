package de.respool

import de.respool.data.INTERVAL_MS
import de.respool.data.Sample
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartRunsTest {
    private fun sample(index: Int, quantity: Int = 0): Sample {
        val time = index * INTERVAL_MS
        return Sample(time, quantity > 0, quantity, slot = time)
    }

    @Test fun constantMonthKeepsEndpointsAndOriginalReadout() {
        val month = List(4320) { sample(it) }
        assertEquals(listOf(listOf(month.first(), month.last())), chartRuns(month, INTERVAL_MS))
        assertEquals(month[2000], nearest(month, month[2000].time))
    }

    @Test fun preservesBothSidesOfChangesAndSingleCheckRestock() {
        val samples = listOf(0, 0, 0, 21, 0, 0, 0, 5, 5).mapIndexed(::sample)
        assertEquals(listOf(samples.slice(listOf(0, 2, 3, 4, 6, 7, 8))), chartRuns(samples, INTERVAL_MS))
    }

    @Test fun separatesMissingSlotsErrorsAndUnknownQuantities() {
        val samples = listOf(sample(0), sample(2), Sample(3 * INTERVAL_MS, null, null, "error"),
            sample(4), Sample(5 * INTERVAL_MS, true, null), sample(6))
        assertEquals(listOf(0, 2, 4, 6).map { listOf(sample(it)) }, chartRuns(samples, 2 * INTERVAL_MS))
    }

    @Test fun respectsLocalTimeGaps() {
        val local = listOf(0, 1, 2, 5).map { sample(it).copy(slot = null) }
        assertEquals(listOf(listOf(local[0], local[2]), listOf(local[3])), chartRuns(local, 2 * INTERVAL_MS))
    }
}
