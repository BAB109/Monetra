package com.expenseflow.feature.pending

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.domain.model.Expense
import com.expenseflow.domain.model.PendingTransaction
import com.expenseflow.domain.repository.PendingTransactionRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UntrackedTransactionsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakePendingRepository : PendingTransactionRepository {
        val backing = MutableStateFlow<List<PendingTransaction>>(emptyList())
        var dismissGate: CompletableDeferred<Unit>? = null
        var updateCalls = 0
        var shouldFailDismiss = false
        var promoteCalls = 0

        override fun observePendingTransactions(): Flow<List<PendingTransaction>> =
            backing.map { list -> list.filter { it.status == PendingTransactionStatus.PENDING } }

        override fun observePendingCount(): Flow<Int> =
            observePendingTransactions().map { it.size }

        override suspend fun recordPendingTransaction(
            amountCents: Long,
            merchant: String?,
            transactionDate: Long,
            sourceApplication: String,
            transactionReference: String?,
            fingerprint: String,
            expiresAt: Long,
        ): AppResult<PendingTransaction> = error("unused")

        override suspend fun promoteToExpense(
            pendingId: String,
            title: String,
            amountCents: Long,
            categoryId: String,
            merchant: String?,
            expenseDate: String,
            notes: String?,
        ): AppResult<Expense> {
            promoteCalls++
            error("Must never be called in Phase 8")
        }

        override suspend fun updateStatus(
            pendingId: String,
            expectedCurrentStatus: PendingTransactionStatus,
            newStatus: PendingTransactionStatus,
        ): AppResult<Unit> {
            updateCalls++
            dismissGate?.await()
            if (shouldFailDismiss) {
                return AppResult.Error(IllegalStateException("DB error"))
            }
            backing.value = backing.value.map {
                if (it.id == pendingId && it.status == expectedCurrentStatus) {
                    it.copy(status = newStatus)
                } else {
                    it
                }
            }
            return AppResult.Success(Unit)
        }

        override suspend fun deletePendingTransaction(pendingId: String): AppResult<Unit> = error("unused")
        override suspend fun clearAllPending(): AppResult<Int> = error("unused")
        override suspend fun deleteExpired(): AppResult<Int> = error("unused")
    }

    @Test
    fun `empty state is shown when no pending transactions exist`() = runTest {
        val repo = FakePendingRepository()
        val vm = UntrackedTransactionsViewModel(repo)
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect() }

        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertNull(vm.uiState.value.errorMessage)
        job.cancel()
    }

    @Test
    fun `transactions are sorted newest first with INR formatting and safe missing field fallbacks`() = runTest {
        val repo = FakePendingRepository()
        repo.backing.value = listOf(
            PendingTransaction(
                id = "old",
                amountCents = 45_050L,
                merchant = null,
                transactionDate = 0L,
                sourceApplication = "com.phonepe.app",
                transactionReference = null,
                fingerprint = "fp-1",
                status = PendingTransactionStatus.PENDING,
                detectedAt = 1_000L,
                expiresAt = 9_999L,
            ),
            PendingTransaction(
                id = "new",
                amountCents = 12_345_678L,
                merchant = "FreshMart",
                transactionDate = 1_766_650_000_000L,
                sourceApplication = "com.google.android.apps.nbu.paisa.user",
                transactionReference = "UTR123456",
                fingerprint = "fp-2",
                status = PendingTransactionStatus.PENDING,
                detectedAt = 2_000L,
                expiresAt = 9_999L,
            ),
        )

        val vm = UntrackedTransactionsViewModel(repo)
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect() }

        val items = vm.uiState.value.items
        assertEquals(listOf("new", "old"), items.map { it.id })
        assertEquals("₹1,23,456.78", items[0].formattedAmount)
        assertEquals("FreshMart", items[0].merchantLabel)
        assertEquals("₹450.50", items[1].formattedAmount)
        assertEquals("Unknown merchant", items[1].merchantLabel)
        assertEquals("Date unavailable", items[1].transactionDateLabel)
        job.cancel()
    }

    @Test
    fun `dismiss transitions status reactively, prevents double tap, and never creates expenses`() = runTest {
        val repo = FakePendingRepository().apply { dismissGate = CompletableDeferred() }
        repo.backing.value = listOf(
            PendingTransaction(
                id = "p1",
                amountCents = 10_000L,
                merchant = "Cafe",
                transactionDate = 1_766_650_000_000L,
                sourceApplication = "com.phonepe.app",
                transactionReference = "UTR1",
                fingerprint = "fp-1",
                status = PendingTransactionStatus.PENDING,
                detectedAt = 5_000L,
                expiresAt = 9_999L,
            ),
        )

        val vm = UntrackedTransactionsViewModel(repo)
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect() }

        assertEquals(1, vm.uiState.value.items.size)
        vm.requestDismiss("p1")
        assertEquals("p1", vm.uiState.value.pendingDismissId)

        vm.confirmDismiss()
        assertTrue(vm.uiState.value.isDismissing)
        vm.confirmDismiss() // repeated tap ignored

        repo.dismissGate?.complete(Unit)
        assertEquals(1, repo.updateCalls)
        assertEquals(0, repo.promoteCalls)
        assertFalse(vm.uiState.value.isDismissing)
        assertTrue(vm.uiState.value.items.isEmpty())
        assertEquals(PendingTransactionStatus.DISMISSED, repo.backing.value.first().status)
        job.cancel()
    }

    @Test
    fun `error state is surfaced when repository flow fails`() = runTest {
        val failingRepo = object : PendingTransactionRepository {
            override fun observePendingTransactions(): Flow<List<PendingTransaction>> =
                flow { throw IllegalStateException("Encrypted DB unavailable") }

            override fun observePendingCount(): Flow<Int> = MutableStateFlow(0)
            override suspend fun recordPendingTransaction(
                amountCents: Long,
                merchant: String?,
                transactionDate: Long,
                sourceApplication: String,
                transactionReference: String?,
                fingerprint: String,
                expiresAt: Long,
            ) = error("unused")

            override suspend fun promoteToExpense(
                pendingId: String,
                title: String,
                amountCents: Long,
                categoryId: String,
                merchant: String?,
                expenseDate: String,
                notes: String?,
            ) = error("unused")

            override suspend fun updateStatus(
                pendingId: String,
                expectedCurrentStatus: PendingTransactionStatus,
                newStatus: PendingTransactionStatus,
            ) = error("unused")

            override suspend fun deletePendingTransaction(pendingId: String) = error("unused")
            override suspend fun clearAllPending() = error("unused")
            override suspend fun deleteExpired() = error("unused")
        }

        val vm = UntrackedTransactionsViewModel(failingRepo)
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect() }

        assertFalse(vm.uiState.value.isLoading)
        assertNotNull(vm.uiState.value.errorMessage)
        assertEquals("Encrypted DB unavailable", vm.uiState.value.errorMessage)
        job.cancel()
    }
}
