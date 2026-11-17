package com.patronhubdevs.callsmsguard.core.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupException(message: String) : Exception(message)

/**
 * Passphrase-based backup encryption using only standard JCA primitives:
 * PBKDF2-HMAC-SHA256 to derive a 256-bit key and AES-256-GCM for authenticated encryption.
 * The header (magic, version, iteration count, salt, IV) is authenticated as GCM associated data.
 *
 * File layout: "PHGB" | version(1) | iterations(4) | salt(16) | iv(12) | ciphertext+tag
 */
object BackupCrypto {
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_PASSPHRASE_LENGTH = 10
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 5_000_000
    private const val SALT_LENGTH = 16
    private const val IV_LENGTH = 12
    private const val TAG_BITS = 128
    private val MAGIC = byteArrayOf('P'.code.toByte(), 'H'.code.toByte(), 'G'.code.toByte(), 'B'.code.toByte())
    private const val VERSION: Byte = 1
    private const val HEADER_LENGTH = 4 + 1 + 4 + SALT_LENGTH + IV_LENGTH

    fun passphraseProblem(passphrase: CharArray): String? =
        if (passphrase.size < MIN_PASSPHRASE_LENGTH) "Use a passphrase of at least $MIN_PASSPHRASE_LENGTH characters." else null

    fun encrypt(
        plain: ByteArray,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        passphraseProblem(passphrase)?.let { throw BackupException(it) }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "iterations out of range" }
        val salt = ByteArray(SALT_LENGTH).also(random::nextBytes)
        val iv = ByteArray(IV_LENGTH).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_LENGTH)
            .put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv).array()
        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            return header + cipher.doFinal(plain)
        } catch (e: GeneralSecurityException) {
            throw BackupException("Encryption failed")
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(blob: ByteArray, passphrase: CharArray): ByteArray {
        if (blob.size < HEADER_LENGTH + TAG_BITS / 8) throw BackupException("This file is not a valid backup.")
        val buf = ByteBuffer.wrap(blob)
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(MAGIC)) throw BackupException("This file is not a backup from this app.")
        val version = buf.get()
        if (version != VERSION) throw BackupException("Unsupported backup version $version.")
        val iterations = buf.getInt()
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw BackupException("Backup header is corrupt.")
        val salt = ByteArray(SALT_LENGTH).also { buf.get(it) }
        val iv = ByteArray(IV_LENGTH).also { buf.get(it) }
        val header = blob.copyOfRange(0, HEADER_LENGTH)
        val key = deriveKey(passphrase, salt, iterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(header)
            return cipher.doFinal(blob, HEADER_LENGTH, blob.size - HEADER_LENGTH)
        } catch (e: GeneralSecurityException) {
            // GCM authentication failure: wrong passphrase or modified file; deliberately indistinguishable.
            throw BackupException("Wrong passphrase, or the backup file is damaged.")
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/** Convenience wrapper: snapshot <-> encrypted file bytes. */
object BackupService {
    fun createBackup(snapshot: BackupSnapshot, passphrase: CharArray): ByteArray =
        BackupCrypto.encrypt(BackupCodec.encode(snapshot), passphrase)

    fun readBackup(blob: ByteArray, passphrase: CharArray): BackupSnapshot {
        val plain = BackupCrypto.decrypt(blob, passphrase)
        return try {
            BackupCodec.decode(plain)
        } catch (e: BackupFormatException) {
            throw BackupException("The backup could not be read: ${e.message}")
        }
    }
}
