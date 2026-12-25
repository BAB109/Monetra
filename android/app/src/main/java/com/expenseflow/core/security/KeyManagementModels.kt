package com.expenseflow.core.security

data class WrappedKeyPayload(
    val version: Byte = CURRENT_VERSION,
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WrappedKeyPayload) return false
        return version == other.version && iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = version.toInt()
        result = 31 * result + iv.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }

    companion object {
        const val CURRENT_VERSION: Byte = 1
    }
}

sealed class DatabaseKeyException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class MissingKeyForExistingDatabase :
        DatabaseKeyException("Encryption key is missing for an existing encrypted database.")

    class KeyInvalidatedOrCorrupted(cause: Throwable) :
        DatabaseKeyException("Database encryption key could not be unwrapped.", cause)
}

interface MasterKeyProvider {
    fun encrypt(plaintext: ByteArray): WrappedKeyPayload
    fun decrypt(payload: WrappedKeyPayload): ByteArray
}
