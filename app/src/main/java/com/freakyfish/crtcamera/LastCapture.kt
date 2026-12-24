package com.freakyfish.crtcamera

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import com.freakyfish.crtcamera.video.MediaFile

/** Finds the newest video or photo this app has saved. [onFound] comes on a background thread. */
class LastCapture(context: Context, private val onFound: (Bitmap?) -> Unit) {
    private val resolver = context.contentResolver
    private val thread = HandlerThread("last capture").apply { start() }
    private val handler = Handler(thread.looper)

    private class Capture(val uri: Uri, val type: String, val added: Long, val id: Long)

    /** Whether the newest one has been shown; its small picture can come late or fail. */
    private var shown = false

    @Volatile
    private var newest: Capture? = null

    fun refresh() {
        handler.post {
            val found = listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                .mapNotNull(::newestIn)
                .maxWithOrNull(compareBy({ it.added }, { it.id }))
            if (found?.uri == newest?.uri && shown) return@post
            newest = found
            val picture = try {
                found?.let { resolver.loadThumbnail(it.uri, Size(SIZE, SIZE), null) }
            } catch (_: Exception) {
                null
            }
            shown = found == null || picture != null
            onFound(picture)
        }
    }

    /** Null when there is nothing to open. */
    fun openIntent(): Intent? = newest?.let {
        Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun release() {
        thread.quitSafely()
    }

    // Without a storage permission, Android only lists the files the app has made itself.
    private fun newestIn(collection: Uri): Capture? = try {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_ADDED)
        resolver.query(
            collection,
            columns,
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("${MediaFile.NAME_START}%"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
        )?.use {
            if (it.moveToFirst()) {
                val id = it.getLong(0)
                Capture(ContentUris.withAppendedId(collection, id), it.getString(1), it.getLong(2), id)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val SIZE = 192
    }
}
