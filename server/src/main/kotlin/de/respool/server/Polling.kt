package de.respool.server

import de.respool.data.*
import okhttp3.brotli.BrotliInterceptor
import java.io.IOException
import java.io.InterruptedIOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit.SECONDS

fun headKey(slug: String) = Key("F#$slug", "HEAD")
fun catalogKey(slug: String) = Key("CATALOG", slug)
fun dayStart(ms: Long) = ms - ms % DAY_MS

data class Head(
    val slot: Long = 0,
    val enabled: Boolean = false,
    val success: Long? = null,
    val confirmed: Map<String, Int> = emptyMap(),
    val present: Set<String> = emptySet(),
    val changes: Map<String, Long> = emptyMap(),
    val block: String? = null,
    val errors: Int = 0,
    val first: Long = 0,
)
data class Point(val offset: Int, val delay: Int, val data: List<Int>, val error: String?)
data class Block(val start: Long, val ids: List<String>, val points: List<Point>, val format: Int = 1) {
    fun observations(allowed: Set<String>): List<Observation> {
        require(format == 1)
        val indices = ids.indices.filter { ids[it] in allowed }
        return points.map { point ->
            val slot = start + point.offset * INTERVAL_MS
            val values = if (point.error == null) indices.associate { ids[it] to point.data[it] } else emptyMap()
            Observation(slot, slot + point.delay, values, point.error)
        }
    }
}

data class FamilyStatus(val slot: Long, val ready: Boolean)
data class Outcome(var done: Int = 0, var failed: Int = 0, var skipped: Int = 0,
    var repeatedErrors: Int = 0, var reason: String = "ok")

fun retryDelay(header: String?, now: Long): Long {
    if (header == null) return 0
    return header.toLongOrNull()?.coerceIn(0, Long.MAX_VALUE / 2000)?.times(1000)
        ?: runCatching { ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli() - now }.getOrDefault(0L)
}

fun serverShop(): ShopClient = ShopClient(ShopClient.defaultClient().newBuilder()
    .connectTimeout(3, SECONDS).readTimeout(5, SECONDS).callTimeout(8, SECONDS)
    .retryOnConnectionFailure(false).addInterceptor(BrotliInterceptor)
    .addInterceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", "ReSpool/1.0 (personal stock checker)").build())
    }.build())

class Poller(
    private val db: Database,
    private val fetch: (String) -> List<ShopVariant>,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: () -> Unit = { Thread.sleep(1000) },
) {
    private val stopKey = Key("RUN", "backoff")

    fun run(slot: Long, remaining: () -> Int): Outcome {
        if (slot % INTERVAL_MS != 0L || now() - slot !in 0..120_000L) return Outcome(reason = "late")
        try {
            db.commit(put(Key("RUN", "$slot"), null, slot, slot + DAY_MS))
        } catch (_: Conflict) {
            return Outcome(reason = "duplicate")
        }
        val configs = db.configs()
        check(configs.isNotEmpty()) { "No family configuration" }
        val heads = db.list("HEAD_INDEX").associate { it.key.sk to it.read<FamilyStatus>().slot }
        val enabled = configs.filter { it.enabled }.map { it.slug }.toSet()
        for (slug in heads.keys - enabled) {
            val row = db.get(headKey(slug)) ?: continue
            val head = row.read<Head>()
            val index = db.get(Key("HEAD_INDEX", slug)) ?: continue
            if (head.slot < slot) db.commit(put(row.key, row, Head(slot = slot, success = head.success, first = head.first)), remove(index))
        }
        val stop = db.get(stopKey)
        if ((stop?.read<Long>() ?: 0L) > now()) return Outcome(skipped = enabled.size, reason = "backoff")
        val accounts = db.list("USERS").associate { it.key.sk to it.read<Selection>() }
        val active = accounts.values.flatMap { selection ->
            val members = selection.groups.values.filter { it.enabled }.flatMap { it.members }.toSet()
            selection.watches.values.filter { it.enabled || it.id in members }.map { it.slug }
        }.toSet()
        val measured = mutableMapOf<String, Head>()
        val queue = enabled.sortedWith(compareBy<String> { it !in active }
            .thenBy { heads[it] ?: 0L })
        val result = Outcome(skipped = queue.size)
        var timeouts = 0
        var malformed = 0
        for ((i, slug) in queue.withIndex()) {
            if (i > 0) pause()
            if (remaining() < 16_000) {
                result.reason = "deadline"
                break
            }
            require(ShopParser.slug(slug) == slug)
            var error: String? = null
            var stopFor = 0L
            val variants = try {
                fetch(slug).also { timeouts = 0 }
            } catch (e: InterruptedIOException) {
                timeouts++
                error = "Zeitüberschreitung"
                emptyList()
            } catch (e: IOException) {
                timeouts = 0
                error = when (e) {
                    is ShopHttpException -> {
                        if (e.status in listOf(403, 429)) {
                            stopFor = maxOf(if (e.status == 403) DAY_MS else INTERVAL_MS, retryDelay(e.retryAfter, now()))
                        }
                        "HTTP ${e.status}"
                    }
                    is ShopDataException -> "Ungültige Shop-Daten"
                    else -> "Netzwerkfehler"
                }
                emptyList()
            } catch (_: IllegalArgumentException) {
                timeouts = 0
                error = "Ungültige Shop-Daten"
                emptyList()
            }
            malformed = if (error == "Ungültige Shop-Daten") malformed + 1 else 0
            if (malformed >= 3) stopFor = INTERVAL_MS
            if (stopFor > 0) db.commit(put(stopKey, stop, now() + stopFor))
            val head = record(slug, slot, now(), variants, error)
            measured[slug] = head
            result.skipped--
            if (error == null) result.done++ else result.failed++
            if (head.errors >= 3) result.repeatedErrors++
            if (stopFor > 0 || timeouts >= 3) {
                result.reason = if (stopFor > 0) "backoff" else "timeouts"
                break
            }
        }
        for ((sub, selection) in accounts) {
            val groups = selection.groups.values.filter { it.enabled }
            if (groups.isEmpty()) continue
            val key = Key("RUN", "groups#$sub")
            val previous = db.get(key)
            val old = previous?.read<GroupStates>() ?: GroupStates()
            if (old.slot >= slot) continue
            val states = mutableMapOf<String, Boolean>()
            val alerts = mutableMapOf<String, String>()
            for (group in groups) {
                val before = old.values[group.generation]
                val current = group.availability { id ->
                    val head = measured[selection.watches[id]?.slug]
                    if (head?.slot == slot && id in head.present) head.confirmed[id]?.let { it != 0 } else null
                }
                (current ?: before)?.let { states[group.generation] = it }
                if (before == false && current == true) alerts[group.id] = group.generation
            }
            if (states == old.values && alerts.isEmpty()) continue
            val state = put(key, previous, GroupStates(slot, states))
            if (alerts.isEmpty()) db.commit(state)
            else {
                val at = now()
                val job = Outbox("group", slot, at, alerts.keys.toList(), account = sub, generations = alerts)
                db.commit(state, put(Key("OUT", "$slot#groups#$sub"), null, job, at + INTERVAL_MS))
            }
        }
        return result
    }

    private data class GroupStates(val slot: Long = 0, val values: Map<String, Boolean> = emptyMap())

    fun record(slug: String, slot: Long, at: Long, variants: List<ShopVariant>, error: String?): Head {
        val key = headKey(slug)
        val row = db.get(key)
        val old = row?.read<Head>() ?: Head()
        if (old.slot >= slot) return old
        val known = old.confirmed.toMutableMap()
        val changes = old.changes.toMutableMap()
        val restocks = mutableListOf<ShopVariant>()
        val values = variants.associate { v ->
            val value = if (!v.available) 0 else v.quantity ?: AVAILABLE
            if (value != 0 && known[v.id] == 0) {
                restocks += v
                changes[v.id] = slot
            }
            if (value == 0) changes.remove(v.id)
            known[v.id] = value
            v.id to value
        }
        val today = dayStart(slot)
        val ids = known.keys.sorted()
        val point = Point(((slot - today) / INTERVAL_MS).toInt(), (at - slot).toInt(),
            if (error == null) ids.map { values[it] ?: MISSING } else emptyList(), error)
        val previous = old.block?.takeIf { it.startsWith("H#$today#") }?.let { db.get(Key(key.pk, it)) }
        val existing = previous?.read<Block>()
        val expires = today + 36 * DAY_MS
        val block = if (existing != null && existing.ids == ids) {
            put(previous.key, previous, existing.copy(points = existing.points + point), expires)
                .takeIf { it.data!!.size <= 3584 }
        } else null
        val history = block ?: put(Key(key.pk, "H#$today#$slot"), null, Block(today, ids, listOf(point)), expires)
        val head = Head(slot, true, if (error == null) at else old.success, known, values.keys, changes,
            history.key.sk, if (error == null) 0 else old.errors + 1, old.first.takeIf { it > 0 } ?: slot)
        if (variants.isNotEmpty()) {
            val catalog = db.get(catalogKey(slug))
            val meta = Variants(variants.map { it.copy(available = false, quantity = null) })
            if (catalog?.read<Variants>() != meta) db.commit(put(catalogKey(slug), catalog, meta))
        }
        val index = Key("HEAD_INDEX", slug)
        val writes = mutableListOf(put(key, row, head), history, put(index, db.get(index), FamilyStatus(slot, values.isNotEmpty())))
        if (restocks.isNotEmpty()) writes += put(Key("OUT", "$slot#$slug"), null,
            Outbox(slug, slot, at, restocks.map { it.id }), at + INTERVAL_MS)
        db.commit(*writes.toTypedArray())
        return head
    }
}
