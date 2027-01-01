package de.respool.server

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import de.respool.data.ShopDataException
import de.respool.data.ShopUrls
import de.respool.data.ShopVariant
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.brotli.BrotliInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit.SECONDS

object ShopParser {
    // Scanned on the raw HTML instead of a DOM: Next.js escapes '<' in Flight payloads, so matches
    // cannot cross script boundaries, and this avoids building a tree for 1-2 MB pages on every check.
    private val FLIGHT_PUSH = Regex("""self\.__next_f\.push\((\[1,.*?])\)""", RegexOption.DOT_MATCHES_ALL)
    private val RECORD = Regex("^([0-9a-f]+):([\\[{].*)$")
    private val REFERENCE = Regex("\\$[0-9a-f]+")
    private val NUMERIC_ID = Regex("[0-9]+")

    fun parse(html: String, slug: String): List<ShopVariant> {
        try {
            val stream = buildString {
                FLIGHT_PUSH.findAll(html).forEach { match ->
                    append(JsonParser.parseString(match.groupValues[1]).asJsonArray[1].asString)
                }
            }
            // React Flight splits records across script tags; join the stream before resolving IDs.
            val records = mutableMapOf<String, JsonElement>()
            stream.lineSequence().forEach { line ->
                val match = RECORD.matchEntire(line)
                if (match != null) records[match.groupValues[1]] = JsonParser.parseString(match.groupValues[2])
            }
            fun resolve(value: JsonElement?, depth: Int = 0): JsonElement {
                if (value == null || value.isJsonNull) throw ShopDataException("Unvollständige Shop-Daten.")
                if (depth > 10) throw ShopDataException("Ungültige Referenzen in Shop-Daten.")
                if (value.isJsonPrimitive && value.asJsonPrimitive.isString &&
                    value.asString.matches(REFERENCE)
                ) return resolve(records[value.asString.drop(1)], depth + 1)
                return value
            }
            val product = records.values.filter { it.isJsonObject }.map { it.asJsonObject }
                .firstOrNull {
                    it["seoCode"]?.let { code -> code.isJsonPrimitive && code.asString == slug } == true &&
                        it.has("productSkuList") && it["isFilament"]?.asBoolean == true
                } ?: throw ShopDataException("Keine Filamentdaten gefunden. Die Shop-Struktur hat sich eventuell geändert.")
            val name = resolve(product["name"]).asString
            val variants = resolve(product["productSkuList"]).asJsonArray.map { element ->
                val sku = resolve(element).asJsonObject
                val id = resolve(sku["id"]).asString
                if (!id.matches(NUMERIC_ID)) throw ShopDataException("Ungültige Varianten-ID.")
                val soldOut = resolve(sku["isSoldOut"])
                if (!soldOut.isJsonPrimitive || !soldOut.asJsonPrimitive.isBoolean) {
                    throw ShopDataException("Verfügbarkeitsstatus fehlt.")
                }
                val properties = resolve(sku["productSkuPropertyList"]).asJsonArray.map { resolve(it).asJsonObject }
                val label = properties.joinToString(" / ") { resolve(it["propertyValue"]).asString }
                if (label.isBlank()) throw ShopDataException("Variantenbezeichnung fehlt.")
                // Cosmetic only: a missing or odd color image must never fail the stock check.
                val colorUrl = properties.firstNotNullOfOrNull { property ->
                    property["colorUrl"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                        ?.takeIf { ShopUrls.isSwatchUrl(it) }
                }
                val available = !soldOut.asBoolean
                // A present limit wins even when anomalous (e.g. negative when oversold); never fall back to maximum then.
                val limit = quantity(sku, "quantityLimitValue") ?: quantity(sku, "maximum")
                ShopVariant(id, slug, name, label, available,
                    if (!available) 0 else limit?.takeIf { it in 1..99998 }, colorUrl)
            }
            if (variants.isEmpty() || variants.distinctBy { it.id }.size != variants.size) {
                throw ShopDataException("Keine eindeutigen Filamentvarianten gefunden.")
            }
            return variants
        } catch (e: JsonParseException) {
            throw ShopDataException("Die Shop-Antwort konnte nicht gelesen werden.", e)
        } catch (e: IllegalStateException) {
            throw ShopDataException("Die Shop-Daten haben ein unbekanntes Format.", e)
        } catch (e: UnsupportedOperationException) {
            throw ShopDataException("Die Shop-Daten haben ein unbekanntes Format.", e)
        }
    }

    private fun quantity(sku: JsonObject, key: String): Int? {
        val value = sku[key]?.takeUnless { it.isJsonNull } ?: return null
        return value.asString.toIntOrNull() ?: throw ShopDataException("Ungültige Mengenangabe im Shop.")
    }
}

class ShopHttpException(val status: Int, val retryAfter: String?) :
    IOException("EU-Shop antwortet mit HTTP $status.")

class ShopClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, SECONDS).readTimeout(5, SECONDS).callTimeout(8, SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).addInterceptor(BrotliInterceptor)
        .build()

    fun load(input: String): List<ShopVariant> {
        val slug = ShopUrls.slug(input)
        val request = Request.Builder()
            .url("https://eu.store.bambulab.com/de/products/$slug?skr=yes")
            .header("User-Agent", "ReSpool/1.0 (personal stock checker)")
            .header("Cache-Control", "no-cache, no-store")
            .build()
        val html = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ShopHttpException(response.code, response.header("Retry-After"))
            val body = response.body ?: throw ShopDataException("Leere Antwort vom EU-Shop.")
            val source = body.source()
            if (source.request(8L * 1024 * 1024 + 1)) throw ShopDataException("Shop-Antwort ist unerwartet groß.")
            source.readUtf8()
        }
        return ShopParser.parse(html, slug)
    }
}
