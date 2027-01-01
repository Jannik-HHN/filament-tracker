package de.respool.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

class ShopDataException(message: String, cause: Throwable? = null) : IOException(message, cause)

object ShopUrls {
    private val SLUG = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val LOCALE = Regex("[a-z]{2}(?:-[a-z]{2})?")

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

    fun isSwatchUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.scheme == "https" && parsed.port == 443 && parsed.username.isEmpty() &&
            parsed.password.isEmpty() && (parsed.host == SWATCH_HOST || parsed.host.endsWith(".$SWATCH_HOST"))
    }

    private const val SWATCH_HOST = "bblcdn.eu"
}
