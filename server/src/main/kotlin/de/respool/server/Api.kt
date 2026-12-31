package de.respool.server

import de.respool.data.*

val identifier = Regex("[A-Za-z0-9_-]{16,100}")
fun userKey(sub: String) = Key("USERS", sub)
fun deviceKey(sub: String, installation: String) = Key("DEV#$sub", installation)
fun ownerKey(fid: String) = Key("BINDING", fid)
data class Device(val registration: Registration, val since: Long)
data class Owner(val sub: String, val installation: String)
class Rejected(val status: Int) : RuntimeException()
private fun checkInput(valid: Boolean) { if (!valid) throw Rejected(400) }

class Api(private val db: Database, private val now: () -> Long = System::currentTimeMillis) {
    fun handle(sub: String, method: String, path: String, body: String): Any {
        checkInput(body.length <= 64 * 1024 && path.length <= 180)
        val route = "$method $path"
        return when {
            route == "GET $API/catalog" -> {
                val ready = db.list("HEAD_INDEX").filter { it.read<FamilyStatus>().ready }.map { it.key.sk }.toSet()
                Catalog(db.configs().map { Family(it.slug, it.name, it.enabled, it.enabled && it.slug in ready) })
            }
            route.startsWith("GET $API/catalog/") -> {
                val slug = path.substringAfter("/catalog/")
                if (db.configs().none { it.slug == slug && it.enabled }) throw Rejected(403)
                variants(slug)
            }
            route == "POST $API/family-requests" -> {
                val slug = ShopParser.slug(decode<Proposal>(body).slug)
                checkInput(slug.length <= 100)
                val key = Key("REQUEST", slug)
                if (db.get(key) == null) db.commit(put(key, null, Proposal(slug), now() + 30 * DAY_MS))
                Proposal(slug)
            }
            route == "GET $API/me" -> mapOf("sub" to sub)
            route == "GET $API/me/subscriptions" -> selection(sub)
            route == "PUT $API/me/subscriptions" -> update(sub, decode(body))
            route == "POST $API/me/sync" -> sync(sub, decode(body))
            path.startsWith("$API/me/devices/") && method in setOf("PUT", "DELETE") -> {
                val id = path.substringAfter("/devices/")
                checkInput(identifier.matches(id))
                bind(sub, id, if (method == "PUT") decode<Registration>(body) else null)
                emptyMap<String, String>()
            }
            else -> throw Rejected(404)
        }
    }

    private inline fun <reified T> decode(body: String): T =
        json.fromJson(body, T::class.java) ?: throw Rejected(400)

    private fun variants(slug: String): Variants {
        val head = db.get(headKey(slug))?.read<Head>() ?: throw Rejected(503)
        if (!head.enabled || head.present.isEmpty()) throw Rejected(503)
        val catalog = db.get(catalogKey(slug))?.read<Variants>() ?: throw Rejected(503)
        return Variants(catalog.variants.filter { it.id in head.present }.map {
            val value = head.confirmed.getValue(it.id)
            it.copy(available = value != 0, quantity = value.takeIf { q -> q >= 0 })
        })
    }

    fun selection(sub: String) = db.get(userKey(sub))?.read<Selection>() ?: Selection()

    fun update(sub: String, request: Changes): Selection {
        checkInput(identifier.matches(request.operation) && request.changes.size <= 300 &&
            (request.changes.isNotEmpty() || request.groupEdit != null))
        val row = db.get(userKey(sub))
        val current = row?.read<Selection>() ?: Selection()
        if (request.operation == current.operation) return current
        if (request.revision != current.revision) throw Conflict()
        val watches = current.watches.toMutableMap()
        val configs = db.configs()
        val active = configs.filter { it.enabled }.map { it.slug }.toSet()
        checkInput(request.changes.map { it.id }.distinct().size == request.changes.size)
        request.changes.groupBy { it.slug }.forEach { (slug, batch) ->
            val metadata by lazy { db.get(catalogKey(slug))?.read<Variants>()?.variants.orEmpty().associateBy { it.id } }
            val catalog by lazy { variants(slug).variants.associateBy { it.id } }
            batch.forEach { change ->
                checkInput(slug.length <= 100 && ShopParser.slug(slug) == slug &&
                    change.id.matches(Regex("[0-9]{1,40}")))
                val old = watches[change.id]
                val legacy = change.legacy
                checkInput(old == null || old.slug == slug)
                when {
                    change.enabled == null -> watches.remove(change.id)
                    old?.enabled == change.enabled -> Unit
                    old != null && change.enabled == false -> watches[change.id] = old.copy(enabled = false)
                    old == null && legacy != null -> {
                        // Never let an import grant a family permission to poll the shop.
                        checkInput(legacy.product.length in 1..160 && legacy.label.length in 1..320)
                        val key = Key("REQUEST", slug)
                        if (slug !in active && db.get(key) == null)
                            db.commit(put(key, null, Proposal(slug), now() + 30 * DAY_MS))
                        val v = metadata[change.id]
                        watches[change.id] = Subscription(slug, change.id, v?.product ?: legacy.product,
                            v?.label ?: legacy.label, change.enabled == true, now(), v?.colorUrl)
                    }
                    else -> {
                        if (slug !in active) throw Rejected(403)
                        val v = catalog[change.id] ?: throw Rejected(400)
                        watches[v.id] = Subscription(slug, v.id, v.product, v.label, change.enabled == true, now(), v.colorUrl)
                    }
                }
            }
        }
        checkInput(watches.size <= 300)
        val groups = current.groups.toMutableMap()
        request.groupEdit?.let { edit ->
            checkInput(identifier.matches(edit.id) && '-' in edit.id)
            val group = edit.group
            if (group == null) groups.remove(edit.id)
            else {
                checkInput(group.id == edit.id && group.name.isNotBlank() && group.name.length <= 80 &&
                    group.members.size in 2..300)
                groups[edit.id] = group.copy(name = group.name.trim(), generation = java.util.UUID.randomUUID().toString())
            }
        }
        checkInput(groups.values.all { watches.keys.containsAll(it.members) })
        val next = Selection(current.revision + 1, watches, request.operation, groups)
        val write = put(userKey(sub), row, next)
        checkInput(write.data!!.size < 390_000)
        db.commit(write)
        return next
    }

    fun bind(sub: String, installation: String, registration: Registration?) {
        val key = deviceKey(sub, installation)
        val owner = Owner(sub, installation)
        val previous = db.get(key)
        val old = previous?.read<Device>()
        val writes = mutableListOf<Write>()
        if (old != null && old.registration.fid != registration?.fid) {
            db.get(ownerKey(old.registration.fid))?.let {
                if (it.read<Owner>() == owner) writes += remove(it)
            }
        }
        if (registration == null) {
            if (previous == null) return
            writes += remove(previous)
        } else {
            checkInput(identifier.matches(registration.binding) && registration.fid.matches(Regex("[A-Za-z0-9_-]{10,256}")))
            val target = ownerKey(registration.fid)
            val index = db.get(target)
            val other = index?.read<Owner>()
            if (other == owner && old?.registration == registration) return
            if (other != null && other != owner) throw Conflict()
            if (index == null) writes += put(target, null, owner)
            writes += put(key, previous, Device(registration, now()))
        }
        db.commit(*writes.toTypedArray())
    }

    fun sync(sub: String, request: SyncRequest): SyncPage {
        val selection = selection(sub)
        if (selection.revision != request.revision) throw Conflict()
        val slug = request.slug
        val ids = selection.watches.values.filter { it.slug == slug }.map { it.id }.toSet()
        if (ids.isEmpty()) throw Rejected(403)
        val enabled = db.configs().any { it.slug == slug && it.enabled }
        val head = db.get(headKey(slug))?.read<Head>() ?: Head()
        val time = now()
        val through = if (request.through == 0L) head.slot else minOf(head.slot, request.through)
        val end = if (request.before == 0L) through + 1 else minOf(request.before, through + 1)
        val lower = maxOf(time - 30 * DAY_MS - INTERVAL_MS, request.after, head.first - 1)
        val from = maxOf(lower + 1, end - 7 * DAY_MS)
        val rows = if (from >= end) emptyList() else db.list("F#$slug",
            "H#${dayStart(from)}#", "H#${dayStart(end - 1)}#~")
            .flatMap { it.read<Block>().observations(ids) }
            .filter { it.slot in from until end && it.time >= time - 30 * DAY_MS }
        return SyncPage(time, selection.revision, through, from.takeIf { it > lower + 1 && it < end },
            head.success, enabled && head.enabled, rows)
    }
}
