package de.filamenttracker.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit

class ShopDataException(message: String, cause: Throwable? = null) : IOException(message, cause)

object ShopParser {
    private val SLUG = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val LOCALE = Regex("[a-z]{2}(?:-[a-z]{2})?")
    // Scanned on the raw HTML instead of a DOM: Next.js escapes '<' in Flight payloads, so matches
    // cannot cross script boundaries, and this avoids building a tree for 1-2 MB pages on every check.
    private val FLIGHT_PUSH = Regex("""self\.__next_f\.push\((\[1,.*?])\)""", RegexOption.DOT_MATCHES_ALL)
    private val RECORD = Regex("^([0-9a-f]+):([\\[{].*)$")
    private val REFERENCE = Regex("\\$[0-9a-f]+")
    private val NUMERIC_ID = Regex("[0-9]+")

    fun slug(input: String): String {
        val value = input.trim()
        if (value.matches(SLUG)) return value
        val url = value.toHttpUrlOrNull()
            ?: throw ShopDataException("Bitte einen Produktlink aus dem EU-Shop eingeben.")
        if (url.scheme != "https" || url.host != "eu.store.bambulab.com" ||
            url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()
        ) throw ShopDataException("Nur HTTPS-Produktlinks von eu.store.bambulab.com sind erlaubt.")
        val path = url.pathSegments
        val index = path.indexOf("products")
        if (index !in 0..1 || path.size != index + 2 ||
            (index == 1 && !path[0].matches(LOCALE)) ||
            !path.last().matches(SLUG)
        ) throw ShopDataException("Der Link muss auf eine Produktseite zeigen.")
        return path.last()
    }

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
                        ?.takeIf { isSwatchUrl(it) }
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

    fun isSwatchUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.scheme == "https" && parsed.port == 443 && parsed.username.isEmpty() &&
            parsed.password.isEmpty() && (parsed.host == SWATCH_HOST || parsed.host.endsWith(".$SWATCH_HOST"))
    }

    private const val SWATCH_HOST = "bblcdn.eu"

    private fun quantity(sku: JsonObject, key: String): Int? {
        val value = sku[key]?.takeUnless { it.isJsonNull } ?: return null
        return value.asString.toIntOrNull() ?: throw ShopDataException("Ungültige Mengenangabe im Shop.")
    }
}

class ShopHttpException(val status: Int, val retryAfter: String?) :
    IOException("EU-Shop antwortet mit HTTP $status.")

class ShopRequestCancelledException : IOException("Netzwerkeinstellung geändert. Bitte erneut laden.")

class ShopClient(
    private val client: OkHttpClient = defaultClient(),
    private val clientForRequest: (OkHttpClient) -> OkHttpClient = { it },
) {
    private val calls = mutableSetOf<Call>()
    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun updateNetworkPolicy(update: () -> Unit) {
        synchronized(calls) {
            update()
            calls.forEach { it.cancel() }
        }
    }

    fun load(input: String): List<ShopVariant> {
        val slug = ShopParser.slug(input)
        val bytes = fetch("https://eu.store.bambulab.com/de/products/$slug?skr=yes", 8L * 1024 * 1024)
        return ShopParser.parse(String(bytes, Charsets.UTF_8), slug)
    }

    /** Downloads a color swatch image; restricted to the shop's CDN. */
    fun download(url: String, maxBytes: Long): ByteArray {
        if (!ShopParser.isSwatchUrl(url)) throw ShopDataException("Unerwartete Bildadresse.")
        return fetch(url, maxBytes)
    }

    private fun fetch(url: String, maxBytes: Long): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "FilamentTracker/0.1 (Android; personal stock checker)")
            .header("Cache-Control", "no-cache, no-store")
            .build()
        val call = synchronized(calls) {
            clientForRequest(client).newCall(request).also { calls.add(it) }
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw ShopHttpException(response.code, response.header("Retry-After"))
                val body = response.body ?: throw IOException("Leere Antwort vom EU-Shop.")
                val source = body.source()
                if (source.request(maxBytes + 1)) throw IOException("Shop-Antwort ist unerwartet groß.")
                return source.readByteArray()
            }
        } catch (e: IOException) {
            if (call.isCanceled() && e !is java.io.InterruptedIOException) throw ShopRequestCancelledException()
            throw e
        } finally {
            synchronized(calls) { calls.remove(call) }
        }
    }
}
