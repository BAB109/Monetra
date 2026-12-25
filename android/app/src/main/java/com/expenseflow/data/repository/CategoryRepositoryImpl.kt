package com.expenseflow.data.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.core.common.UuidProvider
import com.expenseflow.core.database.dao.CategoryDao
import com.expenseflow.core.database.entity.CategoryEntity
import com.expenseflow.data.local.toDomain
import com.expenseflow.data.local.toEntity
import com.expenseflow.domain.model.Category
import com.expenseflow.domain.repository.CategoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CategoryRepositoryImpl @Inject constructor(
    private val categoryDao: CategoryDao,
    private val uuidProvider: UuidProvider,
    private val clock: Clock,
    private val dispatchers: DispatcherProvider,
) : CategoryRepository {

    override fun observeCategories(): Flow<List<Category>> =
        categoryDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun ensureDefaultCategoriesSeeded(): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val now = clock.nowEpochMillis()
                val defaults = DEFAULT_CATEGORIES.map { spec ->
                    CategoryEntity(
                        id = spec.id,
                        name = spec.name,
                        icon = spec.icon,
                        color = spec.color,
                        createdAt = now,
                        updatedAt = now,
                    )
                }
                categoryDao.insertAllIgnore(defaults)
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun getCategoryById(id: String): AppResult<Category?> =
        withContext(dispatchers.io) {
            try {
                AppResult.Success(categoryDao.getById(id)?.toDomain())
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun createCategory(name: String, icon: String, color: Long): AppResult<Category> =
        withContext(dispatchers.io) {
            try {
                val trimmed = name.trim()
                require(trimmed.isNotEmpty() && trimmed.length <= 40) {
                    "Category name must be between 1 and 40 characters."
                }
                val now = clock.nowEpochMillis()
                val entity = CategoryEntity(
                    id = uuidProvider.randomUuid(),
                    name = trimmed,
                    icon = icon.trim(),
                    color = color,
                    createdAt = now,
                    updatedAt = now,
                )
                categoryDao.insert(entity)
                AppResult.Success(entity.toDomain())
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun updateCategory(category: Category): AppResult<Category> =
        withContext(dispatchers.io) {
            try {
                val trimmed = category.name.trim()
                require(trimmed.isNotEmpty() && trimmed.length <= 40) {
                    "Category name must be between 1 and 40 characters."
                }
                val updated = category.copy(
                    name = trimmed,
                    updatedAt = clock.nowEpochMillis(),
                )
                val rows = categoryDao.update(updated.toEntity())
                if (rows == 0) {
                    return@withContext AppResult.Error(NoSuchElementException("Category not found: ${category.id}"))
                }
                AppResult.Success(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun deleteCategory(id: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val rows = categoryDao.deleteById(id)
                if (rows == 0) {
                    return@withContext AppResult.Error(NoSuchElementException("Category not found: $id"))
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    private data class DefaultCategorySpec(val id: String, val name: String, val icon: String, val color: Long)

    companion object {
        private val DEFAULT_CATEGORIES = listOf(
            DefaultCategorySpec("cat-housing", "Housing & Utilities", "home", 0xFF0F766EL),
            DefaultCategorySpec("cat-food", "Food & Dining", "restaurant", 0xFFB45309L),
            DefaultCategorySpec("cat-transport", "Transport", "directions_car", 0xFF0369A1L),
            DefaultCategorySpec("cat-shopping", "Shopping", "shopping_bag", 0xFF7C3AEDL),
            DefaultCategorySpec("cat-subscriptions", "Subscriptions", "autorenew", 0xFFBE185DL),
            DefaultCategorySpec("cat-health", "Health", "medical_services", 0xFF15803DL),
            DefaultCategorySpec("cat-entertainment", "Entertainment", "movie", 0xFFEA580CL),
            DefaultCategorySpec("cat-other", "Other", "category", 0xFF475569L),
        )
    }
}
