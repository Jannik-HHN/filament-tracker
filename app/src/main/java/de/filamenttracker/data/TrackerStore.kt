package de.filamenttracker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class TrackerStore(context: Context) : SQLiteOpenHelper(context, "tracker.db", null, 1) {
    private val mutableWatches = MutableStateFlow<List<Watch>>(emptyList())
    val watches = mutableWatches.asStateFlow()

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE watches (
                id TEXT PRIMARY KEY, slug TEXT NOT NULL, product TEXT NOT NULL,
                label TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
                previous INTEGER, pending INTEGER NOT NULL DEFAULT 0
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
        error("Keine Datenbankmigration von $oldVersion nach $newVersion vorhanden.")
    }

    @Synchronized
    fun reload() {
        mutableWatches.value = readWatches()
    }

    private fun readWatches(): List<Watch> = readableDatabase.rawQuery(
        "SELECT id, slug, product, label, enabled FROM watches ORDER BY product, label", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val history = readableDatabase.rawQuery(
                    "SELECT time, available, quantity, error FROM samples WHERE watch_id=? ORDER BY time, id",
                    arrayOf(id)
                ).use { samples ->
                    buildList {
                        while (samples.moveToNext()) add(
                            Sample(samples.getLong(0),
                                if (samples.isNull(1)) null else samples.getInt(1) == 1,
                                if (samples.isNull(2)) null else samples.getInt(2),
                                samples.getString(3))
                        )
                    }
                }
                add(Watch(id, cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getInt(4) == 1, history))
            }
        }
    }

    @Synchronized
    fun select(variants: List<ShopVariant>, selected: Set<String>) {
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
                    })
                } else if (exists != null && exists != (variant.id in selected)) {
                    setEnabledInternal(variant.id, variant.id in selected)
                }
            }
        }
        reload()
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
    fun record(id: String, sample: Sample) {
        transaction {
            val state = writableDatabase.rawQuery(
                "SELECT previous, pending FROM watches WHERE id=? AND enabled=1", arrayOf(id)
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else Pair(
                    if (cursor.isNull(0)) null else cursor.getInt(0) == 1, cursor.getInt(1) == 1
                )
            } ?: return@transaction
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
            writableDatabase.delete("samples", "time < ?",
                arrayOf((sample.time - 30L * 24 * 60 * 60 * 1000).toString()))
        }
        reload()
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
}
