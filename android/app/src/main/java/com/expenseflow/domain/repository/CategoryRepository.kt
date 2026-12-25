package com.expenseflow.domain.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.domain.model.Category
import kotlinx.coroutines.flow.Flow

interface CategoryRepository {
    fun observeCategories(): Flow<List<Category>>
    suspend fun ensureDefaultCategoriesSeeded(): AppResult<Unit>
    suspend fun getCategoryById(id: String): AppResult<Category?>
    suspend fun createCategory(name: String, icon: String, color: Long): AppResult<Category>
    suspend fun updateCategory(category: Category): AppResult<Category>
    suspend fun deleteCategory(id: String): AppResult<Unit>
}
