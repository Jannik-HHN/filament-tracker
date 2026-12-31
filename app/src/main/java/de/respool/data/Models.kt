package de.respool.data

data class Watch(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val enabled: Boolean,
    val samples: List<Sample>,
    val swatch: Swatch? = null,
    val through: Long? = null,
    val adminEnabled: Boolean = true,
    val lastSuccess: Long? = null,
    val serverSoldOutSince: Long? = null,
) {
    val latest: Sample? get() = samples.lastOrNull()
    fun soldOutSince(intervalMinutes: Int): Long? {
        val last = latest ?: return null
        if (last.available != false) return null
        if (last.slot != null) return serverSoldOutSince
        var since = last.time
        for (index in samples.lastIndex - 1 downTo 0) {
            val previous = samples[index]
            if (previous.available != false || previous.slot != null ||
                since - previous.time > 2L * intervalMinutes * 60_000) break
            since = previous.time
        }
        return since
    }

    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}

fun shouldNotify(previous: Boolean?, available: Boolean): Boolean = available && previous == false
