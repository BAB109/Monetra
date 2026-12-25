package com.expenseflow.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.expenseflow.core.common.AppResult
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationSettingsUiState(
    val isLoading: Boolean = true,
    val permissionGranted: Boolean = false,
    val connectionState: ListenerConnectionState = ListenerConnectionState.DISCONNECTED,
    val monitoringEnabled: Boolean = false,
    val monitoringPaused: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val lastEventTimestamp: Long? = null,
    val apps: List<MonitoredAppInfo> = emptyList(),
    val searchQuery: String = "",
    val errorMessage: String? = null,
) {
    val filteredApps: List<MonitoredAppInfo>
        get() {
            val q = searchQuery.trim().lowercase()
            if (q.isEmpty()) return apps
            return apps.filter {
                it.displayName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
}

@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val repository: NotificationMonitoringRepository,
) : ViewModel() {

    private val permissionGrantedFlow = MutableStateFlow(repository.isNotificationAccessGranted())
    private val appsFlow = MutableStateFlow<List<MonitoredAppInfo>>(emptyList())
    private val searchQueryFlow = MutableStateFlow("")
    private val errorFlow = MutableStateFlow<String?>(null)
    private val loadingAppsFlow = MutableStateFlow(true)

    val uiState: StateFlow<NotificationSettingsUiState> = combine(
        repository.config,
        repository.connectionState,
        permissionGrantedFlow,
        appsFlow,
        searchQueryFlow,
        errorFlow,
        loadingAppsFlow,
    ) { values ->
        val config = values[0] as NotificationMonitoringConfig
        val connection = values[1] as ListenerConnectionState
        val granted = values[2] as Boolean
        @Suppress("UNCHECKED_CAST")
        val apps = values[3] as List<MonitoredAppInfo>
        val query = values[4] as String
        val error = values[5] as String?
        val loading = values[6] as Boolean

        NotificationSettingsUiState(
            isLoading = loading,
            permissionGranted = granted,
            connectionState = connection,
            monitoringEnabled = config.monitoringEnabled,
            monitoringPaused = config.monitoringPaused,
            allowedPackages = config.allowedPackages,
            lastEventTimestamp = config.lastEventTimestamp,
            apps = apps,
            searchQuery = query,
            errorMessage = error,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NotificationSettingsUiState(),
    )

    init {
        viewModelScope.launch {
            repository.config.collect { config ->
                loadApps(config.allowedPackages)
            }
        }
    }

    fun refreshPermissionStatus() {
        permissionGrantedFlow.value = repository.isNotificationAccessGranted()
    }

    fun onSearchQueryChange(query: String) {
        searchQueryFlow.value = query
    }

    fun setMonitoringEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !repository.isNotificationAccessGranted()) {
                permissionGrantedFlow.value = false
                errorFlow.value = "Grant notification access in Android settings before enabling monitoring."
                return@launch
            }
            when (val res = repository.setMonitoringEnabled(enabled)) {
                is AppResult.Success -> errorFlow.value = null
                is AppResult.Error -> errorFlow.value = res.message
            }
        }
    }

    fun setMonitoringPaused(paused: Boolean) {
        viewModelScope.launch {
            when (val res = repository.setMonitoringPaused(paused)) {
                is AppResult.Success -> errorFlow.value = null
                is AppResult.Error -> errorFlow.value = res.message
            }
        }
    }

    fun togglePackageAllowed(packageName: String, allow: Boolean) {
        viewModelScope.launch {
            val res = if (allow) {
                repository.addAllowedPackage(packageName)
            } else {
                repository.removeAllowedPackage(packageName)
            }
            when (res) {
                is AppResult.Success -> errorFlow.value = null
                is AppResult.Error -> errorFlow.value = res.message
            }
        }
    }

    private suspend fun loadApps(allowedPackages: Set<String>) {
        loadingAppsFlow.value = true
        when (val res = repository.getInstallableApps(allowedPackages)) {
            is AppResult.Success -> {
                appsFlow.value = res.data
                loadingAppsFlow.value = false
            }
            is AppResult.Error -> {
                errorFlow.value = res.message
                loadingAppsFlow.value = false
            }
        }
    }
}
