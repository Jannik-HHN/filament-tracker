package de.filamenttracker.data

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ShopParserTest {
    private fun page(soldOut: String = "false", limit: String = "\"20\"", maximum: String = "1000"): String {
        val stream = """
            1:{"name":"Test PLA","seoCode":"test-pla","isFilament":true,"productSkuList":"${'$'}2"}
            2:["${'$'}3","${'$'}5"]
            3:{"id":"123","isSoldOut":$soldOut,"quantityLimitValue":$limit,"maximum":$maximum,"productSkuPropertyList":"${'$'}4"}
            4:[{"propertyValue":"Cyan","colorUrl":"https://store.bblcdn.eu/s8/cyan.png"},{"propertyValue":"Spule","colorUrl":null},{"propertyValue":"1 kg"}]
            5:{"id":"456","isSoldOut":true,"maximum":1000,"productSkuPropertyList":[{"propertyValue":"Cyan / Refill","colorUrl":"https://evil.test/cyan.png"}]}
        """.trimIndent()
        val split = stream.length / 2
        return listOf(stream.take(split), stream.drop(split)).joinToString("") {
            "<script>self.__next_f.push(${Gson().toJson(listOf(1, it))})</script>"
        }
    }

    @Test fun `resolves split Flight data and preserves distinct variants`() {
        val variants = ShopParser.parse(page(), "test-pla")
        assertEquals(listOf("123", "456"), variants.map { it.id })
        assertEquals("Cyan / Spule / 1 kg", variants[0].label)
        assertTrue(variants[0].available)
        assertEquals(20, variants[0].quantity)
        assertFalse(variants[1].available)
        assertEquals(0, variants[1].quantity)
        assertEquals("https://store.bblcdn.eu/s8/cyan.png", variants[0].colorUrl)
        assertNull("Color images from other hosts are ignored", variants[1].colorUrl)
    }

    @Test fun `never turns missing or anomalous quantities into stock`() {
        assertNull(ShopParser.parse(page(limit = "null", maximum = "null"), "test-pla")[0].quantity)
        assertNull(ShopParser.parse(page(limit = "\"99999\""), "test-pla")[0].quantity)
        assertNull(ShopParser.parse(page(limit = "\"0\""), "test-pla")[0].quantity)
        assertEquals(1000, ShopParser.parse(page(limit = "null"), "test-pla")[0].quantity)
        // Seen live on oversold PLA Matte variants; must not fail the whole product family or fall back to maximum.
        assertNull(ShopParser.parse(page(limit = "\"-4\""), "test-pla")[0].quantity)
        assertEquals(0, ShopParser.parse(page(soldOut = "true", limit = "\"-4\""), "test-pla")[0].quantity)
    }

    @Test fun `missing boolean and malformed quantity are explicit errors`() {
        assertThrows(ShopDataException::class.java) { ShopParser.parse(page(soldOut = "null"), "test-pla") }
        assertThrows(ShopDataException::class.java) { ShopParser.parse(page(soldOut = "\"false\""), "test-pla") }
        assertThrows(ShopDataException::class.java) { ShopParser.parse(page(limit = "\"unknown\""), "test-pla") }
        assertThrows(ShopDataException::class.java) { ShopParser.parse("<html>Challenge</html>", "test-pla") }
    }

    @Test fun `normalizes EU links and rejects other hosts and non-product paths`() {
        assertEquals("pla-palette", ShopParser.slug(
            "https://eu.store.bambulab.com/de/products/pla-palette?id=792649782224003082"))
        assertEquals("pla-palette", ShopParser.slug("https://eu.store.bambulab.com/products/pla-palette"))
        for (url in listOf("http://eu.store.bambulab.com/products/pla", "https://example.com/products/pla",
            "https://eu.store.bambulab.com.evil.test/products/pla", "https://eu.store.bambulab.com/cart",
            "https://eu.store.bambulab.com/products/pla/cart",
            "https://user@eu.store.bambulab.com/products/pla", "../cart")) {
            assertThrows(url, ShopDataException::class.java) { ShopParser.slug(url) }
        }
    }

    @Test fun `changing network policy cancels an in-flight request`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val shop = ShopClient { base ->
            base.newBuilder().addInterceptor { chain ->
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                assertTrue(chain.call().isCanceled())
                throw IOException("Canceled")
            }.build()
        }
        try {
            val fetch = executor.submit<List<ShopVariant>> { shop.load("pla-palette") }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            shop.updateNetworkPolicy {}
            release.countDown()
            val failure = assertThrows(ExecutionException::class.java) { fetch.get(5, TimeUnit.SECONDS) }
            assertTrue(failure.cause is ShopRequestCancelledException)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun `live EU shop contains selectable variants with quantities`() {
        assumeTrue("Opt-in network smoke test", System.getenv("FILAMENT_LIVE_TESTS") == "1")
        val shop = ShopClient()
        val palette = shop.load("pla-palette")
        assertEquals(5, palette.size)
        assertTrue(palette.any { it.id == "792649782224003082" && it.label.contains("Cyan") })
        val basic = shop.load("pla-basic-filament")
        assertTrue(basic.size > 20)
        assertTrue(basic.any { it.available && it.quantity != null })
        assertTrue(basic.any { !it.available && it.quantity == 0 })
        val checked = setOf("pla-palette", "pla-basic-filament")
        for (slug in QUICK_FILAMENTS.flatMap { it.second }.map { it.slug } - checked) {
            Thread.sleep(3_000) // The shop rate-limits bursts of page requests.
            assertTrue(slug, shop.load(slug).isNotEmpty())
        }
        println("Live shop verified: ${palette.size} PLA Palette and ${basic.size} PLA Basic variants.")
    }
}
