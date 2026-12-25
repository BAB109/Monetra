package com.expenseflow.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.expenseflow.core.database.converter.SyncState

@Entity(
    tableName = "sync_metadata",
    indices = [
        Index(value = ["sync_state"]),
        Index(value = ["remote_expense_id"]),
    ],
)
data class SyncMetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "local_expense_id")
    val localExpenseId: String,

    @ColumnInfo(name = "remote_expense_id")
    val remoteExpenseId: Long?,

    @ColumnInfo(name = "sync_state")
    val syncState: SyncState,

    @ColumnInfo(name = "last_synced_server_version")
    val lastSyncedServerVersion: Long?,

    @ColumnInfo(name = "deleted_at")
    val deletedAt: Long?,

    @ColumnInfo(name = "pending_idempotency_key")
    val pendingIdempotencyKey: String?,

    @ColumnInfo(name = "retry_count")
    val retryCount: Int,

    @ColumnInfo(name = "conflict_server_payload")
    val conflictServerPayload: String?,
)
