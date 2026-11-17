package com.patronhubdevs.callsmsguard.ui.screens

import android.Manifest
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.patronhubdevs.callsmsguard.core.mms.MmsDirection
import com.patronhubdevs.callsmsguard.core.mms.MmsLimits
import com.patronhubdevs.callsmsguard.core.mms.MmsRecord
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.data.AttachmentInfo
import com.patronhubdevs.callsmsguard.ui.ChatEntry
import com.patronhubdevs.callsmsguard.ui.ConversationRef
import com.patronhubdevs.callsmsguard.ui.logic.formatBytes
import com.patronhubdevs.callsmsguard.ui.logic.mmsNeedsRetryButton
import com.patronhubdevs.callsmsguard.ui.logic.mmsStatusLabel
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.role.ProtectionStatusEvaluator
import com.patronhubdevs.callsmsguard.core.threat.ScanResult
import com.patronhubdevs.callsmsguard.platform.SmsRow
import com.patronhubdevs.callsmsguard.ui.LaunchRequest
import com.patronhubdevs.callsmsguard.ui.MainViewModel
import com.patronhubdevs.callsmsguard.ui.MessagesViewModel
import com.patronhubdevs.callsmsguard.ui.logic.relativeTime
import com.patronhubdevs.callsmsguard.ui.logic.verdictBadge

@Composable
fun MessagesScreen(main: MainViewModel, request: LaunchRequest?, onRequestHandled: () -> Unit, vm: MessagesViewModel = viewModel()) {
    var sub by rememberSaveable { mutableIntStateOf(0) }
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val roles by main.roles.collectAsStateWithLifecycle()
    val settings by main.settings.collectAsStateWithLifecycle()

    LaunchedEffect(request) {
        when (request) {
            is LaunchRequest.ScanText -> { sub = 2; vm.prefillScan(request.text); onRequestHandled() }
            is LaunchRequest.Compose -> { sub = 0; vm.openConversation(null, request.numbers.joinToString(", "), request.body, request.subject); onRequestHandled() }
            null -> Unit
        }
    }
    LaunchedEffect(roles.sms) { vm.refreshThreads() }

    notice?.let { n ->
        AlertDialog(
            onDismissRequest = vm::clearNotice, title = { Text("Messages") }, text = { Text(n) },
            confirmButton = { TextButton(onClick = vm::clearNotice) { Text("OK") } },
        )
    }

    if (!BuildConfig.SMS_ROLE) {
        // Lite edition: no SMS access exists, so the only message feature is the manual scanner.
        Column(Modifier.fillMaxSize()) { ScreenTitleRow(); ScanTab(vm) }
        return
    }
    val ref = conversation
    if (ref != null) {
        ConversationScreen(vm, ref, settings.mmsEnabled)
        return
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTitleRow()
        TabRow(selectedTabIndex = sub) {
            listOf("Inbox", "Quarantine", "Scan").forEachIndexed { i, label ->
                Tab(selected = sub == i, onClick = { sub = i }, text = { Text(label) })
            }
        }
        when (sub) {
            0 -> InboxTab(main, vm, roles.sms)
            1 -> QuarantineTab(vm, roles.sms == RoleState.HELD)
            else -> ScanTab(vm)
        }
    }
}

@Composable
private fun ScreenTitleRow() {
    Column(Modifier.padding(horizontal = 16.dp)) { ScreenTitle("Messages") }
}

@Composable
private fun InboxTab(main: MainViewModel, vm: MessagesViewModel, smsRole: RoleState) {
    val threads by vm.threads.collectAsStateWithLifecycle()
    val smsStatus = ProtectionStatusEvaluator.evaluate(Capability.SMS, true, smsRole)
    val owner by main.smsOwner.collectAsStateWithLifecycle()
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { main.refreshRoles() }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var asked by rememberSaveable { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }

    // Once this app is the default SMS app, ask (once) for permission to show message notifications.
    LaunchedEffect(smsRole) {
        if (smsRole == RoleState.HELD && Build.VERSION.SDK_INT >= 33 && !asked) {
            asked = true
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (smsRole != RoleState.HELD) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RoleCard("Inbox", smsStatus, canRequest = main.roleIntent(Capability.SMS) != null) {
                main.roleIntent(Capability.SMS)?.let { roleLauncher.launch(it) }
            }
            owner?.let {
                Text(
                    "Right now your default SMS app is $it. New texts go there, not here, until you switch.",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                "Without the default-SMS role this app cannot read or filter your messages. You can still check any text by pasting it in the Scan tab, or sharing it to this app from your messaging app. Any messages already held in quarantine stay available in the Quarantine tab.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }
    if (showNew) NewMessageDialog(onDismiss = { showNew = false }) { number -> showNew = false; vm.openConversation(null, number) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = vm::refreshThreads) { Text("Refresh") }
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { showNew = true }) { Icon(Icons.Filled.Add, contentDescription = null); Spacer(Modifier.padding(2.dp)); Text("New message") }
        }
        if (threads.isEmpty()) {
            EmptyState("No conversations yet.")
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(threads, key = { it.key }) { t ->
                    Column(
                        Modifier.fillMaxWidth().clickable { vm.openConversation(t.smsThreadId, t.address) }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .semantics(mergeDescendants = true) {},
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.address.ifEmpty { "Unknown" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (t.unreadCount > 0) StatusBadge("${t.unreadCount} new", com.patronhubdevs.callsmsguard.ui.logic.BadgeKind.NEUTRAL)
                        }
                        Text(t.snippet, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                        Text(relativeTime(t.lastDateMillis, System.currentTimeMillis()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun NewMessageDialog(onDismiss: () -> Unit, onStart: (String) -> Unit) {
    var number by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("New message") },
        text = { OutlinedTextField(number, { number = it }, label = { Text("Phone number (several: separate with commas)") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (number.isNotBlank()) onStart(number.trim()) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ConversationScreen(vm: MessagesViewModel, ref: ConversationRef, mmsEnabled: Boolean) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val scan by vm.scanResult.collectAsStateWithLifecycle()
    var text by remember(ref) { mutableStateOf(ref.draftBody.orEmpty()) }
    var subject by remember(ref) { mutableStateOf(ref.draftSubject.orEmpty()) }
    var showSubject by remember(ref) { mutableStateOf(!ref.draftSubject.isNullOrBlank()) }
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var deleteTarget by remember { mutableStateOf<SmsRow?>(null) }
    var selected by remember { mutableStateOf<SmsRow?>(null) }
    var confirmThread by remember { mutableStateOf(false) }
    var deleteMms by remember { mutableStateOf<MmsRecord?>(null) }
    var saving by remember { mutableStateOf<AttachmentInfo?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) { if (entries.isNotEmpty()) listState.scrollToItem(entries.size - 1) }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        picked = (picked + uris).distinct().take(MmsLimits.MAX_PARTS)
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val a = saving
        saving = null
        if (uri != null && a != null) vm.saveAttachment(a, uri)
    }
    LaunchedEffect(saving) { saving?.let { saveLauncher.launch(it.name ?: "attachment") } }

    scan?.let { r ->
        AlertDialog(
            onDismissRequest = vm::clearScan, title = { Text("Message check") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { ScanResultView(r) } },
            confirmButton = { TextButton(onClick = vm::clearScan) { Text("Close") } },
        )
    }
    selected?.let { row ->
        AlertDialog(
            onDismissRequest = { selected = null }, title = { Text("Message") },
            text = {
                Column {
                    TextButton(onClick = { vm.scanInboxMessage(row); selected = null }) { Text("Check for scam signs") }
                    TextButton(onClick = { deleteTarget = row; selected = null }) { Text("Delete message") }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } },
        )
    }
    deleteTarget?.let { row ->
        ConfirmDialog("Delete message?", "This permanently deletes the message from your phone.", "Delete",
            onConfirm = { vm.deleteMessage(row.id); deleteTarget = null }, onDismiss = { deleteTarget = null })
    }
    deleteMms?.let { rec ->
        ConfirmDialog("Delete picture message?", "The message and its attachments will be permanently deleted from this device.", "Delete",
            onConfirm = { vm.deleteMms(rec.id); deleteMms = null }, onDismiss = { deleteMms = null })
    }
    if (confirmThread) {
        ConfirmDialog("Delete conversation?", "All messages and pictures with ${ref.address} will be permanently deleted from this device.", "Delete",
            onConfirm = { confirmThread = false; vm.deleteConversation() }, onDismiss = { confirmThread = false })
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::closeConversation) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to conversations") }
            Text(ref.address, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { confirmThread = true }) { Icon(Icons.Filled.Delete, contentDescription = "Delete conversation") }
        }
        HorizontalDivider()
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(entries, key = { e -> when (e) { is ChatEntry.Sms -> "s${e.row.id}"; is ChatEntry.Mms -> "m${e.record.id}" } }) { e ->
                when (e) {
                    is ChatEntry.Sms -> SmsBubble(e.row) { selected = e.row }
                    is ChatEntry.Mms -> MmsBubble(vm, e.record, e.attachments, onSave = { saving = it }, onDelete = { deleteMms = e.record })
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            picked.forEach { u ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(u.lastPathSegment ?: "attachment", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    TextButton(onClick = { picked = picked - u }) { Text("Remove") }
                }
            }
            if (mmsEnabled && showSubject) {
                OutlinedTextField(subject, { subject = it.take(MmsLimits.MAX_SUBJECT_CHARS) }, label = { Text("Subject") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mmsEnabled) {
                    TextButton(onClick = { pickFiles.launch("*/*") }) { Text("Attach") }
                    TextButton(onClick = { showSubject = !showSubject }) { Text("Subject") }
                }
                OutlinedTextField(text, { text = it }, label = { Text("Message") }, modifier = Modifier.weight(1f), maxLines = 4)
                IconButton(
                    onClick = {
                        vm.send(ref.address, text, subject.takeIf { showSubject }, picked) {
                            text = ""; subject = ""; picked = emptyList(); showSubject = false
                        }
                    },
                    enabled = text.isNotBlank() || picked.isNotEmpty(),
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message") }
            }
        }
    }
}

@Composable
private fun SmsBubble(m: SmsRow, onClick: () -> Unit) {
    val mine = !m.isIncoming
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Card(
            modifier = Modifier.widthIn(max = 300.dp).clickable(onClick = onClick),
            colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(10.dp)) {
                Text(m.body, style = MaterialTheme.typography.bodyMedium)
                Text(
                    relativeTime(m.dateMillis, System.currentTimeMillis()) + if (m.isFailed) " \u2022 Not sent" else "",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MmsBubble(vm: MessagesViewModel, rec: MmsRecord, attachments: List<AttachmentInfo>, onSave: (AttachmentInfo) -> Unit, onDelete: () -> Unit) {
    val mine = rec.direction == MmsDirection.OUTGOING
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Card(
            modifier = Modifier.widthIn(max = 320.dp),
            colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rec.subject?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                attachments.forEach { AttachmentView(vm, it, onSave) }
                if (rec.text.isNotBlank()) Text(rec.text, style = MaterialTheme.typography.bodyMedium)
                mmsStatusLabel(rec.status, rec.lastError)?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        relativeTime(rec.dateMillis, System.currentTimeMillis()), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (mmsNeedsRetryButton(rec.status)) TextButton(onClick = { vm.retryMms(rec.id) }) { Text("Retry") }
                    TextButton(onClick = onDelete) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun AttachmentView(vm: MessagesViewModel, a: AttachmentInfo, onSave: (AttachmentInfo) -> Unit) {
    if (a.contentType.startsWith("image/")) {
        val bitmap by produceState<ImageBitmap?>(null, a.id) { value = vm.thumbnail(a)?.asImageBitmap() }
        val shown = bitmap
        if (shown != null) {
            Image(bitmap = shown, contentDescription = a.name ?: "Picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp))
        } else {
            Text("Loading picture\u2026", style = MaterialTheme.typography.bodySmall)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${a.name ?: a.contentType} (${formatBytes(a.sizeBytes)})", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { onSave(a) }) { Text("Save") }
    }
}

@Composable
private fun QuarantineTab(vm: MessagesViewModel, smsRoleHeld: Boolean) {
    val items by vm.quarantine.collectAsStateWithLifecycle()
    val allMms by vm.mmsAll.collectAsStateWithLifecycle()
    val heldMms = allMms.filter { it.status == MmsStatus.HELD }
    var deleteHeld by remember { mutableStateOf<MmsRecord?>(null) }
    var open by remember { mutableStateOf<QuarantinedMessage?>(null) }
    var confirmDelete by remember { mutableStateOf<QuarantinedMessage?>(null) }

    open?.let { q ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(q.sender.ifEmpty { "Unknown sender" }) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadge("${q.verdict.label} \u2022 score ${q.score}", verdictBadge(q.verdict))
                    Text("Why it was held", style = MaterialTheme.typography.titleSmall)
                    Text(q.explanation, style = MaterialTheme.typography.bodyMedium)
                    if (q.findingsText.isNotBlank()) Text(q.findingsText, style = MaterialTheme.typography.bodySmall)
                    Text("Message", style = MaterialTheme.typography.titleSmall)
                    Text(q.body, style = MaterialTheme.typography.bodyMedium)
                    Text("Links in this message were not opened or checked online.", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    TextButton(onClick = { vm.release(q.id, false); open = null }, enabled = smsRoleHeld) { Text("Release to inbox") }
                    TextButton(onClick = { vm.release(q.id, true); open = null }, enabled = smsRoleHeld) { Text("Not suspicious: release and allow sender") }
                    if (!smsRoleHeld) Text("Releasing needs this app to be your default SMS app.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.markSpam(q.id); open = null }) { Text("Mark as spam") }
                    TextButton(onClick = { vm.blockSender(q.id); open = null }) { Text("Block this sender") }
                    TextButton(onClick = { confirmDelete = q; open = null }) { Text("Delete permanently") }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
    confirmDelete?.let { q ->
        ConfirmDialog("Delete permanently?", "This message will be removed from quarantine and cannot be recovered.", "Delete",
            onConfirm = { vm.deleteQuarantined(q.id); confirmDelete = null }, onDismiss = { confirmDelete = null })
    }

    deleteHeld?.let { rec ->
        ConfirmDialog("Delete permanently?", "This picture message and its attachments will be removed and cannot be recovered.", "Delete",
            onConfirm = { vm.deleteMms(rec.id); deleteHeld = null }, onDismiss = { deleteHeld = null })
    }
    if (items.isEmpty() && heldMms.isEmpty()) {
        EmptyState("Nothing is in quarantine. Held messages appear here and are never deleted automatically.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(heldMms, key = { "m${it.id}" }) { m ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.address.ifEmpty { "Unknown sender" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    StatusBadge("Picture message", com.patronhubdevs.callsmsguard.ui.logic.BadgeKind.WARN)
                }
                Text(m.text.ifBlank { m.subject ?: "[no text]" }, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                Text("${m.attachmentCount} attachment(s) kept encrypted. Links were not opened.", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { vm.releaseMms(m.id) }) { Text("Release") }
                    TextButton(onClick = { deleteHeld = m }) { Text("Delete permanently") }
                }
            }
            HorizontalDivider()
        }
        items(items, key = { "q${it.id}" }) { q ->
            Column(Modifier.fillMaxWidth().clickable { open = q }.padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(q.sender.ifEmpty { "Unknown sender" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    StatusBadge(q.verdict.label, verdictBadge(q.verdict))
                }
                Text(q.body, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                Text(q.explanation, maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(relativeTime(q.receivedAtMillis, System.currentTimeMillis()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ScanTab(vm: MessagesViewModel) {
    val result by vm.scanResult.collectAsStateWithLifecycle()
    val prefill by vm.scanPrefill.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var sender by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(prefill) { prefill?.let { text = it; vm.consumeScanPrefill() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Paste a message to check it for scam signs. This works without any special permission and nothing leaves your device.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(sender, { sender = it }, label = { Text("Sender (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(text, { text = it; vm.clearScan() }, label = { Text("Message text") }, minLines = 4, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.scan(text, sender.ifBlank { null }) }, enabled = text.isNotBlank()) { Text("Check message") }
            OutlinedButton(onClick = { text = ""; sender = ""; vm.clearScan() }) { Text("Clear") }
        }
        result?.let { ScanResultView(it) }
    }
}

@Composable
fun ScanResultView(r: ScanResult) {
    SectionCard("Result") {
        StatusBadge("${r.verdict.label} \u2022 score ${r.score}/100", verdictBadge(r.verdict))
        Text(r.summary, style = MaterialTheme.typography.bodyMedium)
        if (r.findings.isEmpty()) Text("No individual warning signs were found.", style = MaterialTheme.typography.bodySmall)
        r.findings.forEach { f ->
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text((if (f.weight >= 0) "+" else "") + "${f.weight}  ${f.title}", style = MaterialTheme.typography.titleSmall)
                Text(f.explanation, style = MaterialTheme.typography.bodySmall)
                f.evidence?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (r.urls.isNotEmpty()) {
            Text("Links found (never opened)", style = MaterialTheme.typography.titleSmall)
            r.urls.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        r.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}
