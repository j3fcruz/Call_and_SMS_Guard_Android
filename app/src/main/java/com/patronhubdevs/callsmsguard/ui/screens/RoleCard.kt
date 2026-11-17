package com.patronhubdevs.callsmsguard.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.patronhubdevs.callsmsguard.ui.logic.roleDisclosure
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.CapabilityStatus
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatus
import com.patronhubdevs.callsmsguard.ui.logic.statusBadge
import com.patronhubdevs.callsmsguard.ui.logic.statusLabel

/** Opens Android's "default apps" screen, where a role can be changed or taken away. */
fun openDefaultAppsSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Status of one protection plus the action that makes sense for it: request the role when it is
 * missing, or open system settings to review/remove it (Android has no API for an app to give a
 * role up by itself).
 */
@Composable
fun RoleCard(
    title: String,
    status: CapabilityStatus,
    canRequest: Boolean,
    onRequest: () -> Unit,
) {
    val context = LocalContext.current
    var showDisclosure by remember { mutableStateOf(false) }
    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text("Before you continue") },
            text = { Text(roleDisclosure(status.capability)) },
            confirmButton = { TextButton(onClick = { showDisclosure = false; onRequest() }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { showDisclosure = false }) { Text("Not now") } },
        )
    }
    SectionCard(title) {
        StatusBadge(statusLabel(status.status), statusBadge(status.status))
        androidx.compose.material3.Text(status.headline, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
        androidx.compose.material3.Text(status.detail, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (status.status) {
                ProtectionStatus.ROLE_REQUIRED ->
                    if (canRequest) Button(onClick = { showDisclosure = true }) {
                        Text(if (status.capability == Capability.SMS) "Set as default SMS app" else "Set as call screening app")
                    }
                ProtectionStatus.ACTIVE, ProtectionStatus.DISABLED_BY_USER ->
                    OutlinedButton(onClick = { openDefaultAppsSettings(context) }) { Text("Manage in Android settings") }
                ProtectionStatus.UNSUPPORTED -> Unit
            }
        }
    }
}
