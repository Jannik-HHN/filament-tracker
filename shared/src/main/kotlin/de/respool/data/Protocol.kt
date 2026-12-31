package de.respool.data

const val INTERVAL_MS = 600_000L
const val DAY_MS = 86_400_000L
const val API = "/v1"
const val ACCESS_HEADER = "x-respool-access"

// Identifiers are strings throughout, including JSON (shop IDs exceed JS integer precision).
data class Family(val slug: String, val name: String, val enabled: Boolean, val ready: Boolean)
data class Catalog(val families: List<Family>)
data class Variants(val variants: List<ShopVariant>)
data class Proposal(val slug: String = "")

data class Subscription(
    val slug: String,
    val id: String,
    val product: String,
    val label: String,
    val enabled: Boolean,
    val since: Long,
    val colorUrl: String? = null,
)
data class Selection(
    val revision: Long = 0,
    val watches: Map<String, Subscription> = emptyMap(),
    val operation: String = "",
    val groups: Map<String, TrackingGroup> = emptyMap(),
)
// Local labels preserve existing watches when a family has not been approved or measured yet.
data class LegacyLabel(val product: String, val label: String)
data class Change(
    val slug: String = "", val id: String = "", val enabled: Boolean? = null,
    val legacy: LegacyLabel? = null,
)
data class Changes(val revision: Long = -1, val operation: String = "", val changes: List<Change> = emptyList(),
    val groupEdit: GroupEdit? = null)

data class GroupEdit(val id: String = "", val group: TrackingGroup? = null)
data class TrackingGroup(
    val id: String = "",
    val name: String = "",
    val members: Set<String> = emptySet(),
    val enabled: Boolean = true,
    val generation: String = "",
) {
    // A definite sellout re-arms the alert even if another family failed.
    // Unknown results alone never change the last confirmed state.
    fun availability(lookup: (String) -> Boolean?): Boolean? {
        var complete: Boolean? = true
        for (member in members) when (lookup(member)) {
            false -> return false
            null -> complete = null
            true -> Unit
        }
        return complete
    }
}
data class Registration(val fid: String = "", val binding: String = "", val enabled: Boolean = false)

// One family per history page. The caller pins 'through' to the first response's high water mark.
data class SyncRequest(
    val slug: String = "",
    val revision: Long = -1,
    val after: Long = 0,
    val through: Long = 0,
    val before: Long = 0,
)
data class SyncPage(
    val serverTime: Long,
    val revision: Long,
    val through: Long,
    val before: Long?,
    val lastSuccess: Long?,
    val enabled: Boolean,
    val rows: List<Observation>,
)
data class Observation(val slot: Long, val time: Long, val values: Map<String, Int>, val error: String?)

// Zero means sold out. Unknown quantity and a missing SKU have different semantics.
const val AVAILABLE = -1
const val MISSING = -2
fun Observation.sample(id: String): Sample {
    val value = values[id]
    return when {
        error != null -> Sample(time, null, null, error, slot)
        value == null || value == MISSING -> Sample(time, null, null, "Variante fehlt im Shop", slot)
        else -> Sample(time, value != 0, value.takeIf { it >= 0 }, slot = slot)
    }
}
