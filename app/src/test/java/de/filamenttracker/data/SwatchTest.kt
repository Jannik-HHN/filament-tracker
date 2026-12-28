package de.filamenttracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwatchTest {

    private fun sample(size: Int = 40, color: (Int, Int) -> Int) = Swatch.sample(size, size, color)

    @Test fun `solid image yields one color`() {
        assertEquals(Swatch(listOf(0x0090DA)), sample { _, _ -> 0xFF0090DA.toInt() })
    }

    @Test fun `hard split yields two colors without gradient`() {
        val swatch = sample { x, _ -> if (x < 20) 0xFF3A913F.toInt() else 0xFF720062.toInt() }!!
        assertEquals(listOf(0x3A913F, 0x720062), swatch.colors)
        assertFalse(swatch.smooth)
    }

    @Test fun `gradient is detected and limited to four stops`() {
        val swatch = sample { x, _ -> 0xFF000000.toInt() or ((x * 255 / 39) shl 16) or 0x40 }!!
        assertTrue(swatch.smooth)
        assertTrue(swatch.colors.size in 2..Swatch.MAX_COLORS)
        assertEquals(0x130040, swatch.colors.first())
    }

    @Test fun `transparent pixels are ignored`() {
        assertNull(sample { _, _ -> 0x00FFFFFF })
        assertEquals(listOf(0xFF0000), sample { x, _ -> if (x < 10) 0 else 0xFFFF0000.toInt() }!!.colors)
    }

    @Test fun `encoding round-trips and rejects garbage`() {
        for (swatch in listOf(Swatch(listOf(0x000000)), Swatch(listOf(0xF3E8F0, 0xA0CCE7), smooth = true))) {
            assertEquals(swatch, Swatch.decode(swatch.encode()))
        }
        assertNull(Swatch.decode(null))
        assertNull(Swatch.decode("zz"))
        assertNull(Swatch.decode("1,2,3,4,5"))
    }
}
