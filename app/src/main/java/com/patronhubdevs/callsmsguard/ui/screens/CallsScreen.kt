package com.patronhubdevs.callsmsguard.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CallAction
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.data.CallRow
import com.patronhubdevs.callsmsguard.ui.CallsViewModel
import com.patronhubdevs.callsmsguard.ui.MainViewModel
import com.patronhubdevs.callsmsguard.ui.logic.BadgeKind
import com.patronhubdevs.callsmsguard.ui.logic.clampStep
import com.patronhubdevs.callsmsguard.ui.logic.parseCallingCodes
import com.patronhubdevs.callsmsguard.ui.logic.relativeTime

@Composable
fun CallsScreen(main: MainViewModel, vm: CallsViewModel = viewModel()) {
    val s by main.settings.collectAsStateWithLifecycle()
    val roles by main.roles.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val status = ProtectionStatusEvaluator.evaluate(Capability.CALL_SCREENING, s.callProtectionEnabled, roles.call)
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }
    val contactsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        main.update { it.copy(trustAddressBook = granted) }
    }
    var codesText by remember(s.countryCodes) { mutableStateOf(s.countryCodes.joinToString(", ")) }
    var codesError by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("Call protection") }
        item {
            RoleCard("Status", status, canRequest = main.roleIntent(Capability.CALL_SCREENING) != null) {
                main.roleIntent(Capability.CALL_SCREENING)?.let { roleLauncher.launch(it) }
            }
        }
        item {
            SectionCard("Screening") {
                SwitchRow("Screen incoming calls", "Check each call against your rules on this device.", s.callProtectionEnabled) { v ->
                    main.update { it.copy(callProtectionEnabled = v) }
                }
                Text("When a call is blocked", style = MaterialTheme.typography.titleSmall)
                RadioRow("Silence it (rings silently, stays in call log)", s.blockMode == BlockMode.SILENCE) { main.update { it.copy(blockMode = BlockMode.SILENCE) } }
                RadioRow("Reject it (hung up, stays in call log)", s.blockMode == BlockMode.REJECT) { main.update { it.copy(blockMode = BlockMode.REJECT) } }
                SwitchRow("Block withheld numbers", "Calls with no caller ID.", s.blockHiddenNumbers) { v -> main.update { it.copy(blockHiddenNumbers = v) } }
                SwitchRow(
                    "Trust my address book",
                    "Never block people in your contacts. Asks for contacts permission; nothing is copied or stored.",
                    s.trustAddressBook,
                ) { v ->
                    if (!v) main.update { it.copy(trustAddressBook = false) }
                    else if (main.hasContactsPermission()) main.update { it.copy(trustAddressBook = true) }
                    else contactsPermission.launch(Manifest.permission.READ_CONTACTS)
                }
                Text("Emergency numbers and your trusted contacts are never blocked automatically.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            SectionCard("Repeated callers") {
                SwitchRow("Detect repeated calls", "Treat a number that keeps calling as unwanted.", s.repeatedEnabled) { v -> main.update { it.copy(repeatedEnabled = v) } }
                if (s.repeatedEnabled) {
                    StepperRow("Calls", s.repeatedThreshold, "calls",
                        { main.update { it.copy(repeatedThreshold = clampStep(it.repeatedThreshold, -1, 2, 50)) } },
                        { main.update { it.copy(repeatedThreshold = clampStep(it.repeatedThreshold, 1, 2, 50)) } })
                    StepperRow("Within", s.repeatedWindowMinutes, "min",
                        { main.update { it.copy(repeatedWindowMinutes = clampStep(it.repeatedWindowMinutes, -5, 1, 1440)) } },
                        { main.update { it.copy(repeatedWindowMinutes = clampStep(it.repeatedWindowMinutes, 5, 1, 1440)) } })
                }
            }
        }
        item {
            SectionCard("Country filter") {
                RadioRow("Off", s.countryFilterMode == CountryFilterMode.OFF) { main.update { it.copy(countryFilterMode = CountryFilterMode.OFF) } }
                RadioRow("Block these countries", s.countryFilterMode == CountryFilterMode.BLOCK_LISTED) { main.update { it.copy(countryFilterMode = CountryFilterMode.BLOCK_LISTED) } }
                RadioRow("Only allow these countries", s.countryFilterMode == CountryFilterMode.ALLOW_ONLY_LISTED) { main.update { it.copy(countryFilterMode = CountryFilterMode.ALLOW_ONLY_LISTED) } }
                OutlinedTextField(
                    value = codesText, onValueChange = { codesText = it; codesError = null },
                    label = { Text("Country calling codes, e.g. 7, 234, 81") },
                    isError = codesError != null, supportingText = { codesError?.let { Text(it) } },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = {
                    val r = parseCallingCodes(codesText)
                    if (r.invalid.isNotEmpty()) codesError = "Not country codes: " + r.invalid.joinToString()
                    else main.update { it.copy(countryCodes = r.codes) }
                }) { Text("Save countries") }
                if (s.countryFilterMode == CountryFilterMode.ALLOW_ONLY_LISTED) {
                    Text("Include your own country's code or its calls will be blocked. Your allow list and trusted contacts still always get through.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { SectionCard("Recent call decisions") { if (recent.isEmpty()) EmptyState("No calls screened yet.") } }
        items(recent, key = { it.id }) { CallItem(it) }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
    }
}

@Composable
private fun CallItem(c: CallRow) {
    val action = runCatching { CallAction.valueOf(c.action) }.getOrDefault(CallAction.ALLOW)
    val (label, kind) = when (action) {
        CallAction.ALLOW -> "Allowed" to BadgeKind.OK
        CallAction.SILENCE -> "Silenced" to BadgeKind.WARN
        CallAction.REJECT -> "Rejected" to BadgeKind.DANGER
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(c.canonical.ifEmpty { "Withheld number" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            StatusBadge(label, kind)
        }
        Text(c.explanation, style = MaterialTheme.typography.bodySmall)
        Text(relativeTime(c.timeMillis, System.currentTimeMillis()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
