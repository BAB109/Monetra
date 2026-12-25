package com.expenseflow.core.common

sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Error(val cause: Throwable, val message: String = cause.message ?: "Operation failed") :
        AppResult<Nothing>
}
