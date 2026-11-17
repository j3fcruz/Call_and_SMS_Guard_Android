package com.patronhubdevs.callsmsguard.platform

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureStorageException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * AES-256-GCM using a non-exportable key held in the Android Keystore (StrongBox when the device
 * has it). Only platform primitives are used; there is no custom cryptography.
 * Blob layout: ivLength(1) | iv | ciphertext+tag. [aad] binds a blob to its purpose.
 */
class KeystoreCipher(private val alias: String) {

    fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(aad)
            val iv = cipher.iv
            return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(plain)
        } catch (e: Exception) {
            throw SecureStorageException("Encryption failed", e)
        }
    }

    fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray {
        try {
            if (blob.isEmpty()) throw SecureStorageException("Empty blob")
            val ivLength = blob[0].toInt() and 0xFF
            if (ivLength != 12 || blob.size <= 1 + ivLength) throw SecureStorageException("Malformed blob")
            val iv = blob.copyOfRange(1, 1 + ivLength)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            return cipher.doFinal(blob, 1 + ivLength, blob.size - 1 - ivLength)
        } catch (e: SecureStorageException) {
            throw e
        } catch (e: Exception) {
            throw SecureStorageException("Decryption failed", e)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return try {
            generate(strongBox = true)
        } catch (e: Exception) {
            generate(strongBox = false) // device without StrongBox
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setIsStrongBoxBacked(true)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(builder.build())
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/** A file whose entire content is encrypted with a [KeystoreCipher]; writes are atomic. */
class SecureFile(file: File, private val cipher: KeystoreCipher, private val label: String) {
    private val atomic = AtomicFile(file)
    private val aad = label.toByteArray(Charsets.UTF_8)

    fun exists(): Boolean = atomic.baseFile.exists()

    /** Null when the file does not exist. Throws [SecureStorageException] if it cannot be decrypted. */
    fun read(): ByteArray? {
        if (!atomic.baseFile.exists()) return null
        return cipher.decrypt(atomic.readFully(), aad)
    }

    fun write(plain: ByteArray) {
        val blob = cipher.encrypt(plain, aad)
        val out = atomic.startWrite()
        try {
            out.write(blob)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw SecureStorageException("Could not write $label", e)
        }
    }

    fun delete() = atomic.delete()
}
