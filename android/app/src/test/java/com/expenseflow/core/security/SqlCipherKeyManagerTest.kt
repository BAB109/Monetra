package com.expenseflow.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException

class SqlCipherKeyManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeMasterKeyProvider(var shouldFailDecrypt: Boolean = false) : MasterKeyProvider {
        var lastEncryptedInputRef: ByteArray? = null

        override fun encrypt(plaintext: ByteArray): WrappedKeyPayload {
            lastEncryptedInputRef = plaintext
            val iv = ByteArray(12) { (it + 1).toByte() }
            val xor = ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor 0x5A).toByte() }
            return WrappedKeyPayload(iv = iv, ciphertext = xor)
        }

        override fun decrypt(payload: WrappedKeyPayload): ByteArray {
            if (shouldFailDecrypt) throw AEADBadTagException("Simulated Keystore invalidation")
            return ByteArray(payload.ciphertext.size) { i ->
                (payload.ciphertext[i].toInt() xor 0x5A).toByte()
            }
        }
    }

    @Test
    fun `fresh install generates 32-byte key, zeroizes temporary array, and subsequent opens return identical key`() {
        val dbFile = File(tempFolder.root, "expenseflow_db")
        val keyDir = File(tempFolder.root, "no_backup")
        val fakeProvider = FakeMasterKeyProvider()
        val manager = SqlCipherKeyManager(dbFile, keyDir, fakeProvider)

        val first = manager.obtainPassphrase()
        assertTrue(first.size == 32)
        assertTrue(File(keyDir, "expenseflow_db.key").exists())

        val tempRef = fakeProvider.lastEncryptedInputRef!!
        assertTrue(tempRef !== first)
        assertArrayEquals(ByteArray(32), tempRef)
        assertTrue(first.any { it != 0.toByte() })

        dbFile.writeText("simulated encrypted db bytes")
        val second = manager.obtainPassphrase()
        assertArrayEquals(first, second)
    }

    @Test
    fun `missing key for existing database throws and does not recreate key`() {
        val dbFile = File(tempFolder.root, "expenseflow_db")
        dbFile.writeText("existing encrypted db")
        val keyDir = File(tempFolder.root, "no_backup")
        val manager = SqlCipherKeyManager(dbFile, keyDir, FakeMasterKeyProvider())

        try {
            manager.obtainPassphrase()
            fail("Expected MissingKeyForExistingDatabase")
        } catch (_: DatabaseKeyException.MissingKeyForExistingDatabase) {
            assertTrue(dbFile.exists())
            assertFalse(File(keyDir, "expenseflow_db.key").exists())
        }
    }

    @Test
    fun `key invalidation throws and preserves existing database`() {
        val dbFile = File(tempFolder.root, "expenseflow_db")
        val keyDir = File(tempFolder.root, "no_backup")
        val fakeProvider = FakeMasterKeyProvider()
        val manager = SqlCipherKeyManager(dbFile, keyDir, fakeProvider)

        manager.obtainPassphrase()
        dbFile.writeText("existing encrypted db")

        fakeProvider.shouldFailDecrypt = true
        try {
            manager.obtainPassphrase()
            fail("Expected KeyInvalidatedOrCorrupted")
        } catch (e: DatabaseKeyException.KeyInvalidatedOrCorrupted) {
            assertTrue(e.cause is GeneralSecurityException)
            assertTrue(dbFile.exists())
            assertTrue(File(keyDir, "expenseflow_db.key").exists())
        }
    }

    @Test
    fun `resetEncryptedStorage removes database, sidecars, and wrapped key`() {
        val dbFile = File(tempFolder.root, "expenseflow_db")
        val walFile = File(tempFolder.root, "expenseflow_db-wal")
        val shmFile = File(tempFolder.root, "expenseflow_db-shm")
        val keyDir = File(tempFolder.root, "no_backup")
        val manager = SqlCipherKeyManager(dbFile, keyDir, FakeMasterKeyProvider())

        manager.obtainPassphrase()
        dbFile.writeText("db")
        walFile.writeText("wal")
        shmFile.writeText("shm")

        manager.resetEncryptedStorage()

        assertFalse(dbFile.exists())
        assertFalse(walFile.exists())
        assertFalse(shmFile.exists())
        assertFalse(File(keyDir, "expenseflow_db.key").exists())
    }
}
