package de.respool.data

data class ShopVariant(
    val id: String,
    val slug: String,
    val product: String,
    val label: String,
    val available: Boolean,
    val quantity: Int?,
    val colorUrl: String? = null,
)

data class Sample(
    val time: Long,
    val available: Boolean?,
    val quantity: Int?,
    val error: String? = null,
    val slot: Long,
)
