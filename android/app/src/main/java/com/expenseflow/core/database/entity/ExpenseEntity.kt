package com.expenseflow.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.expenseflow.core.database.converter.ExpenseSource

@Entity(
    tableName = "expenses",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["client_uuid"], unique = true),
        Index(value = ["transaction_fingerprint"], unique = true),
        Index(value = ["category_id"]),
        Index(value = ["expense_date", "created_at"]),
        Index(value = ["deleted_at"]),
    ],
)
data class ExpenseEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,

    @ColumnInfo(name = "client_uuid")
    val clientUuid: String,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "amount_cents")
    val amountCents: Long,

    @ColumnInfo(name = "category_id")
    val categoryId: String,

    @ColumnInfo(name = "merchant")
    val merchant: String?,

    @ColumnInfo(name = "expense_date")
    val expenseDate: String,

    @ColumnInfo(name = "notes")
    val notes: String?,

    @ColumnInfo(name = "source")
    val source: ExpenseSource,

    @ColumnInfo(name = "transaction_fingerprint")
    val transactionFingerprint: String?,

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,

    @ColumnInfo(name = "server_version")
    val serverVersion: Long?,

    @ColumnInfo(name = "deleted_at")
    val deletedAt: Long?,
)
