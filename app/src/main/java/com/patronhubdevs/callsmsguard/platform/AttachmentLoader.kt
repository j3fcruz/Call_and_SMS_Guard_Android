package com.patronhubdevs.callsmsguard.platform

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import com.patronhubdevs.callsmsguard.core.mms.OutgoingAttachment
import java.io.ByteArrayOutputStream

/**
 * Turns a user-picked file into an MMS attachment that fits the carrier limit. Photos are re-encoded
 * as JPEG (which also strips EXIF metadata such as GPS location) and scaled down until they fit;
 * other files are sent unchanged or refused if too large. The picked URI is only read, never stored.
 */
object AttachmentLoader {
    sealed interface Result {
        class Ok(val attachment: OutgoingAttachment) : Result
        class Rejected(val reason: String) : Result
    }

    private const val MAX_EDGE = 1600
    private val SHRINKABLE = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")

    fun load(context: Context, uri: Uri, maxBytes: Int): Result {
        val resolver = context.contentResolver
        val type = (resolver.getType(uri) ?: "application/octet-stream").lowercase()
        val name = displayName(resolver, uri) ?: "attachment"
        return try {
            if (type in SHRINKABLE) {
                shrink(resolver, uri, name, maxBytes)
            } else {
                val bytes = readCapped(resolver, uri, maxBytes + 1)
                if (bytes.size > maxBytes) {
                    Result.Rejected("\"$name\" is larger than this message's ${maxBytes / 1024} KB limit.")
                } else {
                    Result.Ok(OutgoingAttachment(type, name, bytes))
                }
            }
        } catch (e: Exception) {
            Result.Rejected("Could not read \"$name\".")
        }
    }

    private fun shrink(resolver: ContentResolver, uri: Uri, name: String, maxBytes: Int): Result {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Result.Rejected("\"$name\" is not a readable image.")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return Result.Rejected("\"$name\" could not be decoded.")
        val base = rotateUpright(resolver, uri, decoded)
        val outName = name.substringBeforeLast('.', name).ifEmpty { "photo" } + ".jpg"
        var scale = 1.0f
        repeat(5) {
            val bitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(base, (base.width * scale).toInt().coerceAtLeast(1), (base.height * scale).toInt().coerceAtLeast(1), true)
            } else {
                base
            }
            for (quality in intArrayOf(85, 70, 55, 40)) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= maxBytes) return Result.Ok(OutgoingAttachment("image/jpeg", outName, out.toByteArray()))
            }
            scale *= 0.7f
        }
        return Result.Rejected("\"$name\" could not be shrunk below the ${maxBytes / 1024} KB limit.")
    }

    private fun rotateUpright(resolver: ContentResolver, uri: Uri, bitmap: Bitmap): Bitmap {
        val degrees = try {
            resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) {
            0f
        }
        if (degrees == 0f) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    private fun readCapped(resolver: ContentResolver, uri: Uri, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            while (out.size() < max) {
                val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) {
        null
    }
}
