package com.patronhubdevs.callsmsguard.platform

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import com.patronhubdevs.callsmsguard.core.mms.MmsLimits
import com.patronhubdevs.callsmsguard.core.mms.MmsTransport
import com.patronhubdevs.callsmsguard.telephony.MmsDownloadReceiver
import com.patronhubdevs.callsmsguard.telephony.MmsSendReceiver
import java.io.File
import java.io.FileInputStream

/**
 * Hands MMS to the platform through the supported APIs only: SmsManager.downloadMultimediaMessage and
 * sendMultimediaMessage. The telephony stack performs the carrier HTTP exchange using the SIM's own
 * MMS settings; this app never opens a network connection (it has no INTERNET permission).
 * PDUs pass through a short-lived scratch file that is deleted as soon as the result is processed.
 */
class MmsTransportAndroid(private val context: Context) : MmsTransport {
    private val dir: File get() = File(context.cacheDir, MmsScratchProvider.SCRATCH_DIR).apply { mkdirs() }

    private fun uriFor(name: String): Uri =
        Uri.Builder().scheme("content").authority("${context.packageName}.mmsscratch").appendPath(name).build()

    private fun grantToTelephony(uri: Uri) {
        context.grantUriPermission(
            TELEPHONY_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    private fun resultIntent(receiver: Class<*>, action: String, recordId: Long): PendingIntent {
        val intent = Intent(context, receiver).setAction(action).putExtra(EXTRA_ID, recordId)
        intent.data = Uri.parse("guardmms://${action.substringAfterLast('.')}/$recordId") // unique PendingIntent per record
        // Mutable so the platform can attach its result extras; the intent is explicit (our own receiver).
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }

    override fun startDownload(recordId: Long, contentLocation: String): Boolean = try {
        val name = "dl_$recordId.pdu"
        File(dir, name).apply { delete(); createNewFile() }
        val uri = uriFor(name)
        grantToTelephony(uri)
        val manager = smsManager()
        if (manager == null) {
            cleanup(recordId)
            false
        } else {
            manager.downloadMultimediaMessage(context, contentLocation, uri, null, resultIntent(MmsDownloadReceiver::class.java, MmsDownloadReceiver.ACTION, recordId))
            true
        }
    } catch (e: Exception) {
        cleanup(recordId)
        false
    }

    override fun startSend(recordId: Long, pdu: ByteArray): Boolean = try {
        val name = "send_$recordId.pdu"
        File(dir, name).writeBytes(pdu)
        val uri = uriFor(name)
        grantToTelephony(uri)
        val manager = smsManager()
        if (manager == null) {
            cleanup(recordId)
            false
        } else {
            manager.sendMultimediaMessage(context, uri, null, null, resultIntent(MmsSendReceiver::class.java, MmsSendReceiver.ACTION, recordId))
            true
        }
    } catch (e: Exception) {
        cleanup(recordId)
        false
    }

    /** Reads what the platform wrote, bounded to one byte past the limit so oversize is detectable. */
    fun readDownloaded(recordId: Long): ByteArray? {
        val f = File(dir, "dl_$recordId.pdu")
        if (!f.exists()) return null
        val max = MmsLimits.MAX_INCOMING_MESSAGE_BYTES + 1
        FileInputStream(f).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (out.size() < max) {
                val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    fun cleanup(recordId: Long) {
        File(dir, "dl_$recordId.pdu").delete()
        File(dir, "send_$recordId.pdu").delete()
    }

    /** Removes scratch files left behind by a crash. */
    fun sweepScratch(olderThanMillis: Long = 24L * 3600 * 1000) {
        val cutoff = System.currentTimeMillis() - olderThanMillis
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** The carrier's own size limit when the SIM reports one, else a conservative default. */
    fun carrierMaxBytes(): Int {
        val reported = try {
            smsManager()?.carrierConfigValues?.getInt("maxMessageSize", 0) ?: 0
        } catch (e: Exception) {
            0
        }
        return if (reported in 50_000..MmsLimits.MAX_INCOMING_MESSAGE_BYTES) reported else MmsLimits.DEFAULT_OUTGOING_MESSAGE_BYTES
    }

    private fun smsManager(): SmsManager? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        const val EXTRA_ID = "mms_record_id"
        private const val TELEPHONY_PACKAGE = "com.android.phone"
    }
}
