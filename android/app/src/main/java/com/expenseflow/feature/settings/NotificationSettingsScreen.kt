package com.expenseflow.feature.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.expenseflow.core.ui.theme.ExpenseFlowSpacing
import com.expenseflow.domain.model.ListenerConnectionState
import com.expenseflow.domain.model.MonitoredAppInfo
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSettingsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NotificationSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Notification Monitoring") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(ExpenseFlowSpacing.md),
            verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.md),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.permissionGranted) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(ExpenseFlowSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
                        ) {
                            Icon(imageVector = Icons.Outlined.NotificationsActive, contentDescription = null)
                            Text(
                                text = if (state.permissionGranted) {
                                    "Notification Access: Granted"
                                } else {
                                    "Notification Access: Not Granted"
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text(
                            text = "ExpenseFlow only listens to notifications from apps you explicitly select below. Raw notification text is never stored, logged, or uploaded, and SMS/Call Log permissions are never requested.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Service status: ${
                                if (state.connectionState == ListenerConnectionState.CONNECTED) "Connected" else "Disconnected"
                            }",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm)) {
                            Button(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        },
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Open Android Settings")
                            }
                            OutlinedButton(
                                onClick = viewModel::refreshPermissionStatus,
                            ) {
                                Icon(imageVector = Icons.Outlined.Refresh, contentDescription = "Recheck")
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(ExpenseFlowSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enable Monitoring", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Off by default. Processes allowlisted packages only.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.monitoringEnabled,
                                onCheckedChange = viewModel::setMonitoringEnabled,
                            )
                        }

                        if (state.monitoringEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Pause Monitoring", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Temporarily suspend processing without clearing your allowlist.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = state.monitoringPaused,
                                    onCheckedChange = viewModel::setMonitoringPaused,
                                )
                            }
                        }

                        val lastTs = state.lastEventTimestamp
                        Text(
                            text = if (lastTs != null) {
                                "Last accepted event: ${DateFormat.getDateTimeInstance().format(Date(lastTs))}"
                            } else {
                                "Last accepted event: None"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (state.errorMessage != null) {
                item {
                    Text(
                        text = state.errorMessage!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.xs)) {
                    Text(
                        text = "Allowed Applications (${state.allowedPackages.size} selected)",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = viewModel::onSearchQueryChange,
                        placeholder = { Text("Search installed apps") },
                        leadingIcon = { Icon(imageVector = Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (state.isLoading) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(ExpenseFlowSpacing.lg), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (state.filteredApps.isEmpty()) {
                item {
                    Text(
                        text = "No matching applications found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(state.filteredApps, key = { it.packageName }) { app ->
                    AllowedAppRow(
                        app = app,
                        onToggle = { checked -> viewModel.togglePackageAllowed(app.packageName, checked) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AllowedAppRow(
    app: MonitoredAppInfo,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ExpenseFlowSpacing.md, vertical = ExpenseFlowSpacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = if (app.isInstalled) app.packageName else "${app.packageName} • App removed",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (app.isInstalled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            Switch(
                checked = app.isAllowed,
                onCheckedChange = onToggle,
            )
        }
    }
}
