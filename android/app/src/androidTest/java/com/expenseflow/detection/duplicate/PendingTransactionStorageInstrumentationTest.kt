package com.expenseflow.detection.duplicate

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
import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.parser.ExtractionValidator
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PendingTransactionStorageInstrumentationTest {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var passphrase: ByteArray
    private lateinit var db: ExpenseFlowDatabase
    private lateinit var pendingRepo: PendingTransactionRepositoryImpl
    private lateinit var sink: RoomExtractedTransactionSink

    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }
    private val clock = object : Clock {
        override fun nowEpochMillis(): Long = 1_766_650_000_000L
    }
    private val uuidProvider = object : UuidProvider {
        override fun randomUuid(): String = UUID.randomUUID().toString()
    }

    private val fakeMonitoringRepo = object : NotificationMonitoringRepository {
        val cfg = MutableStateFlow(NotificationMonitoringConfig(pendingExpiryDays = 14))
        override val config: Flow<NotificationMonitoringConfig> = cfg
        override val connectionState: StateFlow<ListenerConnectionState> =
            MutableStateFlow(ListenerConnectionState.CONNECTED)
        override fun isNotificationAccessGranted(): Boolean = true
        override fun updateConnectionState(state: ListenerConnectionState) {}
        override suspend fun setMonitoringEnabled(enabled: Boolean) = AppResult.Success(Unit)
        override suspend fun setMonitoringPaused(paused: Boolean) = AppResult.Success(Unit)
        override suspend fun addAllowedPackage(packageName: String) = AppResult.Success(Unit)
        override suspend fun removeAllowedPackage(packageName: String) = AppResult.Success(Unit)
        override suspend fun recordAcceptedNotificationTimestamp(timestampMillis: Long) = AppResult.Success(Unit)
        override suspend fun setPendingExpiryDays(days: Int) = AppResult.Success(Unit)
        override suspend fun getInstallableApps(allowedPackages: Set<String>) =
            AppResult.Success(emptyList<MonitoredAppInfo>())
    }

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        context = ApplicationProvider.getApplicationContext()
        dbFile = context.getDatabasePath("phase7_pending_test_db")
        if (dbFile.exists()) dbFile.delete()
        passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        db = openDb()
        initComponents()
    }

    private fun openDb(): ExpenseFlowDatabase =
        Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, dbFile.name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            .addCallback(ExpenseFlowDatabase.INTEGRITY_CALLBACK)
            .build()

    private fun initComponents() {
        pendingRepo = PendingTransactionRepositoryImpl(
            database = db,
            pendingTransactionDao = db.pendingTransactionDao(),
            expenseDao = db.expenseDao(),
            syncMetadataDao = db.syncMetadataDao(),
            uuidProvider = uuidProvider,
            clock = clock,
            dispatchers = dispatchers,
        )
        sink = RoomExtractedTransactionSink(
            validator = ExtractionValidator(),
            fingerprintGenerator = TransactionFingerprintGenerator(),
            pendingTransactionRepository = pendingRepo,
            monitoringRepository = fakeMonitoringRepo,
        )
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(dbFile.name)
    }

    @Test
    fun validTransactionPersistsWithCorrectPaiseConversionExpiryAndNeverCreatesExpense() = runBlocking {
        val detectedAt = 1_766_650_000_000L
        val tx = ExtractedTransaction(
            amountPaise = 123_450L,
            merchant = "FreshMart",
            transactionDateMillis = null, // missing transaction date -> falls back to detectedAt
            sourceApplication = "com.google.android.apps.nbu.paisa.user",
            transactionReference = "UTR99887766",
            detectedAtMillis = detectedAt,
        )

        sink.onTransactionExtracted(tx)

        val pendingList = pendingRepo.observePendingTransactions().first()
        assertEquals(1, pendingList.size)
        val saved = pendingList.first()
        assertEquals(123_450L, saved.amountCents)
        assertEquals("FreshMart", saved.merchant)
        assertEquals(detectedAt, saved.transactionDate)
        assertEquals(PendingTransactionStatus.PENDING, saved.status)
        assertEquals(detectedAt + 14L * RoomExtractedTransactionSink.MILLIS_PER_DAY, saved.expiresAt)

        // Never auto-creates an Expense
        assertTrue(db.expenseDao().observeActiveExpenses().first().isEmpty())

        // Invalid transaction (zero amount) is rejected
        sink.onTransactionExtracted(tx.copy(amountPaise = 0L, transactionReference = "UTR000"))
        assertEquals(1, pendingRepo.observePendingTransactions().first().size)

        // Data survives database close & reopen (simulated restart)
        db.close()
        db = openDb()
        initComponents()
        val reloaded = pendingRepo.observePendingTransactions().first()
        assertEquals(1, reloaded.size)
        assertEquals(123_450L, reloaded.first().amountCents)
    }

    @Test
    fun duplicatesWithAndWithoutReferenceAreRejectedIncludingConcurrentInserts() = runBlocking {
        val base = ExtractedTransaction(
            amountPaise = 50_000L,
            merchant = null, // missing merchant
            transactionDateMillis = 1_766_650_000_000L,
            sourceApplication = "com.phonepe.app",
            transactionReference = "UTR55443322",
            detectedAtMillis = 1_766_650_000_000L,
        )

        // Concurrent duplicate insertion of identical transaction
        val jobs = (1..5).map {
            async(Dispatchers.IO) { sink.onTransactionExtracted(base) }
        }
        jobs.awaitAll()
        assertEquals(1, pendingRepo.observePendingTransactions().first().size)

        // Duplicate without reference within same window
        val noRef = base.copy(transactionReference = null, transactionDateMillis = null)
        sink.onTransactionExtracted(noRef)
        sink.onTransactionExtracted(noRef.copy(detectedAtMillis = noRef.detectedAtMillis + 5_000L))
        assertEquals(2, pendingRepo.observePendingTransactions().first().size)

        // Legitimate second purchase of same amount at different merchant or later time
        val secondPurchase = noRef.copy(merchant = "BookStore", detectedAtMillis = noRef.detectedAtMillis + 300_000L)
        sink.onTransactionExtracted(secondPurchase)
        val all = pendingRepo.observePendingTransactions().first()
        assertEquals(3, all.size)
        assertNull(all.firstOrNull { it.transactionReference == "UTR55443322" }?.merchant)
    }
}
