package com.expenseflow.detection.di

import com.expenseflow.detection.ExtractedTransactionSink
import com.expenseflow.detection.duplicate.RoomExtractedTransactionSink
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DetectionModule {

    @Binds
    @Singleton
    abstract fun bindExtractedTransactionSink(
        impl: RoomExtractedTransactionSink,
    ): ExtractedTransactionSink
}
