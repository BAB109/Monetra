package com.expenseflow.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.core.database.converter.PendingTransactionStatus
import com.expenseflow.core.database.converter.SyncState
import com.expenseflow.core.database.entity.BudgetEntity
import com.expenseflow.core.database.entity.CategoryEntity
import com.expenseflow.core.database.entity.ExpenseEntity
import com.expenseflow.core.database.entity.PendingTransactionEntity
import com.expenseflow.data.repository.CategoryRepositoryImpl
import com.expenseflow.data.repository.ExpenseRepositoryImpl
import com.expenseflow.data.repository.PendingTransactionRepositoryImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExpenseFlowDatabaseTest {

    private lateinit var context: Context
    private lateinit var db: ExpenseFlowDatabase
    private lateinit var categoryRepo: CategoryRepositoryImpl
    private lateinit var expenseRepo: ExpenseRepositoryImpl
    private lateinit var pendingRepo: PendingTransactionRepositoryImpl

    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }
    private val clock = object : Clock {
        var current = 10_000L
        override fun nowEpochMillis(): Long = current
    }
    private val uuidProvider = object : UuidProvider {
        override fun randomUuid(): String = UUID.randomUUID().toString()
    }

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        context = ApplicationProvider.getApplicationContext()
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        db = Room.inMemoryDatabaseBuilder(context, ExpenseFlowDatabase::class.java)
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .addCallback(ExpenseFlowDatabase.INTEGRITY_CALLBACK)
            .build()

        categoryRepo = CategoryRepositoryImpl(db.categoryDao(), uuidProvider, clock, dispatchers)
        expenseRepo = ExpenseRepositoryImpl(db, db.expenseDao(), db.syncMetadataDao(), uuidProvider, clock, dispatchers)
        pendingRepo = PendingTransactionRepositoryImpl(
            db,
            db.pendingTransactionDao(),
            db.expenseDao(),
            db.syncMetadataDao(),
            uuidProvider,
            clock,
            dispatchers,
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun uniqueCategoryNameAndForeignKeyRestrictAreEnforced() = runBlocking {
        val cat = (categoryRepo.createCategory("Food", "restaurant", 0xFF0F766E) as AppResult.Success).data
        val dup = categoryRepo.createCategory("Food", "fastfood", 0xFF123456)
        assertTrue("Duplicate category name must fail", dup is AppResult.Error)

        val exp = (expenseRepo.createExpense("Lunch", 1250L, cat.id, "Cafe", "2026-12-24", null) as AppResult.Success).data
        assertNotNull(exp.id)

        // Deleting a category referenced by an expense must fail (RESTRICT)
        val deleteCat = categoryRepo.deleteCategory(cat.id)
        assertTrue("Deleting category with expenses must fail", deleteCat is AppResult.Error)

        // Inserting an expense for a nonexistent category must fail
        val orphan = expenseRepo.createExpense("Orphan", 500L, "missing-cat", null, "2026-12-24", null)
        assertTrue("Expense with invalid categoryId must fail", orphan is AppResult.Error)
    }

    @Test
    fun budgetUniquenessAndPositiveAmountTriggersAreEnforced() = runBlocking {
        db.budgetDao().insert(BudgetEntity("b-1", 450000L, "2026-12", 1000L, 1000L))
        try {
            db.budgetDao().insert(BudgetEntity("b-2", 500000L, "2026-12", 2000L, 2000L))
            fail("Duplicate budget month must fail")
        } catch (_: SQLiteConstraintException) {
            // Expected
        }

        val cat = CategoryEntity("c-1", "Travel", "flight", 0xFF000000, 1000L, 1000L)
        db.categoryDao().insert(cat)
        try {
            db.expenseDao().insert(
                ExpenseEntity(
                    id = "e-zero",
                    clientUuid = "e-zero",
                    title = "Invalid",
                    amountCents = 0L,
                    categoryId = cat.id,
                    merchant = null,
                    expenseDate = "2026-12-24",
                    notes = null,
                    source = ExpenseSource.MANUAL,
                    transactionFingerprint = null,
                    createdAt = 1000L,
                    updatedAt = 1000L,
                    serverVersion = null,
                    deletedAt = null,
                ),
            )
            fail("Trigger must reject amountCents <= 0")
        } catch (_: Exception) {
            // Expected SQLite trigger ABORT
        }
    }

    @Test
    fun flowObservesUpdatesAndSoftDeleteCreatesMetadataAndHidesExpense() = runBlocking {
        val cat = (categoryRepo.createCategory("Utilities", "bolt", 0xFF334155) as AppResult.Success).data
        assertEquals(0, expenseRepo.observeActiveExpenses().first().size)

        val created = (expenseRepo.createExpense("Internet", 5999L, cat.id, "ISP", "2026-12-24", "Fiber") as AppResult.Success).data
        assertEquals(1, expenseRepo.observeActiveExpenses().first().size)

        val syncMeta = db.syncMetadataDao().getByLocalExpenseId(created.id)
        assertEquals(SyncState.PENDING_CREATE, syncMeta?.syncState)

        val updated = (expenseRepo.updateExpense(created.copy(amountCents = 6499L)) as AppResult.Success).data
        assertEquals(6499L, expenseRepo.observeActiveExpenses().first().first().amountCents)
        assertEquals(updated.id, created.id)

        val deleted = expenseRepo.softDeleteExpense(created.id)
        assertTrue(deleted is AppResult.Success)
        assertEquals(0, expenseRepo.observeActiveExpenses().first().size)

        val softDeletedRow = db.expenseDao().getById(created.id)
        assertNotNull(softDeletedRow?.deletedAt)
        // Unsynced local expense deletes metadata cleanly
        assertNull(db.syncMetadataDao().getByLocalExpenseId(created.id))
    }

    @Test
    fun pendingPromotionIsTransactionalAndRollsBackOnFailure() = runBlocking {
        val cat = (categoryRepo.createCategory("Shopping", "bag", 0xFFB45309) as AppResult.Success).data
        val pending = (pendingRepo.recordPendingTransaction(
            amountCents = 2499L,
            merchant = "Bookstore",
            transactionDate = 9000L,
            sourceApplication = "com.example.upi",
            transactionReference = "REF123",
            fingerprint = "fp-unique-1",
            expiresAt = 99_999L,
        ) as AppResult.Success).data

        // 1. Failure inside transaction (invalid categoryId) must roll back pending status to PENDING
        val failedPromotion = pendingRepo.promoteToExpense(
            pendingId = pending.id,
            title = "Books",
            amountCents = 2499L,
            categoryId = "nonexistent-category",
            merchant = "Bookstore",
            expenseDate = "2026-12-24",
            notes = null,
        )
        assertTrue(failedPromotion is AppResult.Error)
        assertEquals(
            PendingTransactionStatus.PENDING,
            db.pendingTransactionDao().getById(pending.id)?.status,
        )

        // 2. Valid promotion transitions PENDING -> ADDED and inserts Expense + SyncMetadata
        val successPromotion = pendingRepo.promoteToExpense(
            pendingId = pending.id,
            title = "Books",
            amountCents = 2499L,
            categoryId = cat.id,
            merchant = "Bookstore",
            expenseDate = "2026-12-24",
            notes = "Fiction",
        )
        assertTrue(successPromotion is AppResult.Success)
        assertEquals(
            PendingTransactionStatus.ADDED,
            db.pendingTransactionDao().getById(pending.id)?.status,
        )

        // 3. Re-promoting an already ADDED pending transaction must fail
        val secondPromotion = pendingRepo.promoteToExpense(
            pendingId = pending.id,
            title = "Books",
            amountCents = 2499L,
            categoryId = cat.id,
            merchant = "Bookstore",
            expenseDate = "2026-12-24",
            notes = null,
        )
        assertTrue(secondPromotion is AppResult.Error)
    }
}
