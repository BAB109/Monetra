package com.expenseflow.detection

import com.expenseflow.detection.model.ExtractedTransaction
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory handoff interface for validated outgoing transactions.
 * Phase 6 keeps this strictly in-memory; Phase 7+ connects duplicate detection and pending storage.
 */
interface ExtractedTransactionSink {
    suspend fun onTransactionExtracted(transaction: ExtractedTransaction)
}

@Singleton
class NoOpExtractedTransactionSink @Inject constructor() : ExtractedTransactionSink {
    override suspend fun onTransactionExtracted(transaction: ExtractedTransaction) {
        // Intentionally in-memory no-op for Phase 6.
    }
}
