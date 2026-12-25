package com.expenseflow.feature.settings

import com.expenseflow.core.common.AppResult
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationSettingsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRepository : NotificationMonitoringRepository {
        val configFlow = MutableStateFlow(NotificationMonitoringConfig())
        override val config: Flow<NotificationMonitoringConfig> = configFlow
        override val connectionState: StateFlow<ListenerConnectionState> =
            MutableStateFlow(ListenerConnectionState.DISCONNECTED)

        var accessGranted = false

        override fun isNotificationAccessGranted(): Boolean = accessGranted
        override fun updateConnectionState(state: ListenerConnectionState) {}

        override suspend fun setMonitoringEnabled(enabled: Boolean): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(monitoringEnabled = enabled)
            return AppResult.Success(Unit)
        }

        override suspend fun setMonitoringPaused(paused: Boolean): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(monitoringPaused = paused)
            return AppResult.Success(Unit)
        }

        override suspend fun addAllowedPackage(packageName: String): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(
                allowedPackages = configFlow.value.allowedPackages + packageName,
            )
            return AppResult.Success(Unit)
        }

        override suspend fun removeAllowedPackage(packageName: String): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(
                allowedPackages = configFlow.value.allowedPackages - packageName,
            )
            return AppResult.Success(Unit)
        }

        override suspend fun recordAcceptedNotificationTimestamp(timestampMillis: Long): AppResult<Unit> =
            AppResult.Success(Unit)

        override suspend fun setPendingExpiryDays(days: Int): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun getInstallableApps(allowedPackages: Set<String>): AppResult<List<MonitoredAppInfo>> =
            AppResult.Success(
                listOf(
                    MonitoredAppInfo("com.bank.app", "Bank App", true, "com.bank.app" in allowedPackages),
                ),
            )
    }

    @Test
    fun `enabling monitoring without notification access is blocked and permission refresh updates state`() = runTest {
        val repo = FakeRepository()
        val vm = NotificationSettingsViewModel(repo)
        val job = backgroundScope.launch(testDispatcher) { vm.uiState.collect() }

        assertFalse(vm.uiState.value.permissionGranted)
        vm.setMonitoringEnabled(true)
        assertFalse(vm.uiState.value.monitoringEnabled)
        assertNotNull(vm.uiState.value.errorMessage)

        repo.accessGranted = true
        vm.refreshPermissionStatus()
        assertTrue(vm.uiState.value.permissionGranted)

        vm.setMonitoringEnabled(true)
        assertTrue(vm.uiState.value.monitoringEnabled)
        assertEquals(null, vm.uiState.value.errorMessage)

        vm.togglePackageAllowed("com.bank.app", true)
        assertTrue("com.bank.app" in vm.uiState.value.allowedPackages)

        job.cancel()
    }
}
