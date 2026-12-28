package de.filamenttracker.data

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit

class ShopDataException(message: String, cause: Throwable? = null) : IOException(message, cause)

object ShopParser {
    fun slug(input: String): String {
        val value = input.trim()
        if (value.matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*"))) return value
        val url = value.toHttpUrlOrNull()
            ?: throw ShopDataException("Bitte einen Produktlink aus dem EU-Shop eingeben.")
        if (url.scheme != "https" || url.host != "eu.store.bambulab.com" ||
            url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()
        ) throw ShopDataException("Nur HTTPS-Produktlinks von eu.store.bambulab.com sind erlaubt.")
        val path = url.pathSegments
        val index = path.indexOf("products")
        if (index !in 0..1 || path.size != index + 2 ||
            (index == 1 && !path[0].matches(Regex("[a-z]{2}(?:-[a-z]{2})?"))) ||
            !path.last().matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*"))
        ) throw ShopDataException("Der Link muss auf eine Produktseite zeigen.")
        return path.last()
    }

    fun parse(html: String, slug: String): List<ShopVariant> {
        try {
            val stream = buildString {
                Jsoup.parse(html).select("script").forEach { script ->
                    Regex("""self\.__next_f\.push\((\[1,.*?])\)""", RegexOption.DOT_MATCHES_ALL)
                        .findAll(script.data()).forEach { match ->
                            append(JsonParser.parseString(match.groupValues[1]).asJsonArray[1].asString)
                        }
                }
            }
            // React Flight splits records across script tags; join the stream before resolving IDs.
            val records = mutableMapOf<String, JsonElement>()
            stream.lineSequence().forEach { line ->
                val match = Regex("^([0-9a-f]+):([\\[{].*)$").matchEntire(line)
                if (match != null) records[match.groupValues[1]] = JsonParser.parseString(match.groupValues[2])
            }
            fun resolve(value: JsonElement?, depth: Int = 0): JsonElement {
                if (value == null || value.isJsonNull) throw ShopDataException("Unvollstaendige Shop-Daten.")
                if (depth > 10) throw ShopDataException("Ungueltige Referenzen in Shop-Daten.")
                if (value.isJsonPrimitive && value.asJsonPrimitive.isString &&
                    value.asString.matches(Regex("\\$[0-9a-f]+"))
                ) return resolve(records[value.asString.drop(1)], depth + 1)
                return value
            }
            val product = records.values.filter { it.isJsonObject }.map { it.asJsonObject }
                .firstOrNull {
                    it["seoCode"]?.let { code -> code.isJsonPrimitive && code.asString == slug } == true &&
                        it.has("productSkuList") && it["isFilament"]?.asBoolean == true
                } ?: throw ShopDataException("Keine Filamentdaten gefunden. Die Shop-Struktur hat sich eventuell geaendert.")
            val name = resolve(product["name"]).asString
            val variants = resolve(product["productSkuList"]).asJsonArray.map { element ->
                val sku = resolve(element).asJsonObject
                val id = resolve(sku["id"]).asString
                if (!id.matches(Regex("[0-9]+"))) throw ShopDataException("Ungueltige Varianten-ID.")
                val soldOut = resolve(sku["isSoldOut"])
                if (!soldOut.isJsonPrimitive || !soldOut.asJsonPrimitive.isBoolean) {
                    throw ShopDataException("Verfuegbarkeitsstatus fehlt.")
                }
                val label = resolve(sku["productSkuPropertyList"]).asJsonArray.joinToString(" / ") {
                    resolve(resolve(it).asJsonObject["propertyValue"]).asString
                }
                if (label.isBlank()) throw ShopDataException("Variantenbezeichnung fehlt.")
                val available = !soldOut.asBoolean
                val limit = quantity(sku, "quantityLimitValue") ?: quantity(sku, "maximum")
                ShopVariant(id, slug, name, label, available,
                    if (!available) 0 else limit?.takeIf { it in 1..99998 })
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
        return value.asString.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw ShopDataException("Ungueltige Mengenangabe im Shop.")
    }
}

class ShopClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    fun load(input: String): List<ShopVariant> {
        val slug = ShopParser.slug(input)
        val request = Request.Builder()
            .url("https://eu.store.bambulab.com/de/products/$slug?skr=yes")
            .header("User-Agent", "FilamentTracker/0.1 (Android; personal stock checker)")
            .header("Cache-Control", "no-cache, no-store")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("EU-Shop antwortet mit HTTP ${response.code}.")
            val body = response.body ?: throw IOException("Leere Antwort vom EU-Shop.")
            val source = body.source()
            val maxBytes = 8L * 1024 * 1024
            if (source.request(maxBytes + 1)) throw IOException("Shop-Antwort ist unerwartet gross.")
            return ShopParser.parse(source.readUtf8(), slug)
        }
    }
}
