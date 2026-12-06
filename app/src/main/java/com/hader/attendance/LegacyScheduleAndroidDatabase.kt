package com.hader.attendance

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase

/** Android adapter for the unregistered Schema 4 scheduling migration draft. */
internal class LegacyScheduleAndroidDatabase(
    private val database: SupportSQLiteDatabase,
) : LegacyScheduleV4.Database {
    override fun inTransaction(): Boolean = database.inTransaction()

    override fun execute(sql: String, vararg bindings: Any?) {
        if (bindings.isEmpty()) database.execSQL(sql) else database.execSQL(sql, bindings)
    }

    override fun number(sql: String, vararg bindings: String): Long =
        database.query(SimpleSQLiteQuery(sql, bindings)).use { cursor ->
            check(cursor.moveToFirst()) { "Expected a scalar migration result" }
            cursor.getLong(0)
        }

    override fun forEach(sql: String, bindings: List<String>, visit: (LegacyScheduleV4.Row) -> Unit) {
        database.query(SimpleSQLiteQuery(sql, bindings.toTypedArray())).use { cursor ->
            val row = object : LegacyScheduleV4.Row {
                override fun text(index: Int): String = checkNotNull(cursor.getString(index))
            }
            while (cursor.moveToNext()) visit(row)
        }
    }
}
