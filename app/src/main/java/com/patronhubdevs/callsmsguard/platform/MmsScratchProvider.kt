package com.patronhubdevs.callsmsguard.platform

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Lets the telephony process write a downloaded MMS PDU into (and read an outgoing PDU from) a file
 * in this app's cache. Not exported: access exists only through URI grants this app issues to
 * com.android.phone for one named file. Names are validated so nothing outside the scratch directory
 * can ever be opened.
 */
class MmsScratchProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException()
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (!NAME.matches(name)) throw FileNotFoundException()
        val dir = File(ctx.cacheDir, SCRATCH_DIR).apply { mkdirs() }
        val file = File(dir, name)
        if (file.canonicalFile.parentFile != dir.canonicalFile) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val SCRATCH_DIR = "mms_scratch"
        private val NAME = Regex("^[A-Za-z0-9_]{1,40}\\.pdu$")
    }
}
