package com.expenseflow.domain.model

import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.core.database.converter.PendingTransactionStatus

data class Category(
    val id: String,
    val name: String,
    val icon: String,
    val color: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

data class Expense(
    val id: String,
    val clientUuid: String,
    val title: String,
    val amountCents: Long,
    val categoryId: String,
    val merchant: String?,
    val expenseDate: String,
    val notes: String?,
    val source: ExpenseSource,
    val transactionFingerprint: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val serverVersion: Long?,
    val deletedAt: Long?,
)

data class Budget(
    val id: String,
    val amountCents: Long,
    val month: String,
    val createdAt: Long,
    val updatedAt: Long,
)

data class PendingTransaction(
    val id: String,
    val amountCents: Long,
    val merchant: String?,
    val transactionDate: Long,
    val sourceApplication: String,
    val transactionReference: String?,
    val fingerprint: String,
    val status: PendingTransactionStatus,
    val detectedAt: Long,
    val expiresAt: Long,
)
