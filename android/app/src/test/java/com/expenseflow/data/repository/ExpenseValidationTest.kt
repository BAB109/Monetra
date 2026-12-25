package com.expenseflow.data.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.converter.ExpenseSource
import com.expenseflow.core.database.dao.ExpenseDao
import com.expenseflow.core.database.dao.SyncMetadataDao
import com.expenseflow.core.database.entity.ExpenseEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class ExpenseValidationTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
    }

    private fun unusedProxy(clazz: Class<*>): Any =
        Proxy.newProxyInstance(clazz.classLoader, arrayOf(clazz)) { _, _, _ ->
            throw AssertionError("DAO should not be called for invalid input")
        }

    private val dummyExpenseDao = object : ExpenseDao {
        override fun observeActiveExpenses(): Flow<List<ExpenseEntity>> = flowOf(emptyList())
        override fun observeFilteredExpenses(
            categoryId: String?,
            monthPrefix: String?,
            searchQuery: String?,
            sortOrder: String,
        ): Flow<List<ExpenseEntity>> = flowOf(emptyList())

        override fun observeActiveByMonth(monthPrefix: String): Flow<List<ExpenseEntity>> = flowOf(emptyList())
        override suspend fun getById(id: String): ExpenseEntity? = null
        override suspend fun getByClientUuid(clientUuid: String): ExpenseEntity? = null
        override suspend fun insert(expense: ExpenseEntity) = error("unused")
        override suspend fun update(expense: ExpenseEntity): Int = error("unused")
        override suspend fun softDelete(id: String, deletedAt: Long, updatedAt: Long): Int = error("unused")
    }

    private fun buildRepository(): ExpenseRepositoryImpl {
        val db = object : ExpenseFlowDatabase() {
            override fun categoryDao() = error("unused")
            override fun expenseDao() = dummyExpenseDao
            override fun budgetDao() = error("unused")
            override fun pendingTransactionDao() = error("unused")
            override fun syncMetadataDao() = unusedProxy(SyncMetadataDao::class.java) as SyncMetadataDao
            override fun clearAllTables() {}
            override fun createInvalidationTracker() = error("unused")
            override fun createOpenHelper(config: androidx.room.DatabaseConfiguration) = error("unused")
        }
        return ExpenseRepositoryImpl(
            database = db,
            expenseDao = dummyExpenseDao,
            syncMetadataDao = unusedProxy(SyncMetadataDao::class.java) as SyncMetadataDao,
            uuidProvider = object : UuidProvider {
                override fun randomUuid() = "uuid-1"
            },
            clock = object : Clock {
                override fun nowEpochMillis() = 1000L
            },
            dispatchers = dispatchers,
        )
    }

    @Test
    fun `createExpense rejects non-positive amountCents`() = runTest {
        val repo = buildRepository()
        val zeroResult = repo.createExpense("Coffee", 0L, "cat-1", null, "2026-12-24", null, ExpenseSource.MANUAL, null)
        val negResult = repo.createExpense("Coffee", -500L, "cat-1", null, "2026-12-24", null, ExpenseSource.MANUAL, null)

        assertTrue(zeroResult is AppResult.Error)
        assertTrue(negResult is AppResult.Error)
    }

    @Test
    fun `createExpense rejects invalid date format and blank title`() = runTest {
        val repo = buildRepository()
        val badDate = repo.createExpense("Coffee", 500L, "cat-1", null, "24-12-2026", null)
        val blankTitle = repo.createExpense("   ", 500L, "cat-1", null, "2026-12-24", null)

        assertTrue(badDate is AppResult.Error)
        assertTrue(blankTitle is AppResult.Error)
    }
}
