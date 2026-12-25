package com.expenseflow.feature.pending

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.data.repository.PendingTransactionRepositoryImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UntrackedTransactionsInstrumentationTest {

    private lateinit var db: ExpenseFlowDatabase
    private lateinit var pendingRepo: PendingTransactionRepositoryImpl

    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }
    private val clock = object : Clock {
        var now = 1_000L
        override fun nowEpochMillis(): Long = now++
    }
    private val uuidProvider = object : UuidProvider {
        override fun randomUuid(): String = UUID.randomUUID().toString()
    }

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        db = Room.inMemoryDatabaseBuilder(context, ExpenseFlowDatabase::class.java)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .addCallback(ExpenseFlowDatabase.INTEGRITY_CALLBACK)
            .build()

        pendingRepo = PendingTransactionRepositoryImpl(
            database = db,
            pendingTransactionDao = db.pendingTransactionDao(),
            expenseDao = db.expenseDao(),
            syncMetadataDao = db.syncMetadataDao(),
            uuidProvider = uuidProvider,
            clock = clock,
            dispatchers = dispatchers,
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun dismissingPendingTransactionUpdatesFlowRetainsRowAndNeverTouchesExpenses() = runBlocking {
        val first = (pendingRepo.recordPendingTransaction(
            amountCents = 25_000L,
            merchant = "Store A",
            transactionDate = 10_000L,
            sourceApplication = "com.phonepe.app",
            transactionReference = "UTR-A",
            fingerprint = "fp-a",
            expiresAt = 99_999L,
        ) as AppResult.Success).data

        val second = (pendingRepo.recordPendingTransaction(
            amountCents = 50_000L,
            merchant = null,
            transactionDate = 20_000L,
            sourceApplication = "net.one97.paytm",
            transactionReference = null,
            fingerprint = "fp-b",
            expiresAt = 99_999L,
        ) as AppResult.Success).data

        // Newest detected first
        val initial = pendingRepo.observePendingTransactions().first()
        assertEquals(listOf(second.id, first.id), initial.map { it.id })

        // Dismiss second transaction
        assertTrue(
            pendingRepo.updateStatus(
                second.id,
                PendingTransactionStatus.PENDING,
                PendingTransactionStatus.DISMISSED,
            ) is AppResult.Success,
        )

        // Active pending list updates reactively
        val afterDismiss = pendingRepo.observePendingTransactions().first()
        assertEquals(listOf(first.id), afterDismiss.map { it.id })

        // Row is preserved as DISMISSED (not hard-deleted)
        val retained = db.pendingTransactionDao().getById(second.id)
        assertEquals(PendingTransactionStatus.DISMISSED, retained?.status)

        // Zero expenses created or modified
        assertTrue(db.expenseDao().observeActiveExpenses().first().isEmpty())
    }
}
