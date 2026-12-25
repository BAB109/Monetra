package com.expenseflow.detection.notification

import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.Clock
import com.expenseflow.detection.ExtractedTransactionSink
import com.expenseflow.detection.NotificationTransactionProcessor
import com.expenseflow.detection.classifier.TransactionClassifier
import com.expenseflow.detection.model.ExtractedTransaction
import com.expenseflow.detection.model.RawNotificationInput
import com.expenseflow.detection.parser.AmountExtractor
import com.expenseflow.detection.parser.BankCardAlertParsingStrategy
import com.expenseflow.detection.parser.DateTimeExtractor
import com.expenseflow.detection.parser.ExtractionValidator
import com.expenseflow.detection.parser.MerchantExtractor
import com.expenseflow.detection.parser.NotificationTextNormalizer
import com.expenseflow.detection.parser.TransactionReferenceExtractor
import com.expenseflow.detection.parser.UpiWalletParsingStrategy
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import com.expenseflow.domain.model.NotificationMonitoringConfig
import com.expenseflow.domain.repository.NotificationMonitoringRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationFilterCoordinatorTest {

    private class FakeMonitoringRepository(
        initialConfig: NotificationMonitoringConfig = NotificationMonitoringConfig(),
    ) : NotificationMonitoringRepository {
        val configFlow = MutableStateFlow(initialConfig)
        override val config: Flow<NotificationMonitoringConfig> = configFlow

        private val _connection = MutableStateFlow(ListenerConnectionState.DISCONNECTED)
        override val connectionState: StateFlow<ListenerConnectionState> = _connection

        var accessGranted = false
        val recordedTimestamps = mutableListOf<Long>()

        override fun isNotificationAccessGranted(): Boolean = accessGranted
        override fun updateConnectionState(state: ListenerConnectionState) {
            _connection.value = state
        }

        override suspend fun setMonitoringEnabled(enabled: Boolean): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(monitoringEnabled = enabled)
            return AppResult.Success(Unit)
        }

        override suspend fun setMonitoringPaused(paused: Boolean): AppResult<Unit> {
            configFlow.value = configFlow.value.copy(monitoringPaused = paused)
            return AppResult.Success(Unit)
        }

        override suspend fun addAllowedPackage(packageName: String): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun removeAllowedPackage(packageName: String): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun recordAcceptedNotificationTimestamp(timestampMillis: Long): AppResult<Unit> {
            recordedTimestamps.add(timestampMillis)
            configFlow.value = configFlow.value.copy(lastEventTimestamp = timestampMillis)
            return AppResult.Success(Unit)
        }

        override suspend fun setPendingExpiryDays(days: Int): AppResult<Unit> = AppResult.Success(Unit)

        override suspend fun getInstallableApps(allowedPackages: Set<String>): AppResult<List<MonitoredAppInfo>> =
            AppResult.Success(emptyList())
    }

    private val fixedClock = object : Clock {
        override fun nowEpochMillis(): Long = 1_766_580_000_000L
    }

    private fun buildProcessor(): NotificationTransactionProcessor {
        val classifier = TransactionClassifier()
        val amount = AmountExtractor()
        val merchant = MerchantExtractor()
        val date = DateTimeExtractor()
        val ref = TransactionReferenceExtractor()
        return NotificationTransactionProcessor(
            normalizer = NotificationTextNormalizer(),
            upiStrategy = UpiWalletParsingStrategy(classifier, amount, merchant, date, ref),
            bankCardStrategy = BankCardAlertParsingStrategy(classifier, amount, merchant, date, ref),
            validator = ExtractionValidator(),
            sink = object : ExtractedTransactionSink {
                override suspend fun onTransactionExtracted(transaction: ExtractedTransaction) {}
            },
            clock = fixedClock,
        )
    }

    @Test
    fun `monitoring disabled rejects notifications even from allowlisted package`() = runTest {
        val repo = FakeMonitoringRepository(
            NotificationMonitoringConfig(
                monitoringEnabled = false,
                allowedPackages = setOf("com.bank.app"),
            ),
        )
        val coordinator = NotificationFilterCoordinator(repo, buildProcessor(), fixedClock)

        var payloadInspected = false
        val outcome = coordinator.onNotificationPosted(
            "com.bank.app",
            hasNotificationObject = true,
            isGroupSummary = false,
            payloadProvider = {
                payloadInspected = true
                RawNotificationInput("com.bank.app", "Paid", "Paid ₹100", null, 1L)
            },
        )
        assertEquals(NotificationFilterOutcome.IGNORED_DISABLED, outcome)
        assertFalse(payloadInspected)
        assertTrue(repo.recordedTimestamps.isEmpty())
    }

    @Test
    fun `allowed package is accepted and records timestamp without storing content`() = runTest {
        val repo = FakeMonitoringRepository(
            NotificationMonitoringConfig(
                monitoringEnabled = true,
                monitoringPaused = false,
                allowedPackages = setOf("com.bank.app"),
            ),
        )
        val coordinator = NotificationFilterCoordinator(repo, buildProcessor(), fixedClock)

        val outcome = coordinator.onNotificationPosted("com.bank.app", hasNotificationObject = true, isGroupSummary = false)
        assertEquals(NotificationFilterOutcome.ACCEPTED, outcome)
        assertEquals(listOf(1_766_580_000_000L), repo.recordedTimestamps)
        assertEquals(1_766_580_000_000L, repo.configFlow.value.lastEventTimestamp)
    }

    @Test
    fun `disallowed package is rejected immediately without inspecting payload`() = runTest {
        val repo = FakeMonitoringRepository(
            NotificationMonitoringConfig(
                monitoringEnabled = true,
                allowedPackages = setOf("com.bank.app"),
            ),
        )
        val coordinator = NotificationFilterCoordinator(repo, buildProcessor(), fixedClock)

        var payloadInspected = false
        val outcome = coordinator.onNotificationPosted(
            "com.chat.app",
            hasNotificationObject = true,
            isGroupSummary = false,
            payloadProvider = {
                payloadInspected = true
                RawNotificationInput("com.chat.app", "OTP", "1234", null, 1L)
            },
        )
        assertEquals(NotificationFilterOutcome.IGNORED_DISALLOWED_PACKAGE, outcome)
        assertFalse(payloadInspected)
        assertNull(repo.configFlow.value.lastEventTimestamp)
    }

    @Test
    fun `empty, null, or group summary notifications are safely ignored`() = runTest {
        val repo = FakeMonitoringRepository(
            NotificationMonitoringConfig(
                monitoringEnabled = true,
                allowedPackages = setOf("com.bank.app"),
            ),
        )
        val coordinator = NotificationFilterCoordinator(repo, buildProcessor(), fixedClock)

        assertEquals(
            NotificationFilterOutcome.IGNORED_EMPTY_OR_MALFORMED,
            coordinator.onNotificationPosted(null, hasNotificationObject = true, isGroupSummary = false),
        )
        assertEquals(
            NotificationFilterOutcome.IGNORED_EMPTY_OR_MALFORMED,
            coordinator.onNotificationPosted("com.bank.app", hasNotificationObject = false, isGroupSummary = false),
        )
        assertEquals(
            NotificationFilterOutcome.IGNORED_EMPTY_OR_MALFORMED,
            coordinator.onNotificationPosted("com.bank.app", hasNotificationObject = true, isGroupSummary = true),
        )
        assertTrue(repo.recordedTimestamps.isEmpty())
    }

    @Test
    fun `notification removal callback respects allowlist and service connection state updates`() = runTest {
        val repo = FakeMonitoringRepository(
            NotificationMonitoringConfig(
                monitoringEnabled = true,
                allowedPackages = setOf("com.bank.app"),
            ),
        )
        val coordinator = NotificationFilterCoordinator(repo, buildProcessor(), fixedClock)

        assertTrue(coordinator.onNotificationRemoved("com.bank.app"))
        assertFalse(coordinator.onNotificationRemoved("com.other.app"))

        assertEquals(ListenerConnectionState.DISCONNECTED, repo.connectionState.value)
        coordinator.onListenerConnected()
        assertEquals(ListenerConnectionState.CONNECTED, repo.connectionState.value)
        coordinator.onListenerDisconnected()
        assertEquals(ListenerConnectionState.DISCONNECTED, repo.connectionState.value)
    }
}
