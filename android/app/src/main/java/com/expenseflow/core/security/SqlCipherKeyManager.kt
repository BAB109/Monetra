package com.expenseflow.core.security

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays

/**
 * Manages the lifecycle of the 256-bit SQLCipher database passphrase wrapped by Android Keystore.
 * Never creates a new database if an existing database is present without a valid wrapped key.
 */
class SqlCipherKeyManager(
    private val databaseFile: File,
    private val keyDirectory: File,
    private val masterKeyProvider: MasterKeyProvider,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    private val keyFile: File
        get() = File(keyDirectory, KEY_FILE_NAME)

    @Synchronized
    fun obtainPassphrase(): ByteArray {
        val dbExists = databaseFile.exists()
        val keyExists = keyFile.exists()

        if (dbExists && !keyExists) {
            throw DatabaseKeyException.MissingKeyForExistingDatabase()
        }

        if (!keyExists) {
            return createAndPersistPassphrase()
        }

        return unwrapExistingPassphrase()
    }

    /**
     * Destructive recovery: only to be invoked after explicit user confirmation.
     */
    @Synchronized
    fun resetEncryptedStorage() {
        val dbName = databaseFile.name
        val dbDir = databaseFile.parentFile
        if (dbDir != null) {
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                val f = File(dbDir, dbName + suffix)
                if (f.exists()) f.delete()
            }
        }
        if (keyFile.exists()) {
            keyFile.delete()
        }
    }

    private fun createAndPersistPassphrase(): ByteArray {
        if (!keyDirectory.exists()) {
            keyDirectory.mkdirs()
        }
        val rawPassphrase = ByteArray(PASSPHRASE_BYTES)
        secureRandom.nextBytes(rawPassphrase)

        return try {
            val wrapped = masterKeyProvider.encrypt(rawPassphrase)
            val encoded = encodePayload(wrapped)
            val tempFile = File(keyDirectory, "$KEY_FILE_NAME.tmp")
            tempFile.writeBytes(encoded)
            if (keyFile.exists()) keyFile.delete()
            if (!tempFile.renameTo(keyFile)) {
                keyFile.writeBytes(encoded)
                tempFile.delete()
            }
            rawPassphrase.copyOf()
        } catch (t: Throwable) {
            throw DatabaseKeyException.KeyInvalidatedOrCorrupted(t)
        } finally {
            Arrays.fill(rawPassphrase, 0.toByte())
        }
    }

    private fun unwrapExistingPassphrase(): ByteArray {
        return try {
            val bytes = keyFile.readBytes()
            val payload = decodePayload(bytes)
            val unwrapped = masterKeyProvider.decrypt(payload)
            if (unwrapped.size != PASSPHRASE_BYTES) {
                Arrays.fill(unwrapped, 0.toByte())
                throw IllegalStateException("Unexpected passphrase length.")
            }
            unwrapped
        } catch (e: GeneralSecurityException) {
            throw DatabaseKeyException.KeyInvalidatedOrCorrupted(e)
        } catch (t: Throwable) {
            throw DatabaseKeyException.KeyInvalidatedOrCorrupted(t)
        }
    }

    private fun encodePayload(payload: WrappedKeyPayload): ByteArray {
        require(payload.iv.size in 1..255) { "Invalid IV size" }
        val out = ByteArrayOutputStream(2 + payload.iv.size + payload.ciphertext.size)
        out.write(payload.version.toInt())
        out.write(payload.iv.size)
        out.write(payload.iv)
        out.write(payload.ciphertext)
        return out.toByteArray()
    }

    private fun decodePayload(bytes: ByteArray): WrappedKeyPayload {
        if (bytes.size < 4) throw IllegalArgumentException("Wrapped key file is truncated.")
        val version = bytes[0]
        if (version != WrappedKeyPayload.CURRENT_VERSION) {
            throw IllegalArgumentException("Unsupported wrapped key version.")
        }
        val ivLen = bytes[1].toInt() and 0xFF
        if (ivLen == 0 || bytes.size <= 2 + ivLen) {
            throw IllegalArgumentException("Corrupted wrapped key header.")
        }
        val iv = bytes.copyOfRange(2, 2 + ivLen)
        val ciphertext = bytes.copyOfRange(2 + ivLen, bytes.size)
        return WrappedKeyPayload(version = version, iv = iv, ciphertext = ciphertext)
    }

    companion object {
        const val DATABASE_NAME = "expenseflow_db"
        private const val KEY_FILE_NAME = "expenseflow_db.key"
        private const val PASSPHRASE_BYTES = 32
    }
}
