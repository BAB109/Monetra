package com.expenseflow.core.common

import kotlinx.coroutines.CoroutineDispatcher
import java.util.UUID

interface DispatcherProvider {
    val main: CoroutineDispatcher
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
}

interface Clock {
    fun nowEpochMillis(): Long
}

interface UuidProvider {
    fun randomUuid(): String
}

class SystemClock : Clock {
    override fun nowEpochMillis(): Long = System.currentTimeMillis()
}

class RandomUuidProvider : UuidProvider {
    override fun randomUuid(): String = UUID.randomUUID().toString()
}
