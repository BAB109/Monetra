package com.expenseflow.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.expenseflow.core.database.converter.DatabaseConverters
import com.expenseflow.core.database.dao.BudgetDao
import com.expenseflow.core.database.dao.CategoryDao
import com.expenseflow.core.database.dao.ExpenseDao
import com.expenseflow.core.database.dao.PendingTransactionDao
import com.expenseflow.core.database.dao.SyncMetadataDao
import com.expenseflow.core.database.entity.BudgetEntity
import com.expenseflow.core.database.entity.CategoryEntity
import com.expenseflow.core.database.entity.ExpenseEntity
import com.expenseflow.core.database.entity.PendingTransactionEntity
import com.expenseflow.core.database.entity.SyncMetadataEntity

@Database(
    entities = [
        CategoryEntity::class,
        ExpenseEntity::class,
        BudgetEntity::class,
        PendingTransactionEntity::class,
        SyncMetadataEntity::class,
    ],
    version = ExpenseFlowDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
@TypeConverters(DatabaseConverters::class)
abstract class ExpenseFlowDatabase : RoomDatabase() {

    abstract fun categoryDao(): CategoryDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun budgetDao(): BudgetDao
    abstract fun pendingTransactionDao(): PendingTransactionDao
    abstract fun syncMetadataDao(): SyncMetadataDao

    companion object {
        const val SCHEMA_VERSION = 1

        val INTEGRITY_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                installAmountCheckTriggers(db)
            }

            fun installAmountCheckTriggers(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS trg_expenses_positive_amount_insert
                    BEFORE INSERT ON expenses
                    WHEN NEW.amount_cents <= 0
                    BEGIN
                        SELECT RAISE(ABORT, 'expenses.amount_cents must be greater than zero');
                    END;
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS trg_expenses_positive_amount_update
                    BEFORE UPDATE ON expenses
                    WHEN NEW.amount_cents <= 0
                    BEGIN
                        SELECT RAISE(ABORT, 'expenses.amount_cents must be greater than zero');
                    END;
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS trg_budgets_positive_amount_insert
                    BEFORE INSERT ON budgets
                    WHEN NEW.amount_cents <= 0
                    BEGIN
                        SELECT RAISE(ABORT, 'budgets.amount_cents must be greater than zero');
                    END;
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS trg_budgets_positive_amount_update
                    BEFORE UPDATE ON budgets
                    WHEN NEW.amount_cents <= 0
                    BEGIN
                        SELECT RAISE(ABORT, 'budgets.amount_cents must be greater than zero');
                    END;
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS trg_pending_positive_amount_insert
                    BEFORE INSERT ON pending_transactions
                    WHEN NEW.amount_cents <= 0
                    BEGIN
                        SELECT RAISE(ABORT, 'pending_transactions.amount_cents must be greater than zero');
                    END;
                    """.trimIndent(),
                )
            }
        }
    }
}
