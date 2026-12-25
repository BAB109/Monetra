package com.expenseflow.core.security.di

import android.content.Context
import com.expenseflow.core.security.AndroidKeystoreMasterKeyProvider
import com.expenseflow.core.security.MasterKeyProvider
import com.expenseflow.core.security.SqlCipherKeyManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SecurityModule {

    @Provides
    @Singleton
    fun provideMasterKeyProvider(): MasterKeyProvider = AndroidKeystoreMasterKeyProvider()

    @Provides
    @Singleton
    fun provideSqlCipherKeyManager(
        @ApplicationContext context: Context,
        masterKeyProvider: MasterKeyProvider,
    ): SqlCipherKeyManager = SqlCipherKeyManager(
        databaseFile = context.getDatabasePath(SqlCipherKeyManager.DATABASE_NAME),
        keyDirectory = context.noBackupFilesDir,
        masterKeyProvider = masterKeyProvider,
    )
}
