package com.expenseflow.detection.notification

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ExpenseNotificationListenerService : NotificationListenerService() {

    @Inject
    lateinit var coordinator: NotificationFilterCoordinator

    @Inject
    lateinit var repository: NotificationMonitoringRepository

    @Inject
    lateinit var dispatchers: DispatcherProvider

    private val serviceJob = SupervisorJob()
    private val serviceScope by lazy { CoroutineScope(serviceJob + dispatchers.default) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        coordinator.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        coordinator.onListenerDisconnected()
        serviceScope.launch {
            val enabled = repository.config.first().monitoringEnabled
            if (enabled) {
                requestRebind(ComponentName(this@ExpenseNotificationListenerService, ExpenseNotificationListenerService::class.java))
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val packageName = sbn.packageName
        val notification = sbn.notification
        val hasNotification = notification != null
        val isGroupSummary = notification != null && (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val postTime = sbn.postTime

        serviceScope.launch {
            coordinator.onNotificationPosted(
                packageName = packageName,
                hasNotificationObject = hasNotification,
                isGroupSummary = isGroupSummary,
                payloadProvider = {
                    val extras = notification?.extras ?: return@onNotificationPosted null
                    RawNotificationInput(
                        packageName = packageName.orEmpty(),
                        title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
                        bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
                        postedAtMillis = postTime,
                    )
                },
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val packageName = sbn?.packageName ?: return
        serviceScope.launch {
            coordinator.onNotificationRemoved(packageName)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
