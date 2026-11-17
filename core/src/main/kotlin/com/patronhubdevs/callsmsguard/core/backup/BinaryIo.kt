package com.patronhubdevs.callsmsguard.core.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class BackupFormatException(message: String) : Exception(message)

/** Tiny length-prefixed binary writer; strings are UTF-8 with an int length (-1 = null). */
internal class BinaryWriter {
    private val bytes = ByteArrayOutputStream()
    private val out = DataOutputStream(bytes)

    fun int(v: Int) = out.writeInt(v)
    fun long(v: Long) = out.writeLong(v)
    fun bool(v: Boolean) = out.writeBoolean(v)
    fun string(v: String?) {
        if (v == null) {
            out.writeInt(-1)
        } else {
            val b = v.toByteArray(Charsets.UTF_8)
            out.writeInt(b.size)
            out.write(b)
        }
    }
    fun bytes(v: ByteArray) = out.write(v)
    fun toByteArray(): ByteArray = bytes.toByteArray()
}

internal class BinaryReader(data: ByteArray) {
    private val total = data.size
    private val input = DataInputStream(ByteArrayInputStream(data))

    private fun remaining(): Int = input.available()

    fun int(): Int = guarded { input.readInt() }
    fun long(): Long = guarded { input.readLong() }
    fun bool(): Boolean = guarded { input.readBoolean() }
    fun string(): String? = guarded {
        val len = input.readInt()
        if (len == -1) return@guarded null
        if (len < 0 || len > remaining()) throw BackupFormatException("Corrupt string length")
        val b = ByteArray(len)
        input.readFully(b)
        String(b, Charsets.UTF_8)
    }
    fun requireString(): String = string() ?: throw BackupFormatException("Unexpected null string")
    fun bytes(n: Int): ByteArray = guarded {
        if (n < 0 || n > remaining()) throw BackupFormatException("Corrupt block length")
        ByteArray(n).also { input.readFully(it) }
    }

    /** Reads a list size and rejects sizes that cannot possibly fit in the remaining bytes. */
    fun count(minBytesPerItem: Int): Int {
        val n = int()
        if (n < 0 || n.toLong() * minBytesPerItem > remaining()) throw BackupFormatException("Corrupt list size (of $total bytes)")
        return n
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: java.io.EOFException) {
        throw BackupFormatException("Unexpected end of data")
    }
}
