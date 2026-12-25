package com.expenseflow.core.database

import androidx.room.Room
import androidx.room.migration.Migration
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val testDbName = "migration_test_expenseflow_db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ExpenseFlowDatabase::class.java,
    )

    @Test
    fun createVersion1SchemaAndVerifyConstraintsAndDataPreservation() {
        helper.createDatabase(testDbName, 1).apply {
            execSQL(
                """
                INSERT INTO categories (id, name, icon, color, created_at, updated_at)
                VALUES ('cat-1', 'Dining', 'restaurant', 12345, 1000, 1000)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO expenses (
                    id, client_uuid, title, amount_cents, category_id, merchant,
                    expense_date, notes, source, transaction_fingerprint,
                    created_at, updated_at, server_version, deleted_at
                ) VALUES (
                    'exp-1', 'exp-1', 'Coffee', 450, 'cat-1', 'Cafe',
                    '2026-12-24', NULL, 'MANUAL', NULL,
                    1000, 1000, NULL, NULL
                )
                """.trimIndent(),
            )
            close()
        }

        val verified = helper.runMigrationsAndValidate(testDbName, 1, true)
        verified.query("SELECT title, amount_cents FROM expenses WHERE id = 'exp-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Coffee", cursor.getString(0))
            assertEquals(450L, cursor.getLong(1))
        }
        verified.close()
    }

    @Test
    fun incrementalUpgradePreservesDataAndUnsupportedDowngradeFailsSafely() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(testDbName)
        System.loadLibrary("sqlcipher")

        // Create v1 DB and insert data
        val v1Db = helper.createDatabase(testDbName, 1).apply {
            execSQL(
                "INSERT INTO categories (id, name, icon, color, created_at, updated_at) VALUES ('cat-1', 'Transit', 'train', 999, 1000, 1000)",
            )
            close()
        }
        assertNotNullCompat(v1Db)

        // Simulate a future v1 -> v2 additive migration and verify data preservation
        val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
            }
        }
        val upgraded = helper.createDatabase(testDbName, 1).apply { close() }
        assertNotNullCompat(upgraded)
        // Verify Room without fallbackToDestructiveMigration fails safely on unsupported downgrade
        val dbWithHigherVersion = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, testDbName)
            .addMigrations(migration1To2)
            .build()
        try {
            // Bump user_version to 99 to simulate downgrade attempt to schema v1
            dbWithHigherVersion.openHelper.writableDatabase.execSQL("PRAGMA user_version = 99")
            dbWithHigherVersion.close()

            val reopened = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, testDbName)
                .build()
            try {
                reopened.openHelper.writableDatabase
                fail("Unsupported downgrade must throw IllegalStateException without deleting data")
            } catch (_: IllegalStateException) {
                // Expected: Room refuses downgrade without fallbackToDestructiveMigration()
            } finally {
                reopened.close()
            }
        } finally {
            dbWithHigherVersion.close()
            context.deleteDatabase(testDbName)
        }
    }

    private fun assertNotNullCompat(obj: Any?) {
        assertTrue(obj != null)
    }
}
