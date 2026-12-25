package com.expenseflow.data.local

import com.expenseflow.core.database.entity.BudgetEntity
import com.expenseflow.core.database.entity.CategoryEntity
import com.expenseflow.core.database.entity.ExpenseEntity
import com.expenseflow.core.database.entity.PendingTransactionEntity
import com.expenseflow.domain.model.Budget
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.model.PendingTransaction

fun CategoryEntity.toDomain(): Category = Category(
    id = id,
    name = name,
    icon = icon,
    color = color,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun Category.toEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    icon = icon,
    color = color,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun ExpenseEntity.toDomain(): Expense = Expense(
    id = id,
    clientUuid = clientUuid,
    title = title,
    amountCents = amountCents,
    categoryId = categoryId,
    merchant = merchant,
    expenseDate = expenseDate,
    notes = notes,
    source = source,
    transactionFingerprint = transactionFingerprint,
    createdAt = createdAt,
    updatedAt = updatedAt,
    serverVersion = serverVersion,
    deletedAt = deletedAt,
)

fun Expense.toEntity(): ExpenseEntity = ExpenseEntity(
    id = id,
    clientUuid = clientUuid,
    title = title,
    amountCents = amountCents,
    categoryId = categoryId,
    merchant = merchant,
    expenseDate = expenseDate,
    notes = notes,
    source = source,
    transactionFingerprint = transactionFingerprint,
    createdAt = createdAt,
    updatedAt = updatedAt,
    serverVersion = serverVersion,
    deletedAt = deletedAt,
)

fun BudgetEntity.toDomain(): Budget = Budget(
    id = id,
    amountCents = amountCents,
    month = month,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun PendingTransactionEntity.toDomain(): PendingTransaction = PendingTransaction(
    id = id,
    amountCents = amountCents,
    merchant = merchant,
    transactionDate = transactionDate,
    sourceApplication = sourceApplication,
    transactionReference = transactionReference,
    fingerprint = fingerprint,
    status = status,
    detectedAt = detectedAt,
    expiresAt = expiresAt,
)
