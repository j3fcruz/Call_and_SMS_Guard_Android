package com.patronhubdevs.callsmsguard.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import com.patronhubdevs.callsmsguard.core.flow.ContactLookup

/**
 * Looks a number up in the address book. Works only if the user opted in AND granted READ_CONTACTS;
 * otherwise it answers false without touching contacts. Nothing is read in bulk or stored.
 */
class ContactsGateway(private val context: Context) : ContactLookup {

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override fun isInAddressBook(rawNumber: String?): Boolean {
        if (rawNumber.isNullOrBlank() || !hasPermission()) return false
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(rawNumber))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() } ?: false
        } catch (e: Exception) {
            false
        }
    }
}

/** Asks the platform whether a number is an emergency number for the current SIM/network. */
object EmergencyChecker {
    @Suppress("DEPRECATION")
    fun isEmergency(number: String?): Boolean {
        if (number.isNullOrBlank()) return false
        return try {
            PhoneNumberUtils.isEmergencyNumber(number)
        } catch (e: Exception) {
            false
        }
    }
}
