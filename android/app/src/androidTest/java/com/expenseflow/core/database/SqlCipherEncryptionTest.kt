package com.expenseflow.core.database

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.expenseflow.core.database.entity.CategoryEntity
import com.expenseflow.core.security.AndroidKeystoreMasterKeyProvider
import com.expenseflow.core.security.DatabaseKeyException
import com.expenseflow.core.security.SqlCipherKeyManager
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(AndroidJUnit4::class)
class SqlCipherEncryptionTest {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private lateinit var keyDir: File
    private lateinit var keyManager: SqlCipherKeyManager

    @Before
    fun setUp() {
        System.loadLibrary("sqlcipher")
        context = ApplicationProvider.getApplicationContext()
        dbFile = context.getDatabasePath("test_encrypted_expenseflow_db")
        keyDir = File(context.noBackupFilesDir, "test_keys")
        keyManager = SqlCipherKeyManager(
            databaseFile = dbFile,
            keyDirectory = keyDir,
            masterKeyProvider = AndroidKeystoreMasterKeyProvider("test_expenseflow_master_key"),
        )
        keyManager.resetEncryptedStorage()
    }

    @After
    fun tearDown() {
        keyManager.resetEncryptedStorage()
        keyDir.deleteRecursively()
    }

    @Test
    fun sqlCipherDatabaseIsActuallyEncryptedAndRejectsWrongKey() = runBlocking {
        val passphrase = keyManager.obtainPassphrase()
        val db = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, dbFile.name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            .addCallback(ExpenseFlowDatabase.INTEGRITY_CALLBACK)
            .build()

        // 1. Verify SQLCipher engine is active via PRAGMA cipher_version
        val cipherVersion = db.openHelper.writableDatabase.query("PRAGMA cipher_version;").use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
        assertNotNull("SQLCipher cipher_version must be present", cipherVersion)
        assertTrue("SQLCipher cipher_version must be non-empty", cipherVersion!!.isNotBlank())

        // 2. Insert data and close DB
        db.categoryDao().insert(
            CategoryEntity(
                id = "cat-enc-1",
                name = "Encrypted Dining",
                icon = "restaurant",
                color = 0xFF0F766E,
                createdAt = 1000L,
                updatedAt = 1000L,
            ),
        )
        db.close()

        // 3. Verify raw DB file header is NOT plaintext SQLite ("SQLite format 3\u0000")
        assertTrue(dbFile.exists())
        val header = dbFile.inputStream().use { input ->
            ByteArray(16).also { input.read(it) }
        }
        val headerText = String(header, StandardCharsets.US_ASCII)
        assertFalse("Database file must not have plaintext SQLite header", headerText.startsWith("SQLite format 3"))

        // 4. Verify wrong key cannot open the database
        val wrongKey = ByteArray(32) { 0x42 }
        val wrongDb = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, dbFile.name)
            .openHelperFactory(SupportOpenHelperFactory(wrongKey))
            .build()
        try {
            wrongDb.openHelper.readableDatabase.query("SELECT COUNT(*) FROM categories").use { }
            fail("Opening encrypted database with wrong key must fail")
        } catch (_: Exception) {
            // Expected SQLCipher decryption failure
        } finally {
            wrongDb.close()
        }

        // 5. Verify data survives reopen with the Keystore-unwrapped passphrase
        val reopenedPassphrase = keyManager.obtainPassphrase()
        val reopenedDb = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, dbFile.name)
            .openHelperFactory(SupportOpenHelperFactory(reopenedPassphrase.copyOf()))
            .build()
        val loaded = reopenedDb.categoryDao().getById("cat-enc-1")
        assertNotNull(loaded)
        assertEquals("Encrypted Dining", loaded?.name)
        reopenedDb.close()
    }

    @Test
    fun missingKeyDoesNotSilentlyRecreateExistingDatabase() = runBlocking {
        val passphrase = keyManager.obtainPassphrase()
        val db = Room.databaseBuilder(context, ExpenseFlowDatabase::class.java, dbFile.name)
            .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
            .build()
        db.categoryDao().insert(
            CategoryEntity("cat-1", "Transport", "train", 0xFF112233, 1000L, 1000L),
        )
        db.close()

        // Simulate missing wrapped key file while encrypted DB still exists
        File(keyDir, "expenseflow_db.key").delete()
        val sizeBefore = dbFile.length()

        try {
            keyManager.obtainPassphrase()
            fail("Expected MissingKeyForExistingDatabase")
        } catch (_: DatabaseKeyException.MissingKeyForExistingDatabase) {
            assertTrue(dbFile.exists())
            assertEquals(sizeBefore, dbFile.length())
        }
    }
}
