package com.expenseflow.core.common.di

import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.RandomUuidProvider
import com.expenseflow.core.common.SystemClock
import com.expenseflow.core.common.UuidProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object CommonModule {

    @Provides
    @Singleton
    fun provideDispatcherProvider(): DispatcherProvider = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Provides
    @Singleton
    fun provideClock(): Clock = SystemClock()

    @Provides
    @Singleton
    fun provideUuidProvider(): UuidProvider = RandomUuidProvider()
}
