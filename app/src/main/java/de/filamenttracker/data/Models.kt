package de.filamenttracker.data

data class ShopVariant(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val available: Boolean,
    val quantity: Int?,
) {
    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}

data class Sample(
    val time: Long,
    val available: Boolean?,
    val quantity: Int?,
    val error: String? = null,
)

data class Watch(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val enabled: Boolean,
    val samples: List<Sample>,
) {
    val latest: Sample? get() = samples.lastOrNull()
    val shopUrl: String get() = "https://eu.store.bambulab.com/de/products/$slug?id=$id&skr=yes"
}

fun shouldNotify(previous: Boolean?, available: Boolean): Boolean = available && previous != true
