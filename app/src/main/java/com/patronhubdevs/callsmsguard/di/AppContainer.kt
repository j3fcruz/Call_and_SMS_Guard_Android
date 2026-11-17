package com.patronhubdevs.callsmsguard.di

import android.app.Application
import com.patronhubdevs.callsmsguard.BuildConfig
import com.patronhubdevs.callsmsguard.core.call.CallDataSource
import com.patronhubdevs.callsmsguard.core.call.CallLookup
import com.patronhubdevs.callsmsguard.core.call.CallRulesSnapshot
import com.patronhubdevs.callsmsguard.core.call.CallScreeningProcessor
import com.patronhubdevs.callsmsguard.core.flow.CallFlow
import com.patronhubdevs.callsmsguard.core.flow.EventSink
import com.patronhubdevs.callsmsguard.core.flow.IncomingSmsHandler
import com.patronhubdevs.callsmsguard.core.flow.RoleWatch
import com.patronhubdevs.callsmsguard.core.flow.RoleWatchResult
import com.patronhubdevs.callsmsguard.core.flow.SenderStatsStore
import com.patronhubdevs.callsmsguard.core.mms.MmsEngine
import com.patronhubdevs.callsmsguard.core.role.Capability
import com.patronhubdevs.callsmsguard.core.role.RoleState
import com.patronhubdevs.callsmsguard.core.threat.SenderStats
import com.patronhubdevs.callsmsguard.data.DatabaseKeyProvider
import com.patronhubdevs.callsmsguard.data.GuardDatabase
import com.patronhubdevs.callsmsguard.data.GuardRepository
import com.patronhubdevs.callsmsguard.data.MmsDatabase
import com.patronhubdevs.callsmsguard.data.MmsRepository
import com.patronhubdevs.callsmsguard.data.RoomMmsStore
import com.patronhubdevs.callsmsguard.work.MmsRetryScheduler
import com.patronhubdevs.callsmsguard.platform.ContactsGateway
import com.patronhubdevs.callsmsguard.platform.EmergencyChecker
import com.patronhubdevs.callsmsguard.platform.GuardGraph
import com.patronhubdevs.callsmsguard.platform.GuardNotifier
import com.patronhubdevs.callsmsguard.platform.MmsAttachmentVault
import com.patronhubdevs.callsmsguard.platform.MmsTransportAndroid
import com.patronhubdevs.callsmsguard.platform.RoleController
import com.patronhubdevs.callsmsguard.platform.SettingsStore
import com.patronhubdevs.callsmsguard.platform.SmsProviderGateway
import com.patronhubdevs.callsmsguard.platform.SmsSender
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/** Hand-wired dependency graph (no DI framework: the app is small and every dependency is explicit). */
class AppContainer(private val app: Application) : GuardGraph {

    override val settings = SettingsStore(app)
    val roles = RoleController(app)
    val contacts = ContactsGateway(app)
    override val notifier = GuardNotifier(app, settings)
    override val smsProvider = SmsProviderGateway(app)
    override val smsSender = SmsSender(app, smsProvider, roles)

    override val serviceExecutor: ExecutorService = Executors.newFixedThreadPool(3, daemonThreads("guard-service"))
    private val screeningExecutor: ExecutorService = Executors.newFixedThreadPool(2, daemonThreads("guard-screening"))

    private val keyProvider = DatabaseKeyProvider(app)
    private val dbLock = Any()
    @Volatile private var dbInstance: GuardDatabase? = null

    /** Opens the encrypted database on first use. Throws if the key can no longer be read. */
    val database: GuardDatabase
        get() = dbInstance ?: synchronized(dbLock) {
            dbInstance ?: GuardDatabase.open(app, keyProvider).also { dbInstance = it }
        }

    val repository: GuardRepository by lazy { GuardRepository(database, settings, smsProvider) }

    // ---- MMS (own encrypted database file, same key; encrypted attachment files) ----
    @Volatile private var mmsDbInstance: MmsDatabase? = null
    val mmsDatabase: MmsDatabase
        get() = mmsDbInstance ?: synchronized(dbLock) {
            mmsDbInstance ?: MmsDatabase.open(app, keyProvider).also { mmsDbInstance = it }
        }
    val mmsVault = MmsAttachmentVault(app)
    override val mmsTransport = MmsTransportAndroid(app)
    val mmsRepository: MmsRepository by lazy { MmsRepository(mmsDatabase.mms(), mmsVault) }

    override val mmsEngine: MmsEngine by lazy {
        MmsEngine(
            store = RoomMmsStore(mmsDatabase.mms()),
            vault = mmsVault,
            transport = mmsTransport,
            scheduler = { id, delay -> MmsRetryScheduler.schedule(app, id, delay) },
            role = { roles.state(Capability.SMS) == RoleState.HELD },
            events = { repository.recordEvent(it) },
            notifier = notifier,
            rules = { repository.smsSnapshot() },
            maxOutgoingBytes = { mmsTransport.carrierMaxBytes() },
        )
    }

    /** Forces the database open. Returns null if healthy, or a message if local data cannot be read. */
    fun checkDatabase(): String? = try {
        database.openHelper.writableDatabase
        if (BuildConfig.SMS_ROLE) mmsDatabase.openHelper.writableDatabase // open now so the UI never opens it on the main thread
        null
    } catch (t: Throwable) {
        "Local data could not be opened (${t.javaClass.simpleName}). This happens if the device's secure key store was reset."
    }

    /** Deletes the database, its key and the settings. Only used when the user explicitly resets. */
    fun resetLocalData() {
        synchronized(dbLock) {
            runCatching { dbInstance?.close() }
            runCatching { mmsDbInstance?.close() }
            dbInstance = null
            mmsDbInstance = null
            GuardDatabase.deleteFiles(app)
            MmsDatabase.deleteFiles(app)
            mmsVault.deleteEverything()
            keyProvider.reset()
            settings.reset()
        }
    }

    override val callDataSource: CallDataSource = object : CallDataSource {
        override fun loadRules(): CallRulesSnapshot = repository.callSnapshot()

        override fun lookup(canonical: String, rawNumber: String?): CallLookup {
            val s = settings.get()
            val inBook = s.trustAddressBook && contacts.isInAddressBook(rawNumber)
            val emergency = EmergencyChecker.isEmergency(rawNumber)
            val times = if (s.repeatedEnabled) {
                val window = s.repeatedWindowMinutes.coerceAtLeast(1) * 60_000L
                repository.recentCallTimes(canonical, System.currentTimeMillis() - window)
            } else {
                emptyList()
            }
            return CallLookup(inBook, emergency, times)
        }
    }

    override val callFlow: CallFlow by lazy {
        CallFlow(
            processor = CallScreeningProcessor(executor = screeningExecutor),
            log = { repository.recordCall(it) },
            events = { repository.recordEvent(it) },
        )
    }

    override val events: EventSink = EventSink { repository.recordEvent(it) }

    override val incomingSms: IncomingSmsHandler by lazy {
        IncomingSmsHandler(
            rules = { repository.smsSnapshot() },
            stats = object : SenderStatsStore {
                override fun stats(senderKey: String): SenderStats = repository.senderStats(senderKey)
                override fun record(senderKey: String, quarantined: Boolean) = repository.recordSender(senderKey, quarantined)
            },
            quarantine = { repository.saveQuarantine(it) },
            inbox = smsProvider,
            events = events,
            notifier = notifier,
            contacts = contacts,
        )
    }

    /**
     * Reads the live role state, records grants/revocations as security events and remembers the
     * state. Safe to call often (UI resume, background worker).
     */
    fun observeRoles(): RoleWatchResult {
        val s = settings.get()
        val result = RoleWatch.observe(roles, s.lastCallRoleState, s.lastSmsRoleState)
        if (result.callState.ordinal != s.lastCallRoleState || result.smsState.ordinal != s.lastSmsRoleState) {
            result.events.forEach { runCatching { repository.recordEvent(it) } }
            settings.update { it.copy(lastCallRoleState = result.callState.ordinal, lastSmsRoleState = result.smsState.ordinal) }
        }
        return result
    }

    fun runMaintenance() {
        runCatching { mmsTransport.sweepScratch() }
        repository.prune(settings.get().retentionDays)
        observeRoles()
    }

    private fun daemonThreads(prefix: String) = object : ThreadFactory {
        private var n = 0
        override fun newThread(r: Runnable): Thread = Thread(r, "$prefix-${n++}").apply { isDaemon = true }
    }
}
