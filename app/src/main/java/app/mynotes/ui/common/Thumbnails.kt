package app.mynotes.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.security.Vault
import app.mynotes.security.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * Small pictures of attachments, decoded at the size they are shown and kept in a bounded memory cache.
 * Nothing is cached on disk, so a private picture never leaves a readable copy behind.
 */
class Thumbnails(context: Context, private val notes: NoteRepository, vault: Vault, scope: CoroutineScope) {
    private class Entry(val bitmap: Bitmap, val private: Boolean)

    private val cache = object : LruCache<String, Entry>(((Runtime.getRuntime().maxMemory() / 8) / 1024).toInt()) {
        override fun sizeOf(key: String, value: Entry) = value.bitmap.byteCount / 1024
    }
    private val slots = Semaphore(3)

    init {
        scope.launch { vault.state.collect { if (it != VaultState.UNLOCKED) cache.snapshot().filterValues { e -> e.private }.keys.forEach(cache::remove) } }
    }

    fun cached(id: String, px: Int): Bitmap? = cache.get("$id/$px")?.bitmap

    /** Null if the file is missing, damaged, locked or cannot be decoded. */
    suspend fun load(id: String, px: Int): Bitmap? = cached(id, px) ?: withContext(Dispatchers.IO) {
        slots.withPermit {
            cached(id, px)?.let { return@withPermit it }
            val a = notes.attachmentEntity(id) ?: return@withPermit null
            // Damaged files make the decoders throw many different exceptions; any of them means "no picture".
            val b = runCatching { if (a.isPdf) pdf(a, px) else image(a, px) }.getOrNull()
            if (b != null) cache.put("$id/$px", Entry(b, a.isPrivate))
            b
        }
    }

    fun image(a: AttachmentEntity, px: Int): Bitmap {
        val src = if (a.isPrivate) ImageDecoder.createSource(ByteBuffer.wrap(notes.files.open(a).use { it.readBytes() })) else ImageDecoder.createSource(notes.files.file(a.fileName))
        return ImageDecoder.decodeBitmap(src) { d, info, _ ->
            val s = px.toFloat() / maxOf(info.size.width, info.size.height)
            if (s < 1f) d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
        }
    }

    private fun pdf(a: AttachmentEntity, px: Int): Bitmap = PdfRenderer(notes.files.openSeekable(a)).use { r -> r.openPage(0).use { render(it, px) } }

    companion object {
        fun render(p: PdfRenderer.Page, width: Int): Bitmap {
            val h = (width.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(1, width * 4)
            return Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
    }
}
