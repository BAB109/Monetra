package com.expenseflow.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.data.repository.CategoryRepositoryImpl
import com.expenseflow.data.repository.ExpenseRepositoryImpl
import com.expenseflow.domain.repository.ExpenseSortOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExpenseFilteringAndSeedingTest {

    private lateinit var db: ExpenseFlowDatabase
    private lateinit var categoryRepo: CategoryRepositoryImpl
    private lateinit var expenseRepo: ExpenseRepositoryImpl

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

        categoryRepo = CategoryRepositoryImpl(db.categoryDao(), uuidProvider, clock, dispatchers)
        expenseRepo = ExpenseRepositoryImpl(db, db.expenseDao(), db.syncMetadataDao(), uuidProvider, clock, dispatchers)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun defaultCategorySeedingIsIdempotentAcrossRepeatedCalls() = runBlocking {
        assertTrue(categoryRepo.ensureDefaultCategoriesSeeded() is AppResult.Success)
        val firstCount = categoryRepo.observeCategories().first().size
        assertEquals(8, firstCount)

        assertTrue(categoryRepo.ensureDefaultCategoriesSeeded() is AppResult.Success)
        val secondCount = categoryRepo.observeCategories().first().size
        assertEquals(8, secondCount)
    }

    @Test
    fun filteringSortingAndSoftDeleteExclusionWorkEndToEnd() = runBlocking {
        categoryRepo.ensureDefaultCategoriesSeeded()

        val e1 = (expenseRepo.createExpense("Coffee", 450L, "cat-food", "Starbucks", "2026-12-01", null) as AppResult.Success).data
        val e2 = (expenseRepo.createExpense("Metro Pass", 3300L, "cat-transport", "City Transit", "2026-12-10", null) as AppResult.Success).data
        val e3 = (expenseRepo.createExpense("Dinner", 2500L, "cat-food", "Bistro", "2026-11-15", null) as AppResult.Success).data

        // Category filter
        val foodOnly = expenseRepo.observeFilteredExpenses(categoryId = "cat-food").first()
        assertEquals(2, foodOnly.size)

        // Month filter
        val decOnly = expenseRepo.observeFilteredExpenses(monthPrefix = "2026-12").first()
        assertEquals(2, decOnly.size)

        // Search by merchant
        val merchantSearch = expenseRepo.observeFilteredExpenses(searchQuery = "Starbucks").first()
        assertEquals(listOf(e1.id), merchantSearch.map { it.id })

        // Sort by amount descending
        val amountDesc = expenseRepo.observeFilteredExpenses(sortOrder = ExpenseSortOrder.AMOUNT_DESC).first()
        assertEquals(listOf(e2.id, e3.id, e1.id), amountDesc.map { it.id })

        // Sort by oldest
        val oldest = expenseRepo.observeFilteredExpenses(sortOrder = ExpenseSortOrder.OLDEST).first()
        assertEquals(listOf(e3.id, e1.id, e2.id), oldest.map { it.id })

        // Soft-delete e1: excluded from active/filtered queries, retained in DB, cannot be edited
        assertTrue(expenseRepo.softDeleteExpense(e1.id) is AppResult.Success)
        val afterDelete = expenseRepo.observeFilteredExpenses().first()
        assertEquals(2, afterDelete.size)

        val retained = db.expenseDao().getById(e1.id)
        assertNotNull(retained?.deletedAt)

        val editDeleted = expenseRepo.updateExpense(e1.copy(title = "Should Fail"))
        assertTrue(editDeleted is AppResult.Error)
    }
}
