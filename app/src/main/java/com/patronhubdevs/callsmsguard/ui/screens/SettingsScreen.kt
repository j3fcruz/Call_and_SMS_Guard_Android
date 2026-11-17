package com.patronhubdevs.callsmsguard.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.backup.BackupCrypto
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.threat.Verdict
import com.patronhubdevs.callsmsguard.ui.MainViewModel
import com.patronhubdevs.callsmsguard.ui.SettingsViewModel
import com.patronhubdevs.callsmsguard.ui.logic.HomeCodeResult
import com.patronhubdevs.callsmsguard.ui.logic.clampStep
import com.patronhubdevs.callsmsguard.ui.logic.validateHomeCode

@Composable
fun SettingsScreen(main: MainViewModel, vm: SettingsViewModel = viewModel()) {
    val s by main.settings.collectAsStateWithLifecycle()
    val roles by main.roles.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val preview by vm.restorePreview.collectAsStateWithLifecycle()
    val restoreLoaded by vm.restoreFileLoaded.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var homeText by remember(s.homeCallingCode) { mutableStateOf(s.homeCallingCode.orEmpty()) }
    var homeMessage by remember { mutableStateOf<String?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var showRestorePass by remember { mutableStateOf(false) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val callLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }
    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.writeBackup(uri) else vm.discardPendingBackup()
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.loadRestoreFile(uri); showRestorePass = true }
    }

    notice?.let { n ->
        AlertDialog(onDismissRequest = vm::clearNotice, title = { Text("Settings") }, text = { Text(n) }, confirmButton = { TextButton(onClick = vm::clearNotice) { Text("OK") } })
    }
    if (showBackupDialog) {
        PassphraseDialog("Create encrypted backup", confirm = true, onDismiss = { showBackupDialog = false }) { pass ->
            showBackupDialog = false
            vm.prepareBackup(pass.toCharArray()) { createDoc.launch("callsmsguard-backup.phgb") }
        }
    }
    if (showRestorePass && restoreLoaded && preview == null) {
        PassphraseDialog("Backup passphrase", confirm = false, error = restoreError, onDismiss = { showRestorePass = false; vm.cancelRestore() }) { pass ->
            vm.decryptRestore(pass.toCharArray()) { e -> restoreError = e; if (e == null) showRestorePass = false }
        }
    }
    preview?.let { p ->
        ConfirmDialog(
            "Replace current data?",
            "This backup contains ${p.callRules.size} call rules, ${p.smsRules.size} sender rules, ${p.threatRules.size} content rules, ${p.trustedContacts.size} trusted contacts and ${p.quarantined.size} quarantined messages. Restoring replaces your current rules, trusted contacts, quarantine and settings.",
            "Replace", onConfirm = vm::confirmRestore, onDismiss = vm::cancelRestore,
        )
    }
    if (confirmDelete) {
        ConfirmDialog("Delete all local data?", "Rules, trusted contacts, quarantined messages, call history and events will be permanently deleted. Messages in your phone's SMS inbox are not touched.", "Delete everything",
            onConfirm = { confirmDelete = false; vm.deleteAllData() }, onDismiss = { confirmDelete = false })
    }

    val callStatus = ProtectionStatusEvaluator.evaluate(Capability.CALL_SCREENING, s.callProtectionEnabled, roles.call)
    val smsStatus = ProtectionStatusEvaluator.evaluate(Capability.SMS, s.smsProtectionEnabled, roles.sms)

    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("Settings") }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item {
            RoleCard("Call screening role", callStatus, canRequest = main.roleIntent(Capability.CALL_SCREENING) != null) {
                main.roleIntent(Capability.CALL_SCREENING)?.let { callLauncher.launch(it) }
            }
        }
        if (BuildConfig.SMS_ROLE) item {
            RoleCard("Default SMS app role", smsStatus, canRequest = main.roleIntent(Capability.SMS) != null) {
                main.roleIntent(Capability.SMS)?.let { smsLauncher.launch(it) }
            }
        }
        item {
            SectionCard("Permissions") {
                Text("This app asks only for what a feature needs, when you use it. It never asks for internet, call-log or phone-state access.", style = MaterialTheme.typography.bodySmall)
                if (BuildConfig.SMS_ROLE && Build.VERSION.SDK_INT >= 33) {
                    OutlinedButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow message notifications") }
                }
                Text("Contacts: " + if (main.hasContactsPermission()) "granted (only used if \"Trust my address book\" is on)" else "not granted", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { openAppSettings(context) }) { Text("Open app permissions") }
            }
        }
        item {
            SectionCard("Region") {
                Text("Your home country code lets numbers written in local format (like 090\u2026) be matched correctly.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    homeText, { homeText = it; homeMessage = null }, label = { Text("Home country calling code, e.g. 81") },
                    isError = homeMessage != null, supportingText = { homeMessage?.let { Text(it) } }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = {
                    when (val r = validateHomeCode(homeText)) {
                        is HomeCodeResult.Valid -> { main.update { it.copy(homeCallingCode = r.code) }; homeMessage = null }
                        is HomeCodeResult.Invalid -> homeMessage = r.message
                    }
                }) { Text("Save") }
            }
        }
        if (BuildConfig.SMS_ROLE) item {
            SectionCard("Messages") {
                Text("Quarantine messages that are", style = MaterialTheme.typography.titleSmall)
                RadioRow("Suspicious or high risk", s.quarantineThreshold == Verdict.SUSPICIOUS) { main.update { it.copy(quarantineThreshold = Verdict.SUSPICIOUS) } }
                RadioRow("High risk only", s.quarantineThreshold == Verdict.HIGH_RISK) { main.update { it.copy(quarantineThreshold = Verdict.HIGH_RISK) } }
                SwitchRow("Screen incoming messages", "Only possible while this app is your default SMS app.", s.smsProtectionEnabled) { v -> main.update { it.copy(smsProtectionEnabled = v) } }
                SwitchRow("Hide message text in notifications", "Recommended. Lock-screen notifications never show message text either way.", s.hideNotificationContent) { v -> main.update { it.copy(hideNotificationContent = v) } }
                SwitchRow(
                    "Experimental picture messages (MMS)",
                    "Off by default. Receive and send pictures, group messages and subjects. NOT yet verified with any carrier: it may fail or show errors. Needs mobile data and your carrier's MMS settings. Picture files are stored encrypted on this device.",
                    s.mmsEnabled,
                ) { v -> main.update { it.copy(mmsEnabled = v) } }
            }
        }
        item {
            SectionCard("Data") {
                StepperRow("Keep call history and events for", s.retentionDays, "days",
                    { main.update { it.copy(retentionDays = clampStep(it.retentionDays, -7, 7, 365)) } },
                    { main.update { it.copy(retentionDays = clampStep(it.retentionDays, 7, 7, 365)) } })
                Text("Quarantined messages are never removed automatically.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            SectionCard("Screen privacy") {
                SwitchRow(
                    "Hide content from screenshots and recent apps",
                    "Recommended. Messages, quarantine and rules cannot be captured or shown in the app switcher.",
                    s.secureWindow,
                ) { v -> main.update { it.copy(secureWindow = v) } }
            }
        }
        item {
            SectionCard("Encrypted backup") {
                Text("Saves rules, trusted contacts, quarantined messages and settings, encrypted with a passphrase you choose (AES-256-GCM). If you forget the passphrase the backup cannot be opened. Your SMS inbox and call history are not included.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = { showBackupDialog = true }, enabled = !busy) { Text("Create backup") }
                OutlinedButton(onClick = { restoreError = null; openDoc.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Restore from backup") }
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete all local data") }
            }
        }
        item {
            SectionCard("About and limitations") {
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                Text("\u2022 Everything runs on this device; there is no network access.", style = MaterialTheme.typography.bodySmall)
                Text("\u2022 Scam detection is rule-based and can miss or wrongly flag messages. It is not AI and uses no threat feed.", style = MaterialTheme.typography.bodySmall)
                Text("\u2022 Pictures and multimedia (MMS) messages are not supported.", style = MaterialTheme.typography.bodySmall)
                Text("\u2022 Call screening needs Android 10 or newer.", style = MaterialTheme.typography.bodySmall)
                Text("\u2022 Messages in the system inbox are stored by Android and are not encrypted by this app.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item { androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp)) }
    }
}

private fun openAppSettings(context: android.content.Context) {
    val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

@Composable
private fun PassphraseDialog(title: String, confirm: Boolean, error: String? = null, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pass, { pass = it; localError = null }, label = { Text("Passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                if (confirm) OutlinedTextField(again, { again = it; localError = null }, label = { Text("Repeat passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                val shown = localError ?: error
                if (shown != null) Text(shown, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (confirm) Text("At least ${BackupCrypto.MIN_PASSPHRASE_LENGTH} characters. There is no way to recover a forgotten passphrase.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val problem: String? = when {
                    !confirm -> null
                    else -> BackupCrypto.passphraseProblem(pass.toCharArray()) ?: (if (pass != again) "The passphrases do not match." else null)
                }
                if (problem != null) localError = problem else onSubmit(pass)
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
