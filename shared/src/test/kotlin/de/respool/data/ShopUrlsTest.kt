package de.respool.data

import org.junit.Assert.*
import org.junit.Test

class ShopUrlsTest {
    @Test fun `normalizes EU links and rejects other hosts and non-product paths`() {
        assertEquals("pla-palette", ShopUrls.slug(
            "https://eu.store.bambulab.com/de/products/pla-palette?id=792649782224003082"))
        assertEquals("pla-palette", ShopUrls.slug("https://eu.store.bambulab.com/products/pla-palette"))
        for (url in listOf("http://eu.store.bambulab.com/products/pla", "https://example.com/products/pla",
            "https://eu.store.bambulab.com.evil.test/products/pla", "https://eu.store.bambulab.com/cart",
            "https://eu.store.bambulab.com/products/pla/cart",
            "https://user@eu.store.bambulab.com/products/pla", "../cart")) {
            assertThrows(url, ShopDataException::class.java) { ShopUrls.slug(url) }
        }
    }

    @Test fun swatchesRequireTheShopCdn() {
        assertTrue(ShopUrls.isSwatchUrl("https://store.bblcdn.eu/cyan.png"))
        assertFalse(ShopUrls.isSwatchUrl("https://bblcdn.eu.example.org/cyan.png"))
        assertFalse(ShopUrls.isSwatchUrl("http://store.bblcdn.eu/cyan.png"))
    }
}
