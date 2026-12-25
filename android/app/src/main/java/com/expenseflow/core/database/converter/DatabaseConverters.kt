package com.expenseflow.core.database.converter

import androidx.room.TypeConverter

enum class ExpenseSource {
    MANUAL,
    DETECTED,
}

enum class PendingTransactionStatus {
    PENDING,
    ADDED,
    DISMISSED,
}

enum class SyncState {
    PENDING_CREATE,
    PENDING_UPDATE,
    PENDING_DELETE,
    SYNCED,
    CONFLICT,
}

class DatabaseConverters {
    @TypeConverter
    fun fromExpenseSource(value: ExpenseSource): String = value.name

    @TypeConverter
    fun toExpenseSource(value: String): ExpenseSource = ExpenseSource.valueOf(value)

    @TypeConverter
    fun fromPendingStatus(value: PendingTransactionStatus): String = value.name

    @TypeConverter
    fun toPendingStatus(value: String): PendingTransactionStatus =
        PendingTransactionStatus.valueOf(value)

    @TypeConverter
    fun fromSyncState(value: SyncState): String = value.name

    @TypeConverter
    fun toSyncState(value: String): SyncState = SyncState.valueOf(value)
}
