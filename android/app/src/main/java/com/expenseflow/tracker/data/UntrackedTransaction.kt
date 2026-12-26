package com.expenseflow.tracker.data

data class UntrackedTransaction(
    val id: Long = 0L,
    val sourcePackage: String,
    val title: String,
    val amount: Double,
    val rawText: String,
    val detectedAt: Long,
    val status: String = STATUS_UNTRACKED
) {
    companion object {
        const val STATUS_UNTRACKED = "untracked"
        const val STATUS_TRACKED = "tracked"
        const val STATUS_DISMISSED = "dismissed"
    }
}
