package de.respool.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val SCHEMA_VERSION = 5

// Everything in this database can be restored from the signed-in account.
class ReSpoolStore(context: Context) : SQLiteOpenHelper(context, "respool.db", null, SCHEMA_VERSION) {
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
                swatch TEXT, synced INTEGER NOT NULL DEFAULT 0,
                admin_enabled INTEGER NOT NULL DEFAULT 1, last_success INTEGER
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE samples (
                watch_id TEXT NOT NULL REFERENCES watches(id) ON DELETE CASCADE,
                slot INTEGER NOT NULL, time INTEGER NOT NULL, available INTEGER, quantity INTEGER, error TEXT,
                PRIMARY KEY (watch_id, slot)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX samples_expiry ON samples(time)")
        db.execSQL("CREATE TABLE tracking_groups (id TEXT PRIMARY KEY, body TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = resetCache(db)
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = resetCache(db)

    private fun resetCache(db: SQLiteDatabase) {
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

    private val expanded = mutableSetOf<String>()

    // Keep only the start time across UI reloads. Older sync pages can extend a streak.
    private val soldOutStarts = mutableMapOf<String, Long>()

    private fun soldOutSince(id: String, latest: Sample?): Long? {
        if (latest?.available != false) return null
        return soldOutStarts.getOrPut(id) {
            var expected = latest.slot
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
        val expandedIds = expanded.joinToString { "?" }
        val filter = if (expanded.isEmpty()) "" else "s.watch_id IN ($expandedIds) OR"
        readableDatabase.rawQuery(
            """SELECT s.watch_id, s.time, s.available, s.quantity, s.error, s.slot
               FROM samples s WHERE $filter s.rowid IN (
                   SELECT (SELECT rowid FROM samples WHERE watch_id=w.id
                           ORDER BY slot DESC LIMIT 1) FROM watches w
               ) ORDER BY s.watch_id, s.time, s.slot""", expanded.toTypedArray()
        ).use { samples ->
            while (samples.moveToNext()) history.getOrPut(samples.getString(0)) { mutableListOf() }.add(
                Sample(samples.getLong(1),
                    if (samples.isNull(2)) null else samples.getInt(2) == 1,
                    if (samples.isNull(3)) null else samples.getInt(3),
                    samples.getString(4), samples.getLong(5))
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
                        cursor.getLong(6), cursor.getInt(7) == 1,
                        if (cursor.isNull(8)) null else cursor.getLong(8),
                        soldOutSince(id, history[id]?.lastOrNull())))
                }
            }
        }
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
                }
                if (sub.id in existing) db.update("watches", fields, "id=?", arrayOf(sub.id))
                else db.insertOrThrow("watches", null, fields)
            }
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
}
