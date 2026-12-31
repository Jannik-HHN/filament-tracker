package de.respool.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class ReSpoolStore(context: Context, version: Int = SCHEMA_VERSION) :
    SQLiteOpenHelper(context, "respool.db", null, version) {
    private val mutableWatches = MutableStateFlow<List<Watch>>(emptyList())
    val watches = mutableWatches.asStateFlow()

    private val json = com.google.gson.Gson()
    private val mutableGroups = MutableStateFlow<List<TrackingGroup>>(emptyList())
    val groups = mutableGroups.asStateFlow()

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE watches (
                id TEXT PRIMARY KEY, slug TEXT NOT NULL, product TEXT NOT NULL,
                label TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
                previous INTEGER, pending INTEGER NOT NULL DEFAULT 0, swatch TEXT
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                watch_id TEXT NOT NULL REFERENCES watches(id) ON DELETE CASCADE,
                time INTEGER NOT NULL, available INTEGER, quantity INTEGER, error TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX samples_watch_time ON samples(watch_id, time)")
        addServerColumns(db)
        addGroups(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (version in oldVersion until newVersion) {
            val migration = MIGRATIONS[version]
            if (migration == null) {
                recreate(db, "Keine Datenbankmigration von $version nach ${version + 1} vorhanden.")
                return
            }
            migration(db)
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        recreate(db, "Datenbank-Downgrade von $oldVersion nach $newVersion.")

    // Losing local history is preferable to a crash loop on every app start.
    private fun recreate(db: SQLiteDatabase, reason: String) {
        Log.w("ReSpool", "$reason Lokale Auswahl und Verlauf werden zurückgesetzt.")
        db.execSQL("DROP TABLE IF EXISTS samples")
        db.execSQL("DROP TABLE IF EXISTS watches")
        db.execSQL("DROP TABLE IF EXISTS tracking_groups")
        onCreate(db)
    }

    @Synchronized
    fun reload() {
        mutableWatches.value = readWatches()
        mutableGroups.value = readGroups()
    }

    @Synchronized
    fun readGroups() = readableDatabase.rawQuery("SELECT body FROM tracking_groups", null).use { rows ->
        buildList { while (rows.moveToNext()) add(json.fromJson(rows.getString(0), TrackingGroup::class.java)) }
    }

    private fun insertGroup(group: TrackingGroup) {
        writableDatabase.execSQL("INSERT INTO tracking_groups(id,body) VALUES(?,?)",
            arrayOf(group.id, json.toJson(group)))
    }

    @Synchronized
    fun editGroup(edit: GroupEdit, muteSingles: Boolean) {
        transaction {
            writableDatabase.delete("tracking_groups", "id=?", arrayOf(edit.id))
            edit.group?.let { group ->
                require(group.members.size >= 2 && group.members.all { id -> watches.value.any { it.id == id } })
                insertGroup(group)
                if (muteSingles) group.members.forEach { setEnabledInternal(it, false) }
            }
        }
        reload()
    }

    @Synchronized
    fun evaluateGroups(started: List<TrackingGroup>, samples: Map<String, Sample>,
        post: (TrackingGroup) -> Boolean, cancel: (String) -> Unit) {
        for (group in started) {
            if (!group.enabled || group !in groups.value) continue
            val available = group.availability { samples[it]?.available } ?: continue
            val id = arrayOf(group.id)
            val notify = readableDatabase.rawQuery(
                "SELECT previous, pending FROM tracking_groups WHERE id=?", id
            ).use { it.moveToFirst() && ((!it.isNull(0) && it.getInt(0) == 0) || it.getInt(1) == 1) }
            val pending = available && notify
            writableDatabase.update("tracking_groups", ContentValues().apply {
                put("previous", available)
                put("pending", pending)
            }, "id=?", id)
            if (!available) cancel(group.id)
            if (pending && post(group)) writableDatabase.execSQL("UPDATE tracking_groups SET pending=0 WHERE id=?", id)
        }
    }

    @Synchronized
    fun hasEnabledWatches(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM watches WHERE enabled=1 LIMIT 1", null).use { it.moveToFirst() } ||
            readGroups().any { it.enabled }

    private val expanded = mutableSetOf<String>()

    // Keep only the start time across UI reloads. Older sync pages can extend a streak.
    private val soldOutStarts = mutableMapOf<String, Long>()

    private fun serverSoldOutSince(id: String, latest: Sample?): Long? {
        if (latest?.available != false || latest.slot == null) return null
        return soldOutStarts.getOrPut(id) {
            var expected = requireNotNull(latest.slot)
            var since = latest.time
            readableDatabase.rawQuery(
                """SELECT slot, time, available FROM samples
                   WHERE watch_id=? AND slot < ? ORDER BY slot DESC""",
                arrayOf(id, latest.slot.toString())
            ).use { rows ->
                while (rows.moveToNext()) {
                    expected -= INTERVAL_MS
                    if (rows.getLong(0) != expected || rows.isNull(2) || rows.getInt(2) != 0) break
                    since = rows.getLong(1)
                }
            }
            since
        }
    }

    private fun expireSamples(cutoff: Long) {
        writableDatabase.delete("samples", "time < ?", arrayOf(cutoff.toString()))
        soldOutStarts.values.removeAll { it < cutoff }
    }

    @Synchronized
    fun showHistory(id: String, show: Boolean) {
        if (if (show) expanded.add(id) else expanded.remove(id)) reload()
    }

    private fun readWatches(): List<Watch> {
        val history = mutableMapOf<String, MutableList<Sample>>()
        // Look up one latest row per collapsed chart, even with 30 days of history.
        val all = if (expanded.isEmpty()) "synced IS NULL"
            else "synced IS NULL OR id IN (" + expanded.joinToString { "?" } + ")"
        readableDatabase.rawQuery(
            """WITH full_series AS (SELECT id FROM watches WHERE $all)
               SELECT watch_id, time, available, quantity, error, slot, id FROM samples
               WHERE watch_id IN (SELECT id FROM full_series)
               UNION ALL
               SELECT watch_id, time, available, quantity, error, slot, id FROM samples
               WHERE id IN (SELECT (SELECT id FROM samples WHERE watch_id=w.id
                   ORDER BY time DESC,id DESC LIMIT 1) FROM watches w
                   WHERE w.id NOT IN (SELECT id FROM full_series))
               ORDER BY watch_id, time, id""", expanded.toTypedArray()
        ).use { samples ->
            while (samples.moveToNext()) history.getOrPut(samples.getString(0)) { mutableListOf() }.add(
                Sample(samples.getLong(1),
                    if (samples.isNull(2)) null else samples.getInt(2) == 1,
                    if (samples.isNull(3)) null else samples.getInt(3),
                    samples.getString(4), if (samples.isNull(5)) null else samples.getLong(5))
            )
        }
        return readableDatabase.rawQuery(
            "SELECT id, slug, product, label, enabled, swatch, synced, admin_enabled, last_success FROM watches ORDER BY product, label", null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    add(Watch(id, cursor.getString(1), cursor.getString(2),
                        cursor.getString(3), cursor.getInt(4) == 1, history[id].orEmpty(),
                        Swatch.decode(cursor.getString(5)),
                        if (cursor.isNull(6)) null else cursor.getLong(6), cursor.getInt(7) == 1,
                        if (cursor.isNull(8)) null else cursor.getLong(8),
                        serverSoldOutSince(id, history[id]?.lastOrNull())))
                }
            }
        }
    }

    /** [swatches] is keyed by variant ID; known swatches also refresh already tracked variants. */
    @Synchronized
    fun select(variants: List<ShopVariant>, selected: Set<String>, swatches: Map<String, Swatch> = emptyMap()) {
        require(variants.isNotEmpty() && variants.map { it.slug }.distinct().size == 1)
        require(selected.all { id -> variants.any { it.id == id } })
        transaction {
            variants.forEach { variant ->
                val exists = writableDatabase.rawQuery(
                    "SELECT enabled FROM watches WHERE id=?", arrayOf(variant.id)
                ).use { if (it.moveToFirst()) it.getInt(0) == 1 else null }
                if (variant.id in selected && exists == null) {
                    writableDatabase.insertOrThrow("watches", null, ContentValues().apply {
                        put("id", variant.id)
                        put("slug", variant.slug)
                        put("product", variant.product)
                        put("label", variant.label)
                        put("swatch", swatches[variant.id]?.encode())
                    })
                } else if (exists != null) {
                    if (exists != (variant.id in selected)) setEnabledInternal(variant.id, variant.id in selected)
                    swatches[variant.id]?.let { setSwatchInternal(variant.id, it) }
                }
            }
        }
        reload()
    }

    @Synchronized
    fun setSwatches(swatches: Map<String, Swatch>) {
        if (swatches.isEmpty()) return
        transaction { swatches.forEach { (id, swatch) -> setSwatchInternal(id, swatch) } }
        reload()
    }

    private fun setSwatchInternal(id: String, swatch: Swatch) {
        writableDatabase.update("watches", ContentValues().apply { put("swatch", swatch.encode()) },
            "id=?", arrayOf(id))
    }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean) {
        setEnabledInternal(id, enabled)
        reload()
    }

    private fun setEnabledInternal(id: String, enabled: Boolean) {
        writableDatabase.update("watches", ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
            putNull("previous")
            put("pending", 0)
        }, "id=?", arrayOf(id))
    }

    @Synchronized
    fun remove(id: String) {
        require(readGroups().none { id in it.members })
        writableDatabase.delete("watches", "id=?", arrayOf(id))
        soldOutStarts.remove(id)
        reload()
    }

    @Synchronized
    fun record(id: String, sample: Sample) = recordAll(mapOf(id to sample))

    @Synchronized
    fun recordAll(samples: Map<String, Sample>) {
        if (samples.isEmpty()) return
        transaction {
            samples.forEach { (id, sample) -> recordInternal(id, sample) }
            expireSamples(samples.values.maxOf { it.time } - 30 * DAY_MS)
        }
        reload()
    }

    private fun recordInternal(id: String, sample: Sample) {
        val state = writableDatabase.rawQuery(
            "SELECT previous, pending, enabled FROM watches WHERE id=?", arrayOf(id)
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else if (cursor.getInt(2) == 0) {
                if (groups.value.none { it.enabled && id in it.members }) null else Pair(null, false)
            } else Pair(
                if (cursor.isNull(0)) null else cursor.getInt(0) == 1, cursor.getInt(1) == 1
            )
        } ?: return
        writableDatabase.insertOrThrow("samples", null, ContentValues().apply {
            put("watch_id", id)
            put("time", sample.time)
            put("available", sample.available?.let { if (it) 1 else 0 })
            put("quantity", sample.quantity)
            put("error", sample.error)
        })
        val available = sample.available
        if (available != null) {
            writableDatabase.update("watches", ContentValues().apply {
                put("previous", if (available) 1 else 0)
                put("pending", if (available &&
                    (state.second || shouldNotify(state.first, available))) 1 else 0)
            }, "id=?", arrayOf(id))
        }
    }

    @Synchronized
    fun deliverPending(id: String, post: (Watch) -> Boolean) {
        val pending = readableDatabase.rawQuery(
            "SELECT id FROM watches WHERE id=? AND enabled=1 AND previous=1 AND pending=1", arrayOf(id)
        ).use { it.moveToFirst() }
        if (!pending) return
        val watch = mutableWatches.value.firstOrNull { it.id == id } ?: return
        if (watch.latest?.available != true) return
        if (post(watch)) writableDatabase.execSQL("UPDATE watches SET pending=0 WHERE id=?", arrayOf(id))
    }

    @Synchronized
    fun mirror(selection: Selection, disabled: Set<String>) {
        transaction {
            val db = writableDatabase
            db.delete("tracking_groups", null, null)
            selection.groups.values.forEach(::insertGroup)
            val existing = db.rawQuery("SELECT id FROM watches", null).use { rows ->
                buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
            }
            soldOutStarts.keys.retainAll(selection.watches.keys)
            for (id in existing - selection.watches.keys) db.delete("watches", "id=?", arrayOf(id))
            for (sub in selection.watches.values) {
                val fields = ContentValues().apply {
                    put("id", sub.id)
                    put("slug", sub.slug)
                    put("product", sub.product)
                    put("label", sub.label)
                    put("enabled", sub.enabled)
                    put("admin_enabled", sub.slug !in disabled)
                    putNull("previous")
                    put("pending", 0)
                }
                if (sub.id in existing) db.update("watches", fields, "id=?", arrayOf(sub.id))
                else db.insertOrThrow("watches", null, fields)
            }
            db.execSQL("UPDATE watches SET synced=0 WHERE synced IS NULL")
        }
        reload()
    }

    @Synchronized
    fun applyPage(ids: List<String>, page: SyncPage) {
        transaction {
            val db = writableDatabase
            val insert = db.compileStatement("""INSERT OR REPLACE INTO samples
                (watch_id,time,available,quantity,error,slot) VALUES(?,?,?,?,?,?)""")
            insert.use {
                for (id in ids) {
                    val first = page.rows.minOfOrNull { it.time }
                    if (first != null) db.delete("samples", "watch_id=? AND slot IS NULL AND time>=?",
                        arrayOf(id, first.toString()))
                    for (row in page.rows) {
                        // Before a SKU first appeared in a successful block it had no observation.
                        if (row.error == null && id !in row.values) continue
                        val sample = row.sample(id)
                        it.clearBindings()
                        it.bindString(1, id)
                        it.bindLong(2, sample.time)
                        sample.available?.let { a -> insert.bindLong(3, if (a) 1L else 0L) }
                        sample.quantity?.let { q -> insert.bindLong(4, q.toLong()) }
                        sample.error?.let { e -> insert.bindString(5, e) }
                        it.bindLong(6, row.slot)
                        it.executeInsert()
                    }
                    val progress = ContentValues().apply {
                        put("last_success", page.lastSuccess)
                        put("admin_enabled", page.enabled)
                        if (page.before == null) put("synced", page.through)
                    }
                    db.update("watches", progress, "id=?", arrayOf(id))
                }
            }
            if (page.rows.isNotEmpty()) ids.forEach { soldOutStarts.remove(it) }
            expireSamples(page.serverTime - 30 * DAY_MS)
        }
        reload()
    }

    @Synchronized
    fun mayNotify(id: String, slug: String, at: Long): Boolean =
        readableDatabase.rawQuery("""SELECT 1 FROM watches WHERE id=? AND slug=? AND enabled=1 AND admin_enabled=1
            AND NOT EXISTS (SELECT 1 FROM samples WHERE watch_id=? AND time>=? AND available=0)""",
            arrayOf(id, slug, id, at.toString())).use { it.moveToFirst() }

    // FCM may start the process before the UI loads the watches into memory.
    @Synchronized
    fun notificationGroup(id: String, generation: String, slot: Long): TrackingGroup? {
        val group = readableDatabase.rawQuery("SELECT body FROM tracking_groups WHERE id=?", arrayOf(id)).use {
            if (!it.moveToFirst()) return null
            json.fromJson(it.getString(0), TrackingGroup::class.java)
        }
        if (!group.enabled || group.generation != generation || group.members.size !in 2..300) return null
        val args = group.members.toList() + slot.toString()
        val ids = group.members.joinToString { "?" }
        val valid = readableDatabase.rawQuery("""SELECT COUNT(*) FROM watches w
            WHERE w.id IN ($ids) AND w.admin_enabled=1 AND NOT EXISTS (
                SELECT 1 FROM samples s WHERE s.watch_id=w.id AND s.slot>=? AND s.available=0
            )""", args.toTypedArray()).use { it.moveToFirst() && it.getInt(0) == group.members.size }
        return group.takeIf { valid }
    }

    @Synchronized
    fun clearAccount() {
        transaction {
            writableDatabase.delete("tracking_groups", null, null)
            writableDatabase.delete("watches", null, null)
        }
        expanded.clear()
        soldOutStarts.clear()
        reload()
    }

    private inline fun transaction(action: () -> Unit) {
        writableDatabase.beginTransaction()
        try {
            action()
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
    }

    companion object {
        const val SCHEMA_VERSION = 4
        private fun addGroups(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE tracking_groups (id TEXT PRIMARY KEY, body TEXT NOT NULL,
                previous INTEGER, pending INTEGER NOT NULL DEFAULT 0)""")
        }
        private fun addServerColumns(db: SQLiteDatabase) {
            // Earlier versions also queued initial availability. Its origin cannot be reconstructed.
            db.execSQL("UPDATE watches SET pending=0 WHERE pending=1")
            db.execSQL("ALTER TABLE watches ADD COLUMN synced INTEGER")
            db.execSQL("ALTER TABLE watches ADD COLUMN admin_enabled INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE watches ADD COLUMN last_success INTEGER")
            db.execSQL("ALTER TABLE samples ADD COLUMN slot INTEGER")
            db.execSQL("CREATE UNIQUE INDEX sample_slot ON samples(watch_id, slot)")
            db.execSQL("CREATE INDEX samples_expiry ON samples(time)")
        }

        // Key = version to migrate from. Add an entry here whenever SCHEMA_VERSION is raised.
        private val MIGRATIONS: Map<Int, (SQLiteDatabase) -> Unit> = mapOf(
            3 to ::addGroups,
            2 to ::addServerColumns,
            1 to { db -> db.execSQL("ALTER TABLE watches ADD COLUMN swatch TEXT") },
        )
    }
}
