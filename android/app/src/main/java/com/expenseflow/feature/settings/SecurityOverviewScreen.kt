package com.expenseflow.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.expenseflow.BuildConfig
import com.expenseflow.core.ui.theme.ExpenseFlowSpacing

@Composable
fun SecurityOverviewScreen(
    onOpenNotificationSettings: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(ExpenseFlowSpacing.md),
        verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.md),
    ) {
        Text(
            text = "Security & Privacy Defaults",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )

        SecurityItemCard(
            title = "Network Transport",
            detail = "usesCleartextTraffic=false, system trust anchors only via network_security_config.xml.",
        )
        SecurityItemCard(
            title = "Backup Exclusion",
            detail = "allowBackup=false with full_backup_content.xml and data_extraction_rules.xml excluding all domains.",
        )
        SecurityItemCard(
            title = "Permission Posture",
            detail = "Zero SMS, Call Log, or background telemetry permissions declared. Application ID: ${BuildConfig.APPLICATION_ID} (SDK ${Build.VERSION.SDK_INT}).",
        )

        Button(
            onClick = onOpenNotificationSettings,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = "Notification Monitoring Settings")
        }

        OutlinedButton(
            onClick = onNavigateBack,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = "Back to Dashboard")
        }
    }
}

@Composable
private fun SecurityItemCard(
    title: String,
    detail: String,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(ExpenseFlowSpacing.md),
            verticalArrangement = Arrangement.spacedBy(ExpenseFlowSpacing.xs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
