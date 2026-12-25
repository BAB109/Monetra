package com.expenseflow.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.detection.notification.ExpenseNotificationListenerService
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

class NotificationMonitoringRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dataStore: DataStore<Preferences>,
    private val dispatchers: DispatcherProvider,
) : NotificationMonitoringRepository {

    private val _connectionState = MutableStateFlow(ListenerConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ListenerConnectionState> = _connectionState.asStateFlow()

    override val config: Flow<NotificationMonitoringConfig> = dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { prefs ->
            NotificationMonitoringConfig(
                monitoringEnabled = prefs[KEY_MONITORING_ENABLED] ?: false,
                monitoringPaused = prefs[KEY_MONITORING_PAUSED] ?: false,
                allowedPackages = prefs[KEY_ALLOWED_PACKAGES] ?: emptySet(),
                lastEventTimestamp = prefs[KEY_LAST_EVENT_TIMESTAMP],
                pendingExpiryDays = (prefs[KEY_PENDING_EXPIRY_DAYS]
                    ?: NotificationMonitoringConfig.DEFAULT_PENDING_EXPIRY_DAYS)
                    .coerceIn(
                        NotificationMonitoringConfig.MIN_PENDING_EXPIRY_DAYS,
                        NotificationMonitoringConfig.MAX_PENDING_EXPIRY_DAYS,
                    ),
            )
        }

    override fun isNotificationAccessGranted(): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ) ?: return false

        val expectedComponent = ComponentName(context, ExpenseNotificationListenerService::class.java)
        val expectedFlat = expectedComponent.flattenToString()
        val expectedShort = expectedComponent.flattenToShortString()

        return enabledListeners
            .split(':')
            .map { it.trim() }
            .any { it == expectedFlat || it == expectedShort }
    }

    override fun updateConnectionState(state: ListenerConnectionState) {
        _connectionState.value = state
    }

    override suspend fun setMonitoringEnabled(enabled: Boolean): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                dataStore.edit { prefs ->
                    prefs[KEY_MONITORING_ENABLED] = enabled
                    if (!enabled) {
                        prefs[KEY_MONITORING_PAUSED] = false
                    }
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun setMonitoringPaused(paused: Boolean): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                dataStore.edit { prefs ->
                    prefs[KEY_MONITORING_PAUSED] = paused
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun addAllowedPackage(packageName: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val cleanPkg = packageName.trim()
                require(cleanPkg.isNotEmpty() && cleanPkg != context.packageName) {
                    "Invalid package name."
                }
                dataStore.edit { prefs ->
                    val current = prefs[KEY_ALLOWED_PACKAGES] ?: emptySet()
                    prefs[KEY_ALLOWED_PACKAGES] = current + cleanPkg
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun removeAllowedPackage(packageName: String): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                val cleanPkg = packageName.trim()
                dataStore.edit { prefs ->
                    val current = prefs[KEY_ALLOWED_PACKAGES] ?: emptySet()
                    prefs[KEY_ALLOWED_PACKAGES] = current - cleanPkg
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun recordAcceptedNotificationTimestamp(timestampMillis: Long): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                dataStore.edit { prefs ->
                    prefs[KEY_LAST_EVENT_TIMESTAMP] = timestampMillis
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun setPendingExpiryDays(days: Int): AppResult<Unit> =
        withContext(dispatchers.io) {
            try {
                require(
                    days in NotificationMonitoringConfig.MIN_PENDING_EXPIRY_DAYS..NotificationMonitoringConfig.MAX_PENDING_EXPIRY_DAYS,
                ) {
                    "Expiry days must be between 1 and 90."
                }
                dataStore.edit { prefs ->
                    prefs[KEY_PENDING_EXPIRY_DAYS] = days
                }
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    override suspend fun getInstallableApps(allowedPackages: Set<String>): AppResult<List<MonitoredAppInfo>> =
        withContext(dispatchers.io) {
            try {
                val pm = context.packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(
                        launcherIntent,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(launcherIntent, 0)
                }

                val installedMap = linkedMapOf<String, MonitoredAppInfo>()
                for (info in resolved) {
                    val pkg = info.activityInfo?.packageName ?: continue
                    if (pkg == context.packageName || installedMap.containsKey(pkg)) continue
                    val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
                    installedMap[pkg] = MonitoredAppInfo(
                        packageName = pkg,
                        displayName = label,
                        isInstalled = true,
                        isAllowed = pkg in allowedPackages,
                    )
                }

                // Gracefully include allowlisted apps that have since been uninstalled
                val uninstalledAllowed = allowedPackages
                    .filter { it !in installedMap }
                    .map { pkg ->
                        MonitoredAppInfo(
                            packageName = pkg,
                            displayName = "$pkg (Uninstalled)",
                            isInstalled = false,
                            isAllowed = true,
                        )
                    }

                val sorted = (installedMap.values + uninstalledAllowed).sortedWith(
                    compareByDescending<MonitoredAppInfo> { it.isAllowed }
                        .thenBy { it.isInstalled.not() }
                        .thenBy { it.displayName.lowercase() },
                )
                AppResult.Success(sorted)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppResult.Error(t)
            }
        }

    companion object {
        private val KEY_MONITORING_ENABLED = booleanPreferencesKey("monitoring_enabled")
        private val KEY_MONITORING_PAUSED = booleanPreferencesKey("monitoring_paused")
        private val KEY_ALLOWED_PACKAGES = stringSetPreferencesKey("allowed_packages")
        private val KEY_LAST_EVENT_TIMESTAMP = longPreferencesKey("last_event_timestamp")
        private val KEY_PENDING_EXPIRY_DAYS = androidx.datastore.preferences.core.intPreferencesKey("pending_expiry_days")
    }
}
