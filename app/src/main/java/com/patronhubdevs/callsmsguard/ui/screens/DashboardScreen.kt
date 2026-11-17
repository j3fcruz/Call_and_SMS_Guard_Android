package com.patronhubdevs.callsmsguard.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.data.EventRow
import com.patronhubdevs.callsmsguard.ui.DashboardViewModel
import com.patronhubdevs.callsmsguard.ui.MainViewModel
import com.patronhubdevs.callsmsguard.ui.logic.configSummary
import com.patronhubdevs.callsmsguard.ui.logic.overallStatus
import com.patronhubdevs.callsmsguard.ui.logic.overallStatusCallsOnly
import com.patronhubdevs.callsmsguard.ui.logic.relativeTime

@Composable
fun StatTile(label: String, value: Int, modifier: Modifier = Modifier) {
    SectionCard(label, modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text("$value", style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
fun DashboardScreen(main: MainViewModel, onOpenTab: (Int) -> Unit, vm: DashboardViewModel = viewModel()) {
    val settings by main.settings.collectAsStateWithLifecycle()
    val roles by main.roles.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    val callStatus = ProtectionStatusEvaluator.evaluate(Capability.CALL_SCREENING, settings.callProtectionEnabled, roles.call)
    val smsStatus = ProtectionStatusEvaluator.evaluate(Capability.SMS, settings.smsProtectionEnabled, roles.sms)
    val overall = if (BuildConfig.SMS_ROLE) overallStatus(callStatus, smsStatus) else overallStatusCallsOnly(callStatus)

    val callLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }
    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }

    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("Dashboard") }
        item {
            SectionCard("Protection status") {
                StatusBadge(overall.headline, overall.kind)
                Text(overall.detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            RoleCard("Call protection", callStatus, canRequest = main.roleIntent(Capability.CALL_SCREENING) != null) {
                main.roleIntent(Capability.CALL_SCREENING)?.let { callLauncher.launch(it) }
            }
        }
        if (BuildConfig.SMS_ROLE) item {
            RoleCard("SMS protection", smsStatus, canRequest = main.roleIntent(Capability.SMS) != null) {
                main.roleIntent(Capability.SMS)?.let { smsLauncher.launch(it) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Blocked calls (30 days)", data.blockedCalls, Modifier.weight(1f))
                StatTile("Suspicious messages (30 days)", data.suspiciousMessages, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Trusted contacts", data.trustedContacts, Modifier.weight(1f))
                StatTile("Waiting in quarantine", data.quarantined, Modifier.weight(1f))
            }
        }
        item { ConfigCard(settings, onOpenTab) }
        item { SectionCard("Recent security events") { if (data.events.isEmpty()) EmptyState("Nothing has happened yet.") } }
        items(data.events, key = { it.id }) { EventItem(it) }
        item {
            SectionCard("Privacy") {
                Text(
                    "This app has no internet permission. Messages, contacts and call information never leave this device, and there are no accounts, ads or analytics.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
    }
}

@Composable
private fun ConfigCard(settings: AppSettings, onOpenTab: (Int) -> Unit) {
    SectionCard("Protection configuration") {
        configSummary(settings).forEach { Text("\u2022 $it", style = MaterialTheme.typography.bodyMedium) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedButton(onClick = { onOpenTab(1) }) { Text("Call settings") }
            androidx.compose.material3.OutlinedButton(onClick = { onOpenTab(4) }) { Text("Other settings") }
        }
    }
}

@Composable
private fun EventItem(e: EventRow) {
    val now = System.currentTimeMillis()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
        Text(e.title, style = MaterialTheme.typography.titleSmall)
        if (!e.details.isNullOrBlank()) Text(e.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(relativeTime(e.timeMillis, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
