package app.mynotes.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.util.LruCache
import app.mynotes.data.NoteRepository
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.domain.FileKind
import app.mynotes.security.Vault
import app.mynotes.ui.ink.InkRenderer
import app.mynotes.security.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Small pictures of attachments, decoded at the size they are shown and kept in a bounded memory cache.
 * Previews of ordinary files are also kept in the cache folder, which may be cleared at any time. A private
 * picture is never written there, so it never leaves a readable copy behind.
 */
class Thumbnails(context: Context, private val notes: NoteRepository, vault: Vault, scope: CoroutineScope) {
    private class Entry(val bitmap: Bitmap, val private: Boolean)

    val dir = File(context.cacheDir, "previews")
    private val cache = object : LruCache<String, Entry>(((Runtime.getRuntime().maxMemory() / 8) / 1024).toInt()) {
        override fun sizeOf(key: String, value: Entry) = value.bitmap.byteCount / 1024
    }
    private val slots = Semaphore(3)

    init {
        scope.launch { vault.state.collect { if (it != VaultState.UNLOCKED) { cache.snapshot().filterValues { e -> e.private }.keys.forEach(cache::remove); InkRenderer.forget() } } }
    }

    private fun name(id: String, px: Int, dark: Boolean, key: Any?) = "$id/$px/$dark/$key"
    fun cached(id: String, px: Int, dark: Boolean = false, key: Any? = null): Bitmap? = cache.get(name(id, px, dark, key))?.bitmap

    /** Null if the file is missing, damaged, locked or cannot be decoded. */
    suspend fun load(id: String, px: Int, dark: Boolean = false, key: Any? = null): Bitmap? = cached(id, px, dark, key) ?: withContext(Dispatchers.IO) {
        slots.withPermit {
            cached(id, px, dark, key)?.let { return@withPermit it }
            val a = notes.attachmentEntity(id) ?: return@withPermit null
            val layers = notes.layersOf(a)
            val kind = FileKind.of(a.mime)
            // The name of a stored file changes with its content, so an old preview is never shown for a new one.
            val disk = if (a.isPrivate || px > 480) null else File(dir, "${a.fileName}-$px-${layers.joinToString("") { it.fileName.take(8) }}${if (dark && kind == FileKind.DRAWING) "d" else ""}")
            // Damaged files make the decoders throw many different exceptions; any of them means "no picture".
            val b = disk?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) } ?: runCatching {
                when (kind) {
                    FileKind.DRAWING -> InkRenderer.bitmap(notes.ink(a), px, dark)
                    FileKind.PDF -> InkRenderer.over(pdf(a, px), layers.firstOrNull()?.let { notes.markup(it).pages[0] }); FileKind.VIDEO -> video(a, px)
                    FileKind.IMAGE -> InkRenderer.over(image(a, px), layers.firstOrNull()?.let { notes.markup(it).pages[0] }); else -> null
                }
            }.getOrNull()?.also { b -> if (disk != null) runCatching { dir.mkdirs(); val t = File(dir, disk.name + ".tmp"); t.outputStream().use { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) }; t.renameTo(disk) } }
            if (b != null) cache.put(name(id, px, dark, key), Entry(b, a.isPrivate))
            b
        }
    }

    fun image(a: AttachmentEntity, px: Int): Bitmap {
        val src = if (a.isPrivate) ImageDecoder.createSource(ByteBuffer.wrap(notes.files.open(a).use { it.readBytes() })) else ImageDecoder.createSource(notes.files.file(a.fileName))
        return ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = px.toFloat() / maxOf(info.size.width, info.size.height)
            if (s < 1f) d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
        }
    }

    private fun video(a: AttachmentEntity, px: Int): Bitmap? = notes.files.openSeekable(a).use { fd ->
        MediaMetadataRetriever().use { m -> m.setDataSource(fd.fileDescriptor); m.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px) }
    }

    private fun pdf(a: AttachmentEntity, px: Int): Bitmap = PdfRenderer(notes.files.openSeekable(a)).use { r -> r.openPage(0).use { render(it, px) } }

    /** Removes everything that can be made again. */
    fun clear() { cache.evictAll(); dir.deleteRecursively() }

    companion object {
        fun render(p: PdfRenderer.Page, width: Int): Bitmap {
            val h = (width.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(1, width * 4)
            return Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }
    }
}
