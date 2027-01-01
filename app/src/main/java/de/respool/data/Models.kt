package de.respool.data

data class Watch(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val enabled: Boolean,
    val samples: List<Sample>,
    val swatch: Swatch? = null,
    val through: Long = 0,
    val adminEnabled: Boolean = true,
    val lastSuccess: Long? = null,
    val soldOutSince: Long? = null,
) {
    val latest: Sample? get() = samples.lastOrNull()
    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}
