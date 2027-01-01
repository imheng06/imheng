package com.imheng.focuslens

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Files go to Movies/FocusLens and Pictures/FocusLens and only appear there once they are complete. */
object Gallery {
    fun create(c: Context, video: Boolean): Uri {
        val name = "Focus_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name + if (video) ".mp4" else ".png")
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/FocusLens")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(c.contentResolver.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)) { "Cannot write to the gallery" }
    }
    fun finish(c: Context, u: Uri, ok: Boolean) {
        if (ok) c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) else c.contentResolver.delete(u, null, null)
    }
}
