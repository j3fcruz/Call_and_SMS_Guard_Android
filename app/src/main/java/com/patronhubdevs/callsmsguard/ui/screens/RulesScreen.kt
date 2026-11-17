package com.patronhubdevs.callsmsguard.ui.screens

import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.threat.ThreatRuleValidator
import com.patronhubdevs.callsmsguard.data.RuleScope
import com.patronhubdevs.callsmsguard.ui.RulesViewModel
import com.patronhubdevs.callsmsguard.ui.logic.BadgeKind
import com.patronhubdevs.callsmsguard.ui.logic.describeRule

@Composable
fun RulesScreen(vm: RulesViewModel = viewModel()) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp)) { ScreenTitle("Rules") }
        TabRow(selectedTabIndex = tab) {
            listOf("Calls", "Senders", "Content", "Trusted").forEachIndexed { i, l -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(l) }) }
        }
        when (tab) {
            0 -> NumberRulesTab(vm, RuleScope.CALL)
            1 -> NumberRulesTab(vm, RuleScope.SMS)
            2 -> ThreatRulesTab(vm)
            else -> TrustedTab(vm)
        }
    }
}

@Composable
private fun NumberRulesTab(vm: RulesViewModel, scope: RuleScope) {
    val rules by (if (scope == RuleScope.CALL) vm.callRules else vm.smsRules).collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    val noun = if (scope == RuleScope.CALL) "number" else "sender"
    if (adding) AddNumberRuleDialog(scope, onDismiss = { adding = false }, onAdd = { a, k, raw, label, done -> vm.addNumberRule(scope, a, k, raw, label) { err -> if (err == null) adding = false; done(err) } })

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                if (scope == RuleScope.CALL) "Allow list calls always ring. Block list calls are silenced or rejected (see Calls tab). An exact number beats a prefix, a longer prefix beats a shorter one, and Allow wins a tie."
                else "Allowed senders always reach your inbox. Blocked senders are held in quarantine, never deleted. Sender names like \"MyBank\" are matched ignoring case.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = null); Text(" Add $noun rule") }
        }
        if (rules.isEmpty()) item { EmptyState("No $noun rules yet.") }
        items(rules, key = { it.id }) { r -> RuleRow(r) { vm.deleteNumberRule(r.id) } }
    }
}

@Composable
private fun RuleRow(r: NumberRule, onDelete: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(if (r.action == RuleAction.ALLOW) "Allow" else "Block", if (r.action == RuleAction.ALLOW) BadgeKind.OK else BadgeKind.DANGER)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp).semantics(mergeDescendants = true) {}) {
                Text(describeRule(r), style = MaterialTheme.typography.bodyLarge)
                r.label?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete rule ${describeRule(r)}") }
        }
        HorizontalDivider()
    }
}

@Composable
private fun AddNumberRuleDialog(scope: RuleScope, onDismiss: () -> Unit, onAdd: (RuleAction, MatchKind, String, String?, (String?) -> Unit) -> Unit) {
    var action by remember { mutableStateOf(RuleAction.BLOCK) }
    var kind by remember { mutableStateOf(MatchKind.EXACT) }
    var raw by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Add rule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RadioRow("Block", action == RuleAction.BLOCK) { action = RuleAction.BLOCK }
                RadioRow("Allow", action == RuleAction.ALLOW) { action = RuleAction.ALLOW }
                RadioRow("Exact match", kind == MatchKind.EXACT) { kind = MatchKind.EXACT }
                RadioRow("Starts with (prefix)", kind == MatchKind.PREFIX) { kind = MatchKind.PREFIX }
                OutlinedTextField(
                    raw, { raw = it; error = null },
                    label = { Text(if (scope == RuleScope.CALL) "Number or prefix, e.g. +81 120" else "Number, prefix or sender name") },
                    isError = error != null, supportingText = { error?.let { Text(it) } }, singleLine = true,
                )
                OutlinedTextField(label, { label = it }, label = { Text("Note (optional)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(action, kind, raw, label.ifBlank { null }) { e -> error = e } }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ThreatRulesTab(vm: RulesViewModel) {
    val rules by vm.threatRules.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    if (adding) AddThreatRuleDialog(onDismiss = { adding = false }) { n, p, rx, cs, w, done -> vm.addThreatRule(n, p, rx, cs, w) { e -> if (e == null) adding = false; done(e) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Your own keyword or regular-expression rules add to a message's risk score. A matching rule is always shown in the explanation. Messages are scanned only on this device.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = null); Text(" Add content rule") }
        }
        if (rules.isEmpty()) item { EmptyState("No custom content rules. The built-in checks are always on.") }
        items(rules, key = { it.id }) { r ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall)
                        Text((if (r.isRegex) "Regex: " else "Keyword: ") + r.pattern + "  \u2022  weight ${r.weight}" + if (r.caseSensitive) "  \u2022  case-sensitive" else "", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = r.enabled, onCheckedChange = { vm.setThreatRuleEnabled(r.id, it) }, modifier = Modifier.semantics { contentDescription = "Rule ${r.name} enabled" })
                    IconButton(onClick = { vm.deleteThreatRule(r.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete rule ${r.name}") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun AddThreatRuleDialog(onDismiss: () -> Unit, onAdd: (String, String, Boolean, Boolean, Int, (String?) -> Unit) -> Unit) {
    var name by remember { mutableStateOf("") }
    var pattern by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var caseSensitive by remember { mutableStateOf(false) }
    var weight by remember { mutableStateOf("30") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Add content rule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(pattern, { pattern = it; error = null }, label = { Text(if (regex) "Regular expression" else "Keyword or phrase") }, isError = error != null, supportingText = { error?.let { Text(it) } })
                SwitchRow("Regular expression", null, regex) { regex = it }
                SwitchRow("Case-sensitive", null, caseSensitive) { caseSensitive = it }
                OutlinedTextField(weight, { weight = it.filter(Char::isDigit).take(2) }, label = { Text("Weight 1\u2013${ThreatRuleValidator.MAX_WEIGHT} (30 = suspicious)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(name, pattern, regex, caseSensitive, weight.toIntOrNull() ?: 0) { e -> error = e } }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun TrustedTab(vm: RulesViewModel) {
    val trusted by vm.trusted.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    // The system contact picker hands back one chosen contact without this app holding READ_CONTACTS.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            try {
                context.contentResolver.query(
                    uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null,
                )?.use { c ->
                    if (c.moveToFirst()) vm.addTrusted(c.getString(1).orEmpty(), c.getString(0).orEmpty()) { error = it }
                }
            } catch (e: Exception) {
                error = "Could not read that contact."
            }
        }
    }
    if (adding) AddTrustedDialog(onDismiss = { adding = false }) { n, num, done -> vm.addTrusted(n, num) { e -> if (e == null) adding = false; done(e) } }
    error?.let { e ->
        AlertDialog(onDismissRequest = { error = null }, title = { Text("Trusted contacts") }, text = { Text(e) }, confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Trusted contacts are never blocked, whatever any other rule says. Their calls always ring and their messages always reach your inbox.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { adding = true }) { Text("Add number") }
                OutlinedButton(onClick = {
                    picker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                }) { Text("Pick from contacts") }
            }
        }
        if (trusted.isEmpty()) item { EmptyState("No trusted contacts yet.") }
        items(trusted, key = { it.id }) { c ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(c.name, style = MaterialTheme.typography.titleSmall)
                        Text(c.canonical, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { vm.deleteTrusted(c.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Remove ${c.name}") }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun AddTrustedDialog(onDismiss: () -> Unit, onAdd: (String, String, (String?) -> Unit) -> Unit) {
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Add trusted contact") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(number, { number = it; error = null }, label = { Text("Phone number") }, isError = error != null, supportingText = { error?.let { Text(it) } }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(name, number) { e -> error = e } }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
