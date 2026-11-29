package ca.transitpocket.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ca.transitpocket.core.Stop

/** User choices are never stored inside a replaceable schedule generation. */
class UserStore(context: Context) : SQLiteOpenHelper(context, "user-state.sqlite", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE saved(stop_id TEXT PRIMARY KEY,code TEXT NOT NULL,name TEXT NOT NULL)"
        )
        db.execSQL("CREATE TABLE choices(key TEXT PRIMARY KEY,value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported user schema migration")

    fun saved(): List<Stop> =
        readableDatabase
            .rawQuery("SELECT stop_id,code,name FROM saved ORDER BY name,stop_id", null)
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(Stop(c.getString(0), c.getString(1), c.getString(2)))
                }
            }

    fun save(stop: Stop) {
        writableDatabase.insertOrThrow(
            "saved",
            null,
            ContentValues().apply {
                put("stop_id", stop.id)
                put("code", stop.code)
                put("name", stop.name)
            },
        )
    }

    fun remove(id: String) {
        writableDatabase.delete("saved", "stop_id=?", arrayOf(id))
    }

    fun value(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM choices WHERE key=?", arrayOf(key)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun set(key: String, value: String?) {
        if (value == null) writableDatabase.delete("choices", "key=?", arrayOf(key))
        else
            writableDatabase.insertWithOnConflict(
                "choices",
                null,
                ContentValues().apply {
                    put("key", key)
                    put("value", value)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
    }
}
