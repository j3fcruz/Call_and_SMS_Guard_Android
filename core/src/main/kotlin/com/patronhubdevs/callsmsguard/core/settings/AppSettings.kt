package com.patronhubdevs.callsmsguard.core.settings

import com.patronhubdevs.callsmsguard.core.backup.BackupFormatException
import com.patronhubdevs.callsmsguard.core.backup.BinaryReader
import com.patronhubdevs.callsmsguard.core.backup.BinaryWriter
import com.patronhubdevs.callsmsguard.core.call.BlockMode
import com.patronhubdevs.callsmsguard.core.call.CallConfig
import com.patronhubdevs.callsmsguard.core.call.CountryFilter
import com.patronhubdevs.callsmsguard.core.call.CountryFilterMode
import com.patronhubdevs.callsmsguard.core.call.RepeatedCallConfig
import com.patronhubdevs.callsmsguard.core.sms.SmsConfig
import com.patronhubdevs.callsmsguard.core.threat.Verdict

data class AppSettings(
    /** Country calling code (no '+') used to read national-format numbers, or null if unknown. */
    val homeCallingCode: String? = null,
    val callProtectionEnabled: Boolean = true,
    val blockMode: BlockMode = BlockMode.SILENCE,
    val blockHiddenNumbers: Boolean = false,
    val countryFilterMode: CountryFilterMode = CountryFilterMode.OFF,
    val countryCodes: Set<String> = emptySet(),
    val repeatedEnabled: Boolean = false,
    val repeatedThreshold: Int = 3,
    val repeatedWindowMinutes: Int = 10,
    val trustAddressBook: Boolean = false,
    val smsProtectionEnabled: Boolean = true,
    val quarantineThreshold: Verdict = Verdict.SUSPICIOUS,
    val retentionDays: Int = 90,
    val hideNotificationContent: Boolean = true,
    /** Last observed role states (ordinal of RoleState) or -1 if never observed. */
    val lastCallRoleState: Int = -1,
    val lastSmsRoleState: Int = -1,
    /** Hide app content from screenshots and the recent-apps preview (FLAG_SECURE). On by default. */
    val secureWindow: Boolean = true,
    /** Experimental picture-message (MMS) support. Off until verified on a real carrier. */
    val mmsEnabled: Boolean = false,
) {
    fun callConfig() = CallConfig(
        enabled = callProtectionEnabled,
        blockMode = blockMode,
        blockHiddenNumbers = blockHiddenNumbers,
        countryFilter = CountryFilter(countryFilterMode, countryCodes),
        repeated = RepeatedCallConfig(repeatedEnabled, repeatedThreshold, repeatedWindowMinutes),
        defaultCallingCode = homeCallingCode,
        trustAddressBook = trustAddressBook,
    )

    fun smsConfig() = SmsConfig(
        enabled = smsProtectionEnabled,
        quarantineThreshold = quarantineThreshold,
        defaultCallingCode = homeCallingCode,
        trustAddressBook = trustAddressBook,
    )
}

object AppSettingsCodec {
    private const val VERSION = 3

    internal fun write(w: BinaryWriter, s: AppSettings) {
        w.int(VERSION)
        w.string(s.homeCallingCode)
        w.bool(s.callProtectionEnabled)
        w.int(s.blockMode.ordinal)
        w.bool(s.blockHiddenNumbers)
        w.int(s.countryFilterMode.ordinal)
        w.int(s.countryCodes.size)
        s.countryCodes.sorted().forEach { w.string(it) }
        w.bool(s.repeatedEnabled)
        w.int(s.repeatedThreshold)
        w.int(s.repeatedWindowMinutes)
        w.bool(s.trustAddressBook)
        w.bool(s.smsProtectionEnabled)
        w.int(s.quarantineThreshold.ordinal)
        w.int(s.retentionDays)
        w.bool(s.hideNotificationContent)
        w.int(s.lastCallRoleState)
        w.int(s.lastSmsRoleState)
        w.bool(s.secureWindow)
        w.bool(s.mmsEnabled)
    }

    internal fun read(r: BinaryReader): AppSettings {
        val version = r.int()
        if (version !in 1..VERSION) throw BackupFormatException("Unsupported settings version $version")
        val home = r.string()
        val callEnabled = r.bool()
        val blockMode = enumAt(BlockMode.entries, r.int())
        val hidden = r.bool()
        val cfMode = enumAt(CountryFilterMode.entries, r.int())
        val codes = LinkedHashSet<String>()
        repeat(r.count(4)) { codes.add(r.requireString()) }
        val repEnabled = r.bool()
        val repThreshold = r.int()
        val repWindow = r.int()
        val trustBook = r.bool()
        val smsEnabled = r.bool()
        val threshold = enumAt(Verdict.entries, r.int())
        val retention = r.int()
        val hideContent = r.bool()
        val lastCall = r.int()
        val lastSms = r.int()
        val secure = if (version >= 2) r.bool() else true // version 1 files predate this setting
        val mms = if (version >= 3) r.bool() else false   // version 1-2 files predate MMS
        return AppSettings(
            homeCallingCode = home,
            callProtectionEnabled = callEnabled,
            blockMode = blockMode,
            blockHiddenNumbers = hidden,
            countryFilterMode = cfMode,
            countryCodes = codes,
            repeatedEnabled = repEnabled,
            repeatedThreshold = repThreshold.coerceIn(2, 50),
            repeatedWindowMinutes = repWindow.coerceIn(1, 1440),
            trustAddressBook = trustBook,
            smsProtectionEnabled = smsEnabled,
            quarantineThreshold = threshold,
            retentionDays = retention.coerceIn(7, 3650),
            hideNotificationContent = hideContent,
            lastCallRoleState = lastCall,
            lastSmsRoleState = lastSms,
            secureWindow = secure,
            mmsEnabled = mms,
        )
    }

    fun encode(settings: AppSettings): ByteArray = BinaryWriter().also { write(it, settings) }.toByteArray()

    fun decode(bytes: ByteArray): AppSettings = read(BinaryReader(bytes))

    private fun <T> enumAt(entries: List<T>, index: Int): T =
        entries.getOrNull(index) ?: throw BackupFormatException("Unknown enum value $index")
}
