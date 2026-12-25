package com.expenseflow.detection.notification

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.expenseflow.core.common.AppResult
import com.expenseflow.core.common.DispatcherProvider
import com.expenseflow.data.repository.NotificationMonitoringRepositoryImpl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NotificationMonitoringInstrumentationTest {

    private lateinit var context: Context
    private lateinit var prefsFile: File
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: NotificationMonitoringRepositoryImpl

    private val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = Dispatchers.Main
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefsFile = File(context.filesDir, "test_monitoring_prefs_${System.nanoTime()}.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(produceFile = { prefsFile })
        repository = NotificationMonitoringRepositoryImpl(context, dataStore, dispatchers)
    }

    @After
    fun tearDown() {
        prefsFile.delete()
    }

    @Test
    fun allowlistPersistsInDataStoreAndHandlesUninstalledAppsGracefully() = runBlocking {
        assertTrue(repository.addAllowedPackage("com.nonexistent.uninstalled.wallet") is AppResult.Success)
        val config = repository.config.first()
        assertTrue("com.nonexistent.uninstalled.wallet" in config.allowedPackages)

        val appsResult = repository.getInstallableApps(config.allowedPackages)
        assertTrue(appsResult is AppResult.Success)
        val apps = (appsResult as AppResult.Success).data
        val uninstalledEntry = apps.firstOrNull { it.packageName == "com.nonexistent.uninstalled.wallet" }
        assertTrue(uninstalledEntry != null)
        assertFalse(uninstalledEntry!!.isInstalled)
        assertTrue(uninstalledEntry.isAllowed)
        assertTrue(uninstalledEntry.displayName.contains("Uninstalled"))

        assertTrue(repository.removeAllowedPackage("com.nonexistent.uninstalled.wallet") is AppResult.Success)
        assertFalse("com.nonexistent.uninstalled.wallet" in repository.config.first().allowedPackages)
    }

    @Test
    fun preferencesStoreOnlyPrimitiveMonitoringKeysWithoutRawNotificationText(): Unit = runBlocking {
        repository.setMonitoringEnabled(true)
        repository.addAllowedPackage("com.example.upi")
        repository.recordAcceptedNotificationTimestamp(123456789L)

        val rawKeys = dataStore.data.first().asMap().keys.map { it.name }.toSet()
        assertEquals(
            setOf("monitoring_enabled", "allowed_packages", "last_event_timestamp"),
            rawKeys,
        )
        // Clear preferences cleanly
        dataStore.edit { it.clear() }
        Unit
    }
}
