package com.patronhubdevs.callsmsguard.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.conversation.ConversationItem
import com.patronhubdevs.callsmsguard.core.conversation.ConversationMerger
import com.patronhubdevs.callsmsguard.core.conversation.ConversationSummary
import com.patronhubdevs.callsmsguard.core.conversation.ItemKind
import com.patronhubdevs.callsmsguard.core.conversation.ThreadInput
import com.patronhubdevs.callsmsguard.core.mms.MmsDirection
import com.patronhubdevs.callsmsguard.core.mms.MmsRecord
import com.patronhubdevs.callsmsguard.core.mms.MmsStatus
import com.patronhubdevs.callsmsguard.core.mms.OutgoingMmsRequest
import com.patronhubdevs.callsmsguard.core.mms.SendOutcome
import com.patronhubdevs.callsmsguard.data.AttachmentInfo
import com.patronhubdevs.callsmsguard.platform.AttachmentLoader
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.patronhubdevs.callsmsguard.GuardApplication
import com.patronhubdevs.callsmsguard.core.backup.BackupException
import com.patronhubdevs.callsmsguard.core.backup.BackupService
import com.patronhubdevs.callsmsguard.core.backup.BackupSnapshot
import com.patronhubdevs.callsmsguard.core.backup.QuarantinedMessage
import com.patronhubdevs.callsmsguard.core.backup.TrustedContact
import com.patronhubdevs.callsmsguard.core.flow.EventType
import com.patronhubdevs.callsmsguard.core.flow.GuardEvent
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.rules.MatchKind
import com.patronhubdevs.callsmsguard.core.rules.NumberRule
import com.patronhubdevs.callsmsguard.core.rules.RuleAction
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.threat.ScanResult
import com.patronhubdevs.callsmsguard.core.threat.ThreatRule
import com.patronhubdevs.callsmsguard.data.CallRow
import com.patronhubdevs.callsmsguard.data.EventRow
import com.patronhubdevs.callsmsguard.data.RuleScope
import com.patronhubdevs.callsmsguard.di.AppContainer
import com.patronhubdevs.callsmsguard.platform.SendResult
import com.patronhubdevs.callsmsguard.platform.SmsRow
import com.patronhubdevs.callsmsguard.platform.SmsThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Base class: every blocking storage call goes through [io]; the UI thread never touches the database. */
abstract class GuardViewModel(app: Application) : AndroidViewModel(app) {
    protected val container: AppContainer = (app as GuardApplication).container
    protected val repo get() = container.repository
    protected suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
    protected fun <T> kotlinx.coroutines.flow.Flow<T>.asState(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)
}

data class RoleSnapshot(val call: RoleState = RoleState.NOT_HELD, val sms: RoleState = RoleState.NOT_HELD)

/** Settings and live role state, shared by every screen. */
class MainViewModel(app: Application) : GuardViewModel(app) {
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    private val _roles = MutableStateFlow(RoleSnapshot())
    val roles: StateFlow<RoleSnapshot> = _roles.asStateFlow()

    private val _smsOwner = MutableStateFlow<String?>(null)
    /** Name of whichever app currently holds the default-SMS role (may be another app). */
    val smsOwner: StateFlow<String?> = _smsOwner.asStateFlow()

    private val listener: (AppSettings) -> Unit = { _settings.value = it }

    init {
        container.settings.addListener(listener)
        viewModelScope.launch {
            _settings.value = io { container.settings.get() }
            refreshRoles()
        }
    }

    /** Re-reads the live role state (call on resume) and records grants/revocations as events. */
    fun refreshRoles() {
        viewModelScope.launch {
            val r = io { container.observeRoles() }
            _roles.value = RoleSnapshot(r.callState, r.smsState)
            _smsOwner.value = io { container.roles.defaultSmsLabel() }
        }
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { io { container.settings.update(transform) } }
    }

    fun roleIntent(capability: Capability): Intent? = container.roles.requestIntent(capability)
    fun hasContactsPermission(): Boolean = container.contacts.hasPermission()

    override fun onCleared() {
        container.settings.removeListener(listener)
    }
}

data class DashboardData(
    val blockedCalls: Int = 0,
    val suspiciousMessages: Int = 0,
    val trustedContacts: Int = 0,
    val quarantined: Int = 0,
    val events: List<EventRow> = emptyList(),
)

class DashboardViewModel(app: Application) : GuardViewModel(app) {
    private val since = System.currentTimeMillis() - 30L * 86_400_000L

    val data: StateFlow<DashboardData> = combine(
        repo.observeEventCount(listOf(EventType.CALL_BLOCKED, EventType.CALL_SILENCED), since),
        repo.observeEventCount(listOf(EventType.SMS_QUARANTINED, EventType.SMS_FLAGGED), since),
        repo.observeTrusted(),
        repo.observeQuarantineCount(),
        repo.observeEvents(15),
    ) { calls, sms, trusted, quarantined, events -> DashboardData(calls, sms, trusted.size, quarantined, events) }
        .asState(DashboardData())
}

class CallsViewModel(app: Application) : GuardViewModel(app) {
    val recent: StateFlow<List<CallRow>> = repo.observeCalls(40).asState(emptyList())
}

data class ConversationRef(val threadId: Long?, val address: String, val draftBody: String? = null, val draftSubject: String? = null)

/** One row of a conversation: an SMS from the system provider or an MMS from the encrypted store. */
sealed interface ChatEntry {
    val dateMillis: Long

    data class Sms(val row: SmsRow) : ChatEntry { override val dateMillis: Long get() = row.dateMillis }

    data class Mms(val record: MmsRecord, val attachments: List<AttachmentInfo>) : ChatEntry {
        override val dateMillis: Long get() = record.dateMillis
    }
}

class MessagesViewModel(app: Application) : GuardViewModel(app) {
    val quarantine: StateFlow<List<QuarantinedMessage>> = repo.observeQuarantine().asState(emptyList())

    /** All picture messages (including held ones). Empty in the lite edition, which has no MMS at all. */
    val mmsAll: StateFlow<List<MmsRecord>> =
        (if (BuildConfig.SMS_ROLE) container.mmsRepository.observeAll() else flowOf(emptyList<MmsRecord>())).asState(emptyList())

    private val smsThreads = MutableStateFlow<List<SmsThread>>(emptyList())

    /** SMS and MMS merged into one list of conversations per person/group. */
    val threads: StateFlow<List<ConversationSummary>> =
        combine(smsThreads, mmsAll) { sms, mms -> mergeThreads(sms, mms) }.flowOn(Dispatchers.Default).asState(emptyList())

    private val _conversation = MutableStateFlow<ConversationRef?>(null)
    val conversation: StateFlow<ConversationRef?> = _conversation.asStateFlow()
    private val smsRows = MutableStateFlow<List<SmsRow>>(emptyList())

    val entries: StateFlow<List<ChatEntry>> =
        combine(smsRows, mmsAll, _conversation) { rows, mms, ref -> buildEntries(rows, mms, ref) }.flowOn(Dispatchers.Default).asState(emptyList())

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _scan = MutableStateFlow<ScanResult?>(null)
    val scanResult: StateFlow<ScanResult?> = _scan.asStateFlow()
    private val _scanPrefill = MutableStateFlow<String?>(null)
    val scanPrefill: StateFlow<String?> = _scanPrefill.asStateFlow()

    fun clearNotice() { _notice.value = null }
    fun prefillScan(text: String) { _scanPrefill.value = text; _scan.value = null }
    fun consumeScanPrefill() { _scanPrefill.value = null }

    private fun smsRoleHeld() = container.roles.state(Capability.SMS) == RoleState.HELD
    private fun home(): String? = container.settings.get().homeCallingCode

    private fun snippetOf(r: MmsRecord): String = r.text.ifBlank { r.subject ?: "[picture message]" }.take(120)

    private fun mergeThreads(sms: List<SmsThread>, mms: List<MmsRecord>): List<ConversationSummary> {
        val code = home()
        val smsInputs = sms.map { ThreadInput(it.address, it.snippet, it.lastDateMillis, it.unreadCount, it.messageCount, it.threadId) }
        val mmsInputs = mms.filter { it.status != MmsStatus.HELD }
            .groupBy { ConversationMerger.key(it.address, code) }.values
            .map { group ->
                val last = group.maxBy { it.dateMillis }
                ThreadInput(last.address, snippetOf(last), last.dateMillis, 0, group.size, null)
            }
        return ConversationMerger.merge(smsInputs, mmsInputs, code)
    }

    private fun buildEntries(rows: List<SmsRow>, mms: List<MmsRecord>, ref: ConversationRef?): List<ChatEntry> {
        if (ref == null) return emptyList()
        val code = home()
        val key = ConversationMerger.key(ref.address, code)
        val mine = mms.filter { it.status != MmsStatus.HELD && ConversationMerger.key(it.address, code) == key }
        val smsItems = rows.map { ConversationItem(ItemKind.SMS, it.id, it.dateMillis, it.isIncoming, it.body) }
        val mmsItems = mine.map { ConversationItem(ItemKind.MMS, it.id, it.dateMillis, it.direction == MmsDirection.INCOMING, it.text, it.subject, it.attachmentCount, it.lastError) }
        val smsById = rows.associateBy { it.id }
        val mmsById = mine.associateBy { it.id }
        return ConversationMerger.items(smsItems, mmsItems).mapNotNull { item ->
            when (item.kind) {
                ItemKind.SMS -> smsById[item.localId]?.let { ChatEntry.Sms(it) }
                ItemKind.MMS -> mmsById[item.localId]?.let { ChatEntry.Mms(it, container.mmsRepository.attachments(it.id)) }
            }
        }
    }

    fun refreshThreads() {
        viewModelScope.launch {
            smsThreads.value = if (io { smsRoleHeld() }) io { container.smsProvider.conversations() } else emptyList()
        }
    }

    fun openConversation(threadId: Long?, address: String, draft: String? = null, draftSubject: String? = null) {
        _conversation.value = ConversationRef(threadId, address, draft, draftSubject)
        loadMessages()
        if (threadId != null) viewModelScope.launch { io { container.smsProvider.markThreadRead(threadId) } }
    }

    fun closeConversation() { _conversation.value = null; smsRows.value = emptyList(); refreshThreads() }

    fun loadMessages() {
        val ref = _conversation.value ?: return
        viewModelScope.launch {
            val id = if (ref.address.contains(',')) null else (ref.threadId ?: io { container.smsProvider.threadIdFor(ref.address) })
            smsRows.value = if (id != null && io { smsRoleHeld() }) io { container.smsProvider.messages(id) } else emptyList()
        }
    }

    /** Plain texts go out as SMS; attachments, a subject or several recipients make it an MMS. */
    fun send(recipients: String, body: String, subject: String?, attachments: List<Uri>, onSent: () -> Unit) {
        viewModelScope.launch {
            val list = recipients.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
            val needsMms = attachments.isNotEmpty() || !subject.isNullOrBlank() || list.size > 1
            if (!needsMms) {
                when (val r = io { container.smsSender.send(list.firstOrNull().orEmpty(), body) }) {
                    is SendResult.Queued -> { onSent(); delay(700); loadMessages() }
                    is SendResult.Failed -> _notice.value = r.reason
                }
                return@launch
            }
            if (!container.settings.get().mmsEnabled) {
                _notice.value = "Picture messages, subjects and group messages need \"Experimental picture messages\" (Settings > Messages)."
                return@launch
            }
            val limit = io { container.mmsTransport.carrierMaxBytes() }
            val budget = ((limit - 24 * 1024 - body.length * 3) / attachments.size.coerceAtLeast(1)).coerceAtLeast(10 * 1024)
            val loaded = attachments.map { uri -> io { AttachmentLoader.load(getApplication<Application>(), uri, budget) } }
            val rejected = loaded.filterIsInstance<AttachmentLoader.Result.Rejected>().firstOrNull()
            if (rejected != null) { _notice.value = rejected.reason; return@launch }
            val ok = loaded.filterIsInstance<AttachmentLoader.Result.Ok>().map { it.attachment }
            val res = io { container.mmsEngine.send(OutgoingMmsRequest(list, subject, body.ifBlank { null }, ok)) }
            when (res.outcome) {
                SendOutcome.QUEUED, SendOutcome.RETRY_SCHEDULED -> onSent()
                else -> _notice.value = res.message ?: "Could not send the picture message."
            }
        }
    }

    fun retryMms(id: Long) { viewModelScope.launch { _notice.value = io { container.mmsEngine.retryNow(id) } } }
    fun releaseMms(id: Long) { viewModelScope.launch { io { container.mmsEngine.release(id) }; _notice.value = "Released to your conversations." } }
    fun deleteMms(id: Long) { viewModelScope.launch { io { container.mmsEngine.deleteMessage(id) }; _notice.value = "Picture message deleted." } }

    /** Decrypts and decodes a small preview. Null if the attachment is missing, unreadable or not an image. */
    suspend fun thumbnail(a: AttachmentInfo): Bitmap? = io {
        val bytes = container.mmsRepository.loadBytes(a) ?: return@io null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@io null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun saveAttachment(a: AttachmentInfo, uri: Uri) {
        viewModelScope.launch {
            val ok = io {
                try {
                    val bytes = container.mmsRepository.loadBytes(a)
                    bytes != null && getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
                } catch (e: Exception) {
                    false
                }
            }
            _notice.value = if (ok) "Attachment saved." else "Could not save the attachment."
        }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch {
            val ok = io { container.smsProvider.deleteMessage(id) }
            _notice.value = if (ok) "Message deleted." else "Could not delete the message."
            loadMessages()
        }
    }

    /** Deletes the SMS thread and every picture message of this conversation (explicit user action only). */
    fun deleteConversation() {
        val ref = _conversation.value ?: return
        viewModelScope.launch {
            val code = home()
            val key = ConversationMerger.key(ref.address, code)
            val smsOk = ref.threadId?.let { io { container.smsProvider.deleteThread(it) } } ?: true
            io { mmsAll.value.filter { ConversationMerger.key(it.address, code) == key && it.status != MmsStatus.HELD }.forEach { container.mmsEngine.deleteMessage(it.id) } }
            _notice.value = if (smsOk) "Conversation deleted." else "Could not delete the text messages."
            closeConversation()
        }
    }

    fun scan(text: String, sender: String?) {
        viewModelScope.launch { _scan.value = io { repo.scan(text, sender) } }
    }

    fun clearScan() { _scan.value = null }

    fun release(id: Long, allowSender: Boolean) {
        viewModelScope.launch {
            val err = io { repo.release(id, allowSender) }
            _notice.value = err ?: if (allowSender) "Released to your inbox. This sender is now allowed." else "Released to your inbox."
        }
    }

    fun markSpam(id: Long) {
        viewModelScope.launch { io { repo.markSpam(id) }; _notice.value = "Marked as spam. It stays in quarantine." }
    }

    fun blockSender(id: Long) {
        viewModelScope.launch { _notice.value = io { repo.blockSender(id) } ?: "Sender blocked. Future messages will be quarantined." }
    }

    fun deleteQuarantined(id: Long) {
        viewModelScope.launch { io { repo.deleteQuarantined(id) }; _notice.value = "Message permanently deleted." }
    }

    /** Scans a message that is already in the inbox. */
    fun scanInboxMessage(row: SmsRow) = scan(row.body, row.address)
}

class RulesViewModel(app: Application) : GuardViewModel(app) {
    val callRules: StateFlow<List<NumberRule>> = repo.observeRules(RuleScope.CALL).asState(emptyList())
    val smsRules: StateFlow<List<NumberRule>> = repo.observeRules(RuleScope.SMS).asState(emptyList())
    val threatRules: StateFlow<List<ThreatRule>> = repo.observeThreatRules().asState(emptyList())
    val trusted: StateFlow<List<TrustedContact>> = repo.observeTrusted().asState(emptyList())

    private fun launchIo(done: (String?) -> Unit, block: () -> String?) {
        viewModelScope.launch { done(io(block)) }
    }

    fun addNumberRule(scope: RuleScope, action: RuleAction, kind: MatchKind, raw: String, label: String?, done: (String?) -> Unit) =
        launchIo(done) { repo.addNumberRule(scope, action, kind, raw, label) }

    fun deleteNumberRule(id: Long) { viewModelScope.launch { io { repo.deleteNumberRule(id) } } }

    fun addThreatRule(name: String, pattern: String, isRegex: Boolean, caseSensitive: Boolean, weight: Int, done: (String?) -> Unit) =
        launchIo(done) { repo.addThreatRule(name, pattern, isRegex, caseSensitive, weight) }

    fun setThreatRuleEnabled(id: Long, enabled: Boolean) { viewModelScope.launch { io { repo.setThreatRuleEnabled(id, enabled) } } }
    fun deleteThreatRule(id: Long) { viewModelScope.launch { io { repo.deleteThreatRule(id) } } }

    fun addTrusted(name: String, number: String, done: (String?) -> Unit) = launchIo(done) { repo.addTrusted(name, number) }
    fun deleteTrusted(id: Long) { viewModelScope.launch { io { repo.deleteTrusted(id) } } }
}

class SettingsViewModel(app: Application) : GuardViewModel(app) {
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Encrypted backup bytes waiting for the user to choose where to save them. */
    private var pendingBackup: ByteArray? = null
    private var restoreBlob: ByteArray? = null
    private val _restorePreview = MutableStateFlow<BackupSnapshot?>(null)
    val restorePreview: StateFlow<BackupSnapshot?> = _restorePreview.asStateFlow()

    fun clearNotice() { _notice.value = null }

    fun prepareBackup(passphrase: CharArray, ready: () -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            try {
                pendingBackup = io { BackupService.createBackup(repo.snapshot(), passphrase) }
                ready()
            } catch (e: BackupException) {
                _notice.value = e.message
            } catch (e: Exception) {
                _notice.value = "Could not create the backup."
            } finally {
                passphrase.fill('\u0000')
                _busy.value = false
            }
        }
    }

    fun writeBackup(uri: android.net.Uri) {
        val bytes = pendingBackup ?: return
        viewModelScope.launch {
            val ok = io {
                try {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
                } catch (e: Exception) {
                    false
                }
            }
            pendingBackup = null
            if (ok) {
                io { repo.recordEvent(GuardEvent(EventType.BACKUP_CREATED, "Encrypted backup created", null)) }
                _notice.value = "Encrypted backup saved."
            } else {
                _notice.value = "Could not write the backup file."
            }
        }
    }

    fun discardPendingBackup() { pendingBackup = null }

    fun loadRestoreFile(uri: android.net.Uri) {
        viewModelScope.launch {
            val bytes = io {
                try {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { readCapped(it, MAX_BACKUP_BYTES + 1) }
                } catch (e: Exception) {
                    null
                }
            }
            if (bytes == null || bytes.isEmpty() || bytes.size > MAX_BACKUP_BYTES) {
                _notice.value = "That file could not be read as a backup."
            } else {
                restoreBlob = bytes
                _restoreFileLoaded.value = true
                _notice.value = null
                _restorePreview.value = null
            }
        }
    }

    private val _restoreFileLoaded = MutableStateFlow(false)
    val restoreFileLoaded: StateFlow<Boolean> = _restoreFileLoaded.asStateFlow()

    /** API-26-safe bounded read (InputStream.readNBytes needs Android 13). */
    private fun readCapped(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Decrypts the chosen file. On success the snapshot is exposed for confirmation; nothing is changed yet. */
    fun decryptRestore(passphrase: CharArray, done: (String?) -> Unit) {
        val blob = restoreBlob ?: return done("Choose a backup file first.")
        viewModelScope.launch {
            _busy.value = true
            try {
                _restorePreview.value = io { BackupService.readBackup(blob, passphrase) }
                done(null)
            } catch (e: BackupException) {
                done(e.message)
            } catch (e: Exception) {
                done("Could not read the backup.")
            } finally {
                passphrase.fill('\u0000')
                _busy.value = false
            }
        }
    }

    fun confirmRestore() {
        val snapshot = _restorePreview.value ?: return
        viewModelScope.launch {
            try {
                io { repo.restore(snapshot); repo.recordEvent(GuardEvent(EventType.BACKUP_RESTORED, "Backup restored", null)) }
                _notice.value = "Backup restored."
            } catch (e: Exception) {
                _notice.value = "Restore failed; your existing data was kept."
            }
            restoreBlob = null
            _restoreFileLoaded.value = false
            _restorePreview.value = null
        }
    }

    fun cancelRestore() { restoreBlob = null; _restoreFileLoaded.value = false; _restorePreview.value = null }

    fun deleteAllData() {
        viewModelScope.launch {
            io { repo.clearEverything(); runCatching { container.mmsRepository.clearAll() } }
            _notice.value = "All local data was deleted."
        }
    }

    companion object { const val MAX_BACKUP_BYTES = 32 * 1024 * 1024 }
}
