package com.expenseflow.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.expenseflow.core.database.converter.PendingTransactionStatus

@Entity(
    tableName = "pending_transactions",
    indices = [
        Index(value = ["fingerprint"], unique = true),
        Index(value = ["status", "detected_at"]),
        Index(value = ["expires_at"]),
    ],
)
data class PendingTransactionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,

    @ColumnInfo(name = "amount_cents")
    val amountCents: Long,

    @ColumnInfo(name = "merchant")
    val merchant: String?,

    @ColumnInfo(name = "transaction_date")
    val transactionDate: Long,

    @ColumnInfo(name = "source_application")
    val sourceApplication: String,

    @ColumnInfo(name = "transaction_reference")
    val transactionReference: String?,

    @ColumnInfo(name = "fingerprint")
    val fingerprint: String,

    @ColumnInfo(name = "status")
    val status: PendingTransactionStatus,

    @ColumnInfo(name = "detected_at")
    val detectedAt: Long,

    @ColumnInfo(name = "expires_at")
    val expiresAt: Long,
)
