package com.expenseflow.core.database.di

import android.content.Context
import androidx.room.Room
import com.expenseflow.core.database.DatabaseMigrations
import com.expenseflow.core.database.ExpenseFlowDatabase
import com.expenseflow.core.database.dao.BudgetDao
import com.expenseflow.core.database.dao.CategoryDao
import com.expenseflow.core.database.dao.ExpenseDao
import com.expenseflow.core.database.dao.PendingTransactionDao
import com.expenseflow.core.database.dao.SyncMetadataDao
import com.expenseflow.core.security.SqlCipherKeyManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.util.Arrays
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideExpenseFlowDatabase(
        @ApplicationContext context: Context,
        keyManager: SqlCipherKeyManager,
    ): ExpenseFlowDatabase {
        System.loadLibrary("sqlcipher")
        val passphrase = keyManager.obtainPassphrase()
        return try {
            val factory = SupportOpenHelperFactory(passphrase.copyOf())
            Room.databaseBuilder(
                context,
                ExpenseFlowDatabase::class.java,
                SqlCipherKeyManager.DATABASE_NAME,
            )
                .openHelperFactory(factory)
                .addMigrations(*DatabaseMigrations.ALL_MIGRATIONS)
                .addCallback(ExpenseFlowDatabase.INTEGRITY_CALLBACK)
                .build()
        } finally {
            Arrays.fill(passphrase, 0.toByte())
        }
    }

    @Provides
    fun provideCategoryDao(db: ExpenseFlowDatabase): CategoryDao = db.categoryDao()

    @Provides
    fun provideExpenseDao(db: ExpenseFlowDatabase): ExpenseDao = db.expenseDao()

    @Provides
    fun provideBudgetDao(db: ExpenseFlowDatabase): BudgetDao = db.budgetDao()

    @Provides
    fun providePendingTransactionDao(db: ExpenseFlowDatabase): PendingTransactionDao =
        db.pendingTransactionDao()

    @Provides
    fun provideSyncMetadataDao(db: ExpenseFlowDatabase): SyncMetadataDao = db.syncMetadataDao()
}
