package com.patronhubdevs.callsmsguard.platform

import android.content.Context
import com.patronhubdevs.callsmsguard.core.settings.AppSettings
import com.patronhubdevs.callsmsguard.core.settings.AppSettingsCodec
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Settings are serialized with the core codec and stored as one Keystore-encrypted file in the
 * app's no-backup directory. Reads are served from memory so call screening never waits on disk.
 */
class SettingsStore(context: Context) {
    private val file = SecureFile(
        File(context.noBackupFilesDir, "settings.bin"),
        KeystoreCipher("callsmsguard.settings.v1"),
        "settings",
    )

    @Volatile private var cached: AppSettings? = null
    private val listeners = CopyOnWriteArrayList<(AppSettings) -> Unit>()

    fun get(): AppSettings = cached ?: synchronized(this) { cached ?: load().also { cached = it } }

    private fun load(): AppSettings = try {
        file.read()?.let { AppSettingsCodec.decode(it) } ?: AppSettings()
    } catch (e: Exception) {
        AppSettings() // unreadable (e.g. keystore key lost): fall back to safe defaults
    }

    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = synchronized(this) {
            val updated = transform(get())
            file.write(AppSettingsCodec.encode(updated))
            cached = updated
            updated
        }
        listeners.forEach { it(next) }
        return next
    }

    fun addListener(listener: (AppSettings) -> Unit) { listeners.add(listener) }

    fun removeListener(listener: (AppSettings) -> Unit) { listeners.remove(listener) }

    fun reset() {
        synchronized(this) { file.delete(); cached = null }
        listeners.forEach { it(get()) }
    }
}
