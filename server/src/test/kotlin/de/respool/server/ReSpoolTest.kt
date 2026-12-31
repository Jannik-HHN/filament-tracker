package de.respool.server

import de.respool.data.*
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.UUID

class Memory : Database {
    val items = mutableMapOf<Key, Row>()
    var config = listOf(Config("pla", "PLA", true))
    override fun configs() = config
    override fun list(pk: String, from: String, to: String) =
        items.values.filter { it.key.pk == pk && it.key.sk in from..to }.sortedBy { it.key.sk }
    override fun get(key: Key) = items[key]
    override fun commit(vararg writes: Write) {
        if (writes.any { (items[it.key]?.version ?: 0) != it.expected }) throw Conflict()
        writes.forEach { w ->
            if (w.data == null) items.remove(w.key)
            else items[w.key] = Row(w.key, w.expected + 1, w.data)
        }
    }
}

class ReSpoolTest {
    private val db = Memory()
    private var time = 20_000 * DAY_MS
    private val api = Api(db) { time }
    private val sku = ShopVariant("123", "pla", "PLA", "Weiß", false, 0)
    private val poller = Poller(db, { listOf(sku) }, { time }, {})
    private fun sample(available: Boolean?) {
        time += INTERVAL_MS
        if (available == null) poller.record("pla", time, time, emptyList(), "Fehler")
        else poller.record("pla", time, time, listOf(sku.copy(available = available, quantity = if (available) 3 else 0)), null)
    }
    private fun subscribe(sub: String, enabled: Boolean = true) {
        api.update(sub, Changes(api.selection(sub).revision, UUID.randomUUID().toString(),
            listOf(Change("pla", "123", enabled))))
        api.bind(sub, "phone", Registration("firebase-id-$sub", "installation-uuid-$sub", true))
    }

    @Test fun groupRestockRequiresOneCompleteRoundAndOnlyGoesToItsOwner() {
        val other = sku.copy(id = "456", slug = "pla-palette")
        db.config += Config(other.slug, "Palette", true)
        var a = true
        var b: Boolean? = true
        val checker = Poller(db, { slug ->
            val item = if (slug == sku.slug) sku else other
            val available = if (slug == sku.slug) a else b ?: throw java.io.IOException()
            listOf(item.copy(available = available, quantity = if (available) 2 else 0))
        }, { time }, {})
        val sent = mutableListOf<Alert>()
        val dispatcher = Dispatcher(db, { sent += it; Delivery.Ok }, { time })
        fun run() {
            time += INTERVAL_MS
            checker.run(time) { 90_000 }
            dispatcher.run { 45_000 }
        }
        run()
        val id = UUID.randomUUID().toString()
        val group = TrackingGroup(id, "Einkauf", setOf(sku.id, other.id))
        for (sub in listOf("anna", "otto")) {
            subscribe(sub, false)
            api.update(sub, Changes(1, UUID.randomUUID().toString(), listOf(Change(other.slug, other.id, false)),
                GroupEdit(id, group.copy(enabled = sub == "anna"))))
        }
        run()
        a = false
        run()
        a = true
        b = null
        run()
        assertTrue(sent.isEmpty())
        b = true
        run()
        run()
        assertEquals(id, sent.single().watch.id)
        assertEquals("firebase-id-anna", sent.single().target.fid)
        b = false
        run()
        b = true
        run()
        assertEquals(2, sent.size)
        assertThrows(Rejected::class.java) {
            api.update("anna", Changes(2, UUID.randomUUID().toString(), listOf(Change(other.slug, other.id, null))))
        }
    }

    @Test fun overlappingGroupsReuseMeasurementsAndEditingInvalidatesQueuedAlerts() {
        var fetches = 0
        var available = false
        val checker = Poller(db, {
            fetches++
            listOf("1", "2", "3").map { id ->
                sku.copy(id = id, available = available, quantity = if (available) 3 else 0)
            }
        }, { time }, {})
        fun run(stock: Boolean) {
            time += INTERVAL_MS
            available = stock
            checker.run(time) { 90_000 }
        }
        run(false)
        val a = TrackingGroup(UUID.randomUUID().toString(), "A", setOf("1", "2"))
        val b = TrackingGroup(UUID.randomUUID().toString(), "B", setOf("2", "3"))
        fun save(group: TrackingGroup, changes: List<Change> = emptyList()) =
            api.update("buyer", Changes(api.selection("buyer").revision, UUID.randomUUID().toString(),
                changes, GroupEdit(group.id, group)))
        save(a, listOf("1","2","3").map { Change("pla", it, false) })
        save(b)
        api.bind("buyer", "phone", Registration("firebase-id-buyer", "installation-uuid-buyer", true))
        run(false)
        val baseline = db.get(Key("RUN", "groups#buyer"))!!
        run(false)
        assertEquals(baseline.version, db.get(baseline.key)!!.version)
        run(true)
        assertEquals(4, fetches)
        assertEquals(1, db.list("OUT").count { it.read<Outbox>().account == "buyer" })
        save(a.copy(enabled = false))
        save(a)
        val sent = mutableListOf<String>()
        val dispatcher = Dispatcher(db, { sent += it.watch.id; Delivery.Ok }, { time })
        dispatcher.run { 45_000 }
        run(true)
        dispatcher.run { 45_000 }
        assertEquals(listOf(b.id), sent)
    }

    @Test fun legacySelectionWithoutGroupFieldKeepsItsWatches() {
        val key = userKey("anna")
        val sub = Subscription("pla", "123", "PLA", "Weiß", true, time)
        db.commit(put(key, null, mapOf("revision" to 7, "watches" to mapOf("123" to sub), "operation" to "old")))
        val selection = api.selection("anna")
        assertEquals(sub, selection.watches["123"])
        assertTrue(selection.groups.isEmpty())
        assertFalse(api.update("anna", Changes(7, UUID.randomUUID().toString(),
            listOf(Change("pla", "123", false)))).watches.getValue("123").enabled)
    }

    @Test fun thresholdsAndRotation() {
        db.config = (1..9).map { Config("pla-$it", "PLA", true) }
        var count = 0
        val checker = Poller(db, {
            if (++count != 3) throw SocketTimeoutException()
            listOf(sku.copy(slug = it))
        }, { time }, {})
        val stats = checker.run(time) { 90_000 }
        assertEquals(6, count)
        assertEquals(3, stats.skipped)
        assertEquals("timeouts", stats.reason)
        assertEquals("duplicate", checker.run(time) { 90_000 }.reason)
        time += INTERVAL_MS
        assertEquals("deadline", checker.run(time) { 9_000 }.reason)
        time += INTERVAL_MS
        assertEquals(3, checker.run(time) { 90_000 }.failed)
        assertNotNull(db.get(headKey("pla-9")))
    }

    @Test fun sameDeviceReceivesDifferentRestocksSixHoursApart() {
        val birch = ShopVariant("456", "pla-wood", "PLA Wood", "Klassische Birke", false, 0)
        db.config += Config(birch.slug, birch.product, true)
        sample(false)
        poller.record(birch.slug, time, time, listOf(birch), null)
        subscribe("anna")
        api.update("anna", Changes(api.selection("anna").revision, UUID.randomUUID().toString(),
            listOf(Change(birch.slug, birch.id, true))))
        val sent = mutableListOf<Alert>()
        val dispatch = Dispatcher(db, { sent += it; Delivery.Ok }, { time })
        sample(true)
        val first = time
        dispatch.run { 45_000 }
        repeat(36) { index ->
            time += INTERVAL_MS
            val variant = if (index == 35) birch.copy(available = true, quantity = 1) else birch
            poller.record(birch.slug, time, time, listOf(variant), null)
            dispatch.run { 45_000 }
        }
        assertEquals(listOf(sku.id, birch.id), sent.map { it.watch.id })
        assertEquals(listOf(first, first + 6 * 60 * 60_000L), sent.map { it.at })
        assertEquals(sent.first().target, sent.last().target)
    }

    @Test fun separateRecipientsAndHistory() {
        sample(false)
        repeat(5) { subscribe("user$it", it != 0) }
        sample(null)
        sample(true)
        val sent = mutableListOf<String>()
        val dispatch = Dispatcher(db, { sent += it.target.fid; Delivery.Ok }, { time })
        dispatch.run { 45_000 }
        dispatch.run { 45_000 }
        assertEquals((1..4).map { "firebase-id-user$it" }, sent)
        sample(null)
        sample(true)
        assertTrue(db.list("OUT").isEmpty())
        val rows = api.sync("user1", SyncRequest("pla", 1)).rows.map { it.sample("123") }
        assertEquals(listOf(false, null, true, null, true), rows.map { it.available })
        assertThrows(Rejected::class.java) { api.sync("stranger", SyncRequest("pla", 0)) }
        assertThrows(Conflict::class.java) { api.update("user1", Changes(0, UUID.randomUUID().toString(),
            listOf(Change("pla", "123", false)))) }
    }

    @Test fun noInitialOrReactivationAlert() {
        sample(true)
        assertTrue(db.list("OUT").isEmpty())
        sample(false)
        db.config = db.config.map { it.copy(enabled = false) }
        time += INTERVAL_MS
        poller.run(time) { 90_000 }
        db.config = db.config.map { it.copy(enabled = true) }
        sample(true)
        assertTrue(db.list("OUT").isEmpty())
    }

    @Test fun retryChecksPauseAndExpiry() {
        sample(false)
        subscribe("anna")
        subscribe("ben")
        sample(true)
        var calls = 0
        val sender = Dispatcher(db, { calls++; Delivery.Retry(0) }, { time })
        sender.run { 40_000 }
        subscribe("ben", false)
        sender.run { 40_000 }
        assertEquals(2, calls)
        time += 60_000
        sender.run { 40_000 }
        assertEquals(3, calls)
        time += INTERVAL_MS
        sender.run { 40_000 }
        assertTrue(db.list("OUT").isEmpty())
        assertEquals(3, calls)
    }

    @Test fun syncAcrossDayAndPageBoundary() {
        sample(false)
        subscribe("reader")
        time += 8 * DAY_MS
        sample(true)
        val first = api.sync("reader", SyncRequest("pla", 1))
        assertEquals(true, first.rows.single().sample("123").available)
        val second = api.sync("reader", SyncRequest("pla", 1, through = first.through, before = first.before!!))
        assertEquals(false, second.rows.single().sample("123").available)
    }

    @Test fun monthOfHistoryUsesStablePagesAndOnlyNewDataOnNextSync() {
        sample(false)
        subscribe("reader")
        val start = time
        repeat(30) {
            time += DAY_MS - INTERVAL_MS
            sample(false)
        }
        val expected = (0..30).map { start + it * DAY_MS }
        val seen = mutableListOf<Long>()
        var page = api.sync("reader", SyncRequest("pla", 1))
        val through = page.through
        do {
            seen += page.rows.map { it.slot }
            val before = page.before ?: break
            page = api.sync("reader", SyncRequest("pla", 1, through = through, before = before))
        } while (true)
        assertEquals(expected, seen.sorted())
        assertTrue(api.sync("reader", SyncRequest("pla", 1, after = through)).rows.isEmpty())
        sample(true)
        assertEquals(listOf(time), api.sync("reader", SyncRequest("pla", 1, after = through)).rows.map { it.slot })
        assertTrue(api.sync("reader", SyncRequest("pla", 1, through = through)).rows.all { it.slot <= through })
    }

    @Test fun legacyImportCannotEnableAFamily() {
        sample(false)
        val edits = listOf(Change("pla", "123", true),
            Change("tpu", "456", false, LegacyLabel("TPU", "Blue")))
        val request = Changes(0, UUID.randomUUID().toString(), edits)
        val selection = api.update("person", request)
        assertEquals(selection, api.update("person", request))
        assertEquals(false, selection.watches["456"]!!.enabled)
        assertNotNull(db.get(Key("REQUEST", "tpu")))
        assertFalse(api.sync("person", SyncRequest("tpu", 1)).enabled)
        assertThrows(Rejected::class.java) {
            api.update("person", Changes(1, UUID.randomUUID().toString(), listOf(Change("tpu", "456", true))))
        }
    }
}
