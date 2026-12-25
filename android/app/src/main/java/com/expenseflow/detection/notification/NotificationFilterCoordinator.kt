package com.expenseflow.detection.notification

import com.expenseflow.core.common.Clock
import com.expenseflow.detection.NotificationTransactionProcessor
import com.expenseflow.detection.model.ExtractionOutcome
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

enum class NotificationFilterOutcome {
    ACCEPTED,
    IGNORED_DISABLED,
    IGNORED_PAUSED,
    IGNORED_DISALLOWED_PACKAGE,
    IGNORED_EMPTY_OR_MALFORMED,
}

/**
 * Pure filtering coordinator for Phase 5 notification monitoring.
 * Strictly evaluates only package name and basic non-empty structure without inspecting extras.
 */
@Singleton
class NotificationFilterCoordinator @Inject constructor(
    private val repository: NotificationMonitoringRepository,
    private val processor: NotificationTransactionProcessor,
    private val clock: Clock,
) {

    fun shouldMonitor(config: NotificationMonitoringConfig, packageName: String?): NotificationFilterOutcome {
        if (!config.monitoringEnabled) return NotificationFilterOutcome.IGNORED_DISABLED
        if (config.monitoringPaused) return NotificationFilterOutcome.IGNORED_PAUSED
        val pkg = packageName?.trim()
        if (pkg.isNullOrEmpty()) return NotificationFilterOutcome.IGNORED_EMPTY_OR_MALFORMED
        if (pkg !in config.allowedPackages) return NotificationFilterOutcome.IGNORED_DISALLOWED_PACKAGE
        return NotificationFilterOutcome.ACCEPTED
    }

    suspend fun canInspectNotification(packageName: String?): NotificationFilterOutcome {
        val config = repository.config.first()
        return shouldMonitor(config, packageName)
    }

    suspend fun onNotificationPosted(
        packageName: String?,
        hasNotificationObject: Boolean,
        isGroupSummary: Boolean,
        payloadProvider: () -> RawNotificationInput? = { null },
    ): NotificationFilterOutcome {
        val gate = canInspectNotification(packageName)
        if (gate != NotificationFilterOutcome.ACCEPTED) {
            return gate
        }
        if (!hasNotificationObject || isGroupSummary) {
            return NotificationFilterOutcome.IGNORED_EMPTY_OR_MALFORMED
        }

        // Process notification content strictly in memory; never persist or log raw payload.
        val payload = payloadProvider()
        if (payload != null) {
            val outcome = processor.process(payload)
            if (outcome is ExtractionOutcome.Accepted) {
                repository.recordAcceptedNotificationTimestamp(clock.nowEpochMillis())
            }
        } else {
            repository.recordAcceptedNotificationTimestamp(clock.nowEpochMillis())
        }
        return NotificationFilterOutcome.ACCEPTED
    }

    suspend fun onNotificationRemoved(packageName: String?): Boolean {
        val config = repository.config.first()
        return shouldMonitor(config, packageName) == NotificationFilterOutcome.ACCEPTED
    }

    fun onListenerConnected() {
        repository.updateConnectionState(ListenerConnectionState.CONNECTED)
    }

    fun onListenerDisconnected() {
        repository.updateConnectionState(ListenerConnectionState.DISCONNECTED)
    }
}
