package com.expenseflow.core.database

import androidx.room.migration.Migration

object DatabaseMigrations {
    /**
     * Ordered list of incremental Room migrations.
     * Never use fallbackToDestructiveMigration().
     */
    val ALL_MIGRATIONS: Array<Migration> = emptyArray()
}
