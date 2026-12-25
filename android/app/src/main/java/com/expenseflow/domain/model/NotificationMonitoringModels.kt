package com.expenseflow.domain.model

data class NotificationMonitoringConfig(
    val monitoringEnabled: Boolean = false,
    val monitoringPaused: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val lastEventTimestamp: Long? = null,
    val pendingExpiryDays: Int = DEFAULT_PENDING_EXPIRY_DAYS,
) {
    companion object {
        const val DEFAULT_PENDING_EXPIRY_DAYS = 7
        const val MIN_PENDING_EXPIRY_DAYS = 1
        const val MAX_PENDING_EXPIRY_DAYS = 90
    }
}

data class MonitoredAppInfo(
    val packageName: String,
    val displayName: String,
    val isInstalled: Boolean,
    val isAllowed: Boolean,
)

enum class ListenerConnectionState {
    DISCONNECTED,
    CONNECTED,
}
