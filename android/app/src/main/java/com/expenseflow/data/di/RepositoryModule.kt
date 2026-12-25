package com.expenseflow.data.di

import com.expenseflow.data.repository.BudgetRepositoryImpl
import com.expenseflow.data.repository.CategoryRepositoryImpl
import com.expenseflow.data.repository.ExpenseRepositoryImpl
import com.expenseflow.data.repository.NotificationMonitoringRepositoryImpl
import com.expenseflow.data.repository.PendingTransactionRepositoryImpl
import com.expenseflow.domain.repository.BudgetRepository
import com.expenseflow.domain.repository.CategoryRepository
import com.expenseflow.domain.repository.ExpenseRepository
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import com.expenseflow.domain.repository.PendingTransactionRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindCategoryRepository(impl: CategoryRepositoryImpl): CategoryRepository

    @Binds
    @Singleton
    abstract fun bindExpenseRepository(impl: ExpenseRepositoryImpl): ExpenseRepository

    @Binds
    @Singleton
    abstract fun bindBudgetRepository(impl: BudgetRepositoryImpl): BudgetRepository

    @Binds
    @Singleton
    abstract fun bindPendingTransactionRepository(
        impl: PendingTransactionRepositoryImpl,
    ): PendingTransactionRepository

    @Binds
    @Singleton
    abstract fun bindNotificationMonitoringRepository(
        impl: NotificationMonitoringRepositoryImpl,
    ): NotificationMonitoringRepository
}
