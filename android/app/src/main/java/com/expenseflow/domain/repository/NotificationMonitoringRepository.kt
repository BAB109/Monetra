package com.expenseflow.domain.repository

import com.expenseflow.core.common.AppResult
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface NotificationMonitoringRepository {
    val config: Flow<NotificationMonitoringConfig>
    val connectionState: StateFlow<ListenerConnectionState>

    fun isNotificationAccessGranted(): Boolean
    fun updateConnectionState(state: ListenerConnectionState)

    suspend fun setMonitoringEnabled(enabled: Boolean): AppResult<Unit>
    suspend fun setMonitoringPaused(paused: Boolean): AppResult<Unit>
    suspend fun addAllowedPackage(packageName: String): AppResult<Unit>
    suspend fun removeAllowedPackage(packageName: String): AppResult<Unit>
    suspend fun recordAcceptedNotificationTimestamp(timestampMillis: Long): AppResult<Unit>
    suspend fun setPendingExpiryDays(days: Int): AppResult<Unit>
    suspend fun getInstallableApps(allowedPackages: Set<String>): AppResult<List<MonitoredAppInfo>>
}
