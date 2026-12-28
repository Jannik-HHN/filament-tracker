package de.filamenttracker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class TrackerStore(context: Context, version: Int = SCHEMA_VERSION) :
    SQLiteOpenHelper(context, "tracker.db", null, version) {
    private val mutableWatches = MutableStateFlow<List<Watch>>(emptyList())
    val watches = mutableWatches.asStateFlow()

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
        Log.w("FilamentTracker", "$reason Lokale Auswahl und Verlauf werden zurückgesetzt.")
        db.execSQL("DROP TABLE IF EXISTS samples")
        db.execSQL("DROP TABLE IF EXISTS watches")
        onCreate(db)
    }

    @Synchronized
    fun reload() {
        mutableWatches.value = readWatches()
    }

    @Synchronized
    fun hasEnabledWatches(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM watches WHERE enabled=1 LIMIT 1", null).use { it.moveToFirst() }

    private fun readWatches(): List<Watch> {
        val history = mutableMapOf<String, MutableList<Sample>>()
        readableDatabase.rawQuery(
            "SELECT watch_id, time, available, quantity, error FROM samples ORDER BY watch_id, time, id", null
        ).use { samples ->
            while (samples.moveToNext()) history.getOrPut(samples.getString(0)) { mutableListOf() }.add(
                Sample(samples.getLong(1),
                    if (samples.isNull(2)) null else samples.getInt(2) == 1,
                    if (samples.isNull(3)) null else samples.getInt(3),
                    samples.getString(4))
            )
        }
        return readableDatabase.rawQuery(
            "SELECT id, slug, product, label, enabled, swatch FROM watches ORDER BY product, label", null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    add(Watch(id, cursor.getString(1), cursor.getString(2),
                        cursor.getString(3), cursor.getInt(4) == 1, history[id].orEmpty(),
                        Swatch.decode(cursor.getString(5))))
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
        writableDatabase.delete("watches", "id=?", arrayOf(id))
        reload()
    }

    @Synchronized
    fun record(id: String, sample: Sample) = recordAll(mapOf(id to sample))

    @Synchronized
    fun recordAll(samples: Map<String, Sample>) {
        if (samples.isEmpty()) return
        transaction {
            samples.forEach { (id, sample) -> recordInternal(id, sample) }
            writableDatabase.delete("samples", "time < ?",
                arrayOf((samples.values.maxOf { it.time } - 30L * 24 * 60 * 60 * 1000).toString()))
        }
        reload()
    }

    private fun recordInternal(id: String, sample: Sample) {
        val state = writableDatabase.rawQuery(
            "SELECT previous, pending FROM watches WHERE id=? AND enabled=1", arrayOf(id)
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else Pair(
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
        if (sample.available != null) {
            writableDatabase.update("watches", ContentValues().apply {
                put("previous", if (sample.available) 1 else 0)
                put("pending", if (sample.available &&
                    (state.second || shouldNotify(state.first, sample.available))) 1 else 0)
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
        const val SCHEMA_VERSION = 2
        // Key = version to migrate from. Add an entry here whenever SCHEMA_VERSION is raised.
        private val MIGRATIONS: Map<Int, (SQLiteDatabase) -> Unit> = mapOf(
            1 to { db -> db.execSQL("ALTER TABLE watches ADD COLUMN swatch TEXT") },
        )
    }
}
