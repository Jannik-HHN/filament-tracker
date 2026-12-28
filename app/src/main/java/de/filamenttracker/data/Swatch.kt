package de.filamenttracker.data

import android.graphics.BitmapFactory
import android.util.Log
import java.io.IOException
import kotlin.math.sqrt

/** Up to four RGB colors sampled from the shop's color image; [smooth] = gradient instead of hard color split. */
data class Swatch(val colors: List<Int>, val smooth: Boolean = false) {
    init { require(colors.isNotEmpty() && colors.size <= MAX_COLORS) }

    fun encode(): String = (if (smooth) "~" else "") + colors.joinToString(",") { "%06x".format(it and 0xFFFFFF) }

    companion object {
        const val MAX_COLORS = 4
        private const val CLUSTER_DISTANCE = 40.0

        fun decode(value: String?): Swatch? {
            if (value.isNullOrBlank()) return null
            val smooth = value.startsWith("~")
            val colors = value.removePrefix("~").split(",").map { it.toIntOrNull(16) ?: return null }
            return if (colors.size in 1..MAX_COLORS) Swatch(colors, smooth) else null
        }

        /** Samples along the top-left to bottom-right diagonal; [pixel] returns ARGB. */
        fun sample(width: Int, height: Int, pixel: (Int, Int) -> Int): Swatch? {
            if (width <= 0 || height <= 0) return null
            val raw = (1..9).mapNotNull { step ->
                val color = pixel(step * (width - 1) / 10, step * (height - 1) / 10)
                if (color ushr 24 < 128) null else color and 0xFFFFFF
            }
            val clusters = mutableListOf<Int>()
            raw.forEach { color -> if (clusters.none { distance(it, color) < CLUSTER_DISTANCE }) clusters += color }
            if (clusters.isEmpty()) return null
            // Gradients change gradually between neighbouring samples; multi-color filaments jump.
            val gradual = raw.zipWithNext().count { (a, b) -> distance(a, b) in 8.0..60.0 }
            val picked = if (clusters.size <= MAX_COLORS) clusters
                else List(MAX_COLORS) { clusters[it * (clusters.size - 1) / (MAX_COLORS - 1)] }
            return Swatch(picked, smooth = picked.size > 1 && gradual >= 3)
        }

        private fun distance(a: Int, b: Int): Double {
            val r = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
            val g = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
            val bl = (a and 0xFF) - (b and 0xFF)
            return sqrt((r * r + g * g + bl * bl).toDouble())
        }
    }
}

class SwatchLoader(private val shop: ShopClient) {
    /** Returns null on any download or decoding problem; swatches are cosmetic. */
    fun load(url: String): Swatch? = try {
        decode(shop.download(url, MAX_BYTES))
    } catch (e: IOException) {
        Log.i("FilamentTracker", "Farbmuster konnte nicht geladen werden: $url", e)
        null
    }

    private fun decode(bytes: ByteArray): Swatch? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var scale = 1
        while (bounds.outWidth / (scale * 2) >= 32 && bounds.outHeight / (scale * 2) >= 32) scale *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = scale }) ?: return null
        return try {
            Swatch.sample(bitmap.width, bitmap.height) { x, y -> bitmap.getPixel(x, y) }
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
    }
}
