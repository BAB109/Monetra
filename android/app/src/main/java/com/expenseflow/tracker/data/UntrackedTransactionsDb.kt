package com.expenseflow.tracker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class UntrackedTransactionsDb(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_TX (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_package TEXT NOT NULL,
                title TEXT NOT NULL,
                amount REAL NOT NULL,
                raw_text TEXT NOT NULL,
                detected_at INTEGER NOT NULL,
                status TEXT NOT NULL DEFAULT 'untracked'
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_TX")
        onCreate(db)
    }

    fun insert(tx: UntrackedTransaction): Long {
        val values = ContentValues().apply {
            put("source_package", tx.sourcePackage)
            put("title", tx.title)
            put("amount", tx.amount)
            put("raw_text", tx.rawText)
            put("detected_at", tx.detectedAt)
            put("status", tx.status)
        }
        return writableDatabase.insert(TABLE_TX, null, values)
    }

    fun getUntracked(): List<UntrackedTransaction> {
        val list = mutableListOf<UntrackedTransaction>()
        val cursor = readableDatabase.query(
            TABLE_TX,
            null,
            "status = ?",
            arrayOf(UntrackedTransaction.STATUS_UNTRACKED),
            null,
            null,
            "detected_at DESC, id DESC"
        )
        cursor.use {
            while (it.moveToNext()) {
                list.add(
                    UntrackedTransaction(
                        id = it.getLong(it.getColumnIndexOrThrow("id")),
                        sourcePackage = it.getString(it.getColumnIndexOrThrow("source_package")),
                        title = it.getString(it.getColumnIndexOrThrow("title")),
                        amount = it.getDouble(it.getColumnIndexOrThrow("amount")),
                        rawText = it.getString(it.getColumnIndexOrThrow("raw_text")),
                        detectedAt = it.getLong(it.getColumnIndexOrThrow("detected_at")),
                        status = it.getString(it.getColumnIndexOrThrow("status"))
                    )
                )
            }
        }
        return list
    }

    fun updateStatus(id: Long, status: String) {
        val values = ContentValues().apply { put("status", status) }
        writableDatabase.update(TABLE_TX, values, "id = ?", arrayOf(id.toString()))
    }

    companion object {
        private const val DB_NAME = "expenseflow_untracked.db"
        private const val DB_VERSION = 1
        private const val TABLE_TX = "untracked_transactions"
    }
}
