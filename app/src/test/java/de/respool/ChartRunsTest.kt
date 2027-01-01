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
        assertEquals(listOf(listOf(month.first(), month.last())), chartRuns(month))
        assertEquals(month[2000], nearest(month, month[2000].time))
    }

    @Test fun preservesBothSidesOfChangesAndSingleCheckRestock() {
        val samples = listOf(0, 0, 0, 21, 0, 0, 0, 5, 5).mapIndexed(::sample)
        assertEquals(listOf(samples.slice(listOf(0, 2, 3, 4, 6, 7, 8))), chartRuns(samples))
    }

    @Test fun separatesMissingSlotsErrorsAndUnknownQuantities() {
        val samples = listOf(sample(0), sample(2), Sample(3 * INTERVAL_MS, null, null, "error", 3 * INTERVAL_MS),
            sample(4), Sample(5 * INTERVAL_MS, true, null, slot = 5 * INTERVAL_MS), sample(6))
        assertEquals(listOf(0, 2, 4, 6).map { listOf(sample(it)) }, chartRuns(samples))
    }
}
