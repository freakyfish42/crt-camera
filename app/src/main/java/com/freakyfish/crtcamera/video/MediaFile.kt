package com.freakyfish.crtcamera.video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** A new video or photo in the phone's gallery, hidden until [publish]. */
internal class MediaFile private constructor(context: Context, collection: Uri, name: String, type: String) {
    private val resolver = context.contentResolver
    private val uri: Uri
    private val wantedName = name
    val file: ParcelFileDescriptor

    init {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        uri = resolver.insert(collection, values) ?: throw IOException("Could not create a file")
        file = try {
            resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Could not open the new file")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Null when the phone won't say. */
    fun freeBytes(): Long? = try {
        Os.fstatvfs(file.fileDescriptor).let { it.f_bavail * it.f_frsize }
    } catch (_: ErrnoException) {
        null
    }

    /** The file is complete, but the gallery doesn't show it. */
    class HiddenException(val fileName: String, cause: Exception) :
        IOException("$fileName is complete, but the phone's gallery could not show it: ${cause.message}", cause)

    /** Closes the file and shows it in the gallery. Returns its name, which can differ if the wanted one was taken. */
    fun publish(): String {
        file.close()
        try {
            show()
        } catch (_: Exception) {
            try {
                show()
            } catch (e: Exception) {
                throw HiddenException(wantedName, e)
            }
        }
        return try {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (_: RuntimeException) {
            null
        } ?: wantedName
    }

    private fun show() {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun delete() {
        try {
            file.close()
        } catch (_: IOException) {
            // Closing can fail on a full disk; the file goes away either way.
        }
        try {
            resolver.delete(uri, null, null)
        } catch (_: RuntimeException) {
            // The phone removes hidden files by itself after a week.
        }
    }

    companion object {
        /** Where the phone's own camera saves, because the Photos app only shows that folder in its main view. */
        private val FOLDER = "${Environment.DIRECTORY_DCIM}/Camera"
        const val NAME_START = "CRT_"

        fun video(context: Context) = MediaFile(
            context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "${name()}.mp4", "video/mp4",
        )

        fun photo(context: Context) = MediaFile(
            context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "${name()}.jpg", "image/jpeg",
        )

        private fun name() = NAME_START + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
    }
}
