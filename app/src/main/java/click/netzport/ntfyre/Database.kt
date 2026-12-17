package click.netzport.ntfyre

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** The rows as they are kept, each as the JSON of [Codec]; settings by name. */
class StoredRows(
    val topics: List<String>,
    val alerts: List<String>,
    val events: List<String>,
    val settings: Map<String, String>,
)

/** Where the state is kept. Writing is synchronous: when [apply] returns, the change is on disk. */
interface StateStorage {
    /** What is stored, or null if nothing has been stored yet. */
    fun read(): StoredRows?

    /** Carries out [ops] all or none. */
    fun apply(ops: List<Op>)
}

/** The state in the app's own SQLite database: one row per topic, alert and event, and a table of settings. */
class SqliteStorage(context: Context, name: String = "ntfyre.db") : StateStorage {
    private class Helper(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE topics (key TEXT PRIMARY KEY, pos INTEGER NOT NULL, json TEXT NOT NULL)")
            db.execSQL("CREATE TABLE alerts (key TEXT PRIMARY KEY, pos INTEGER NOT NULL, json TEXT NOT NULL)")
            db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, json TEXT NOT NULL)")
            db.execSQL("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        }

        // Version 1 is the first; later versions add their steps here.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private val db = Helper(context.applicationContext, name).writableDatabase

    private fun column(table: String, column: String, order: String): List<String> =
        db.query(table, arrayOf(column), null, null, null, null, order).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    override fun read(): StoredRows? {
        val settings = db.query("settings", arrayOf("key", "value"), null, null, null, null, null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
        }
        if (Changes.SCHEMA !in settings) return null
        return StoredRows(column("topics", "json", "pos"), column("alerts", "json", "pos"), column("events", "json", "id"), settings)
    }

    @Synchronized
    override fun apply(ops: List<Op>) {
        if (ops.isEmpty()) return
        db.beginTransaction()
        try {
            ops.forEach { op ->
                when (op) {
                    is Op.Clear -> listOf("topics", "alerts", "events", "settings").forEach { db.delete(it, null, null) }
                    is Op.Put -> db.insertWithOnConflict(
                        op.table, null,
                        ContentValues().apply { put("key", op.key); put("pos", op.pos); put("json", op.json) },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                    is Op.Delete -> db.delete(op.table, "key = ?", arrayOf(op.key))
                    is Op.DropEvents -> db.execSQL("DELETE FROM events WHERE id IN (SELECT id FROM events ORDER BY id LIMIT ?)", arrayOf<Any>(op.count))
                    is Op.AddEvent -> db.insert("events", null, ContentValues().apply { put("json", op.json) })
                    is Op.Setting -> db.insertWithOnConflict(
                        "settings", null,
                        ContentValues().apply { put("key", op.key); put("value", op.value) },
                        SQLiteDatabase.CONFLICT_REPLACE,
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
