package app.mynotes.importer

import java.io.File
import app.mynotes.domain.FileInfo
import android.webkit.MimeTypeMap
import android.os.ParcelFileDescriptor
import android.media.MediaMetadataRetriever
import android.media.ExifInterface
import android.graphics.pdf.PdfRenderer
import android.graphics.ImageDecoder
import android.graphics.Bitmap
import android.content.ContentResolver
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import app.mynotes.data.NoteRepository
import app.mynotes.data.files.AttachmentStore
import app.mynotes.data.files.LowStorageException
import app.mynotes.data.files.StagedFile
import app.mynotes.domain.Markdown
import app.mynotes.domain.RichDoc
import app.mynotes.domain.SearchText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** A note that will be created once the user confirms. Its files are already safely copied. */
data class ImportDraft(
    val title: String,
    val doc: RichDoc,
    val files: List<NoteRepository.NewFile>,
    val hash: String,
    val duplicate: Boolean,
)

data class ImportPlan(val drafts: List<ImportDraft>, val skipped: List<String>)

class ImportManager(private val resolver: ContentResolver, private val repo: NoteRepository, private val store: AttachmentStore) {

    suspend fun fromIntent(i: Intent): ImportPlan {
        val uris = when (i.action) {
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }.ifEmpty { i.clipData?.let { c -> (0 until c.itemCount).mapNotNull { n -> c.getItemAt(n).uri } }.orEmpty() }
        val texts = i.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n") ?: i.getCharSequenceExtra(Intent.EXTRA_TEXT)
        return prepare(
            title = i.getStringExtra(Intent.EXTRA_SUBJECT) ?: i.getStringExtra(Intent.EXTRA_TITLE),
            text = texts, html = i.getStringExtra(Intent.EXTRA_HTML_TEXT),
            uris = uris.distinct(),
        )
    }

    /**
     * Copies and understands shared content. Several text documents become one note each; anything else
     * becomes a single note with attachments.
     */
    suspend fun prepare(title: String?, text: CharSequence?, html: String?, uris: List<Uri>): ImportPlan = withContext(Dispatchers.IO) {
        val skipped = ArrayList<String>()
        val files = ArrayList<NoteRepository.NewFile>()
        val docs = ArrayList<Pair<String, RichDoc>>()
        val ownFiles = HashMap<Int, List<NoteRepository.NewFile>>()
        try {
            for (uri in uris) {
                coroutineContext.ensureActive()
                // Only content other apps offer; a file:// link could point at this app's own private data.
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) { skipped.add(uri.lastPathSegment ?: "?"); continue }
                val (name, declared) = describe(uri)
                try {
                    open(uri).use { input ->
                        when (val kind = kindOf(name, declared)) {
                            Kind.TEXT, Kind.MARKDOWN, Kind.HTML -> docs.add(name.substringBeforeLast('.') to parseText(input, kind))
                            Kind.WORD -> {
                                val pics = ArrayList<NoteRepository.NewFile>()
                                val d = DocxReader.read(input) { n, data -> attachment(store.stage(data), n, "image/*")?.let(pics::add) }
                                ownFiles[docs.size] = pics
                                docs.add(name.substringBeforeLast('.') to d)
                            }
                            Kind.FILE -> attachment(store.stage(input), name, declared)?.let(files::add) ?: skipped.add(name)
                        }
                    }
                } catch (e: LowStorageException) { throw e
                } catch (e: IOException) { skipped.add(name)
                } catch (e: SecurityException) { skipped.add(name)
                } catch (e: org.xmlpull.v1.XmlPullParserException) { skipped.add(name) }
            }
            val body = when {
                html != null && SpannedCodec.hasFormatting(html) -> SpannedCodec.fromHtml(html)
                text is android.text.Spanned -> SpannedCodec.fromSpanned(text)
                text != null -> Markdown.parseShared(text.toString())
                else -> RichDoc.EMPTY
            }
            val drafts = ArrayList<ImportDraft>()
            if (docs.size > 1 && body.isBlank && files.isEmpty()) {
                docs.forEachIndexed { i, (n, d) -> drafts += draft(n, d, ownFiles[i].orEmpty()) }
            } else {
                val all = docs.fold(body) { acc, d -> acc + d.second }
                val allFiles = files + ownFiles.values.flatten()
                if (!all.isBlank || allFiles.isNotEmpty()) drafts += draft(title ?: docs.singleOrNull()?.first, all, allFiles)
            }
            ImportPlan(drafts, skipped)
        } catch (t: Throwable) {
            (files + ownFiles.values.flatten()).forEach { it.staged.file.delete() }
            throw t
        }
    }

    private suspend fun draft(title: String?, doc: RichDoc, files: List<NoteRepository.NewFile>): List<ImportDraft> {
        var t = title?.trim().orEmpty()
        var d = doc
        val first = d.blocks.indexOfFirst { it.text.isNotBlank() }
        if (first >= 0) {
            val line = d.blocks[first].text.trim()
            val more = d.blocks.drop(first + 1).any { it.text.isNotBlank() }
            // Notes apps usually share the title as the first line.
            if ((t.isEmpty() && more && line.length <= 80) || (t.isNotEmpty() && line == t)) {
                t = line
                d = RichDoc(blocks = d.blocks.drop(first + 1).dropWhile { it.text.isBlank() })
            }
        }
        val parts = d.splitToFit()
        return parts.mapIndexed { i, part ->
            val f = if (i == 0) files else emptyList()
            val h = hash(t, part, f)
            ImportDraft(if (parts.size > 1) "$t (${i + 1}/${parts.size})".trim() else t, part, f, h, repo.importedBefore(h))
        }
    }

    private fun hash(title: String, d: RichDoc, f: List<NoteRepository.NewFile>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(SearchText.normalize(title + " " + d.plainText).encodeToByteArray())
        f.map { it.staged.sha256 }.sorted().forEach { md.update(it.encodeToByteArray()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun commit(d: ImportDraft, folderId: String?): String = repo.createWithFiles(d.title, d.doc, folderId, d.files, d.hash)

    fun discard(d: ImportDraft) = d.files.forEach { it.staged.file.delete() }

    // --- Files -------------------------------------------------------------------------------------------

    private enum class Kind { TEXT, MARKDOWN, HTML, WORD, FILE }

    private fun kindOf(name: String, mime: String): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            mime == WORD || ext == "docx" -> Kind.WORD
            mime == "text/html" || ext == "html" || ext == "htm" -> Kind.HTML
            mime == "text/markdown" || ext == "md" -> Kind.MARKDOWN
            mime.startsWith("text/") || ext == "txt" -> Kind.TEXT
            else -> Kind.FILE
        }
    }

    private fun parseText(input: InputStream, kind: Kind): RichDoc {
        val bytes = input.readNBytes(MAX_TEXT + 1)
        if (bytes.size > MAX_TEXT) throw IOException("Text file too large")
        val s = decode(bytes)
        return when (kind) { Kind.MARKDOWN -> Markdown.parse(s); Kind.HTML -> SpannedCodec.fromHtml(s); else -> Markdown.parseShared(s) }
    }

    private fun decode(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        else -> b.decodeToString().removePrefix("\uFEFF")
    }

    private fun open(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")

    private fun describe(uri: Uri): Pair<String, String> {
        val name = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: RuntimeException) { null }
        return (name ?: uri.lastPathSegment ?: "file").substringAfterLast('/').take(120) to resolver.getType(uri).orEmpty()
    }

    /** Copies one file chosen in the editor. With [shrink], large photos are stored smaller. */
    suspend fun stageAttachment(uri: Uri, encrypt: Boolean, shrink: Boolean = false): NoteRepository.NewFile? = withContext(Dispatchers.IO) {
        val (name, mime) = describe(uri)
        val plain = open(uri).use { store.stage(it) }
        val f = attachment(plain, name, mime) ?: return@withContext null
        seal(if (shrink) shrink(f) else f, encrypt)
    }

    /** A file made by the app itself, such as a photo or a recording. The original is deleted. */
    suspend fun stageFile(file: File, name: String, mime: String, encrypt: Boolean, shrink: Boolean = false, extra: String = "", text: String = ""): NoteRepository.NewFile? = withContext(Dispatchers.IO) {
        val f = try { attachment(file.inputStream().use { store.stage(it) }, name, mime) } finally { file.delete() } ?: return@withContext null
        val g = if (shrink) shrink(f) else f
        seal(NoteRepository.NewFile(g.staged, g.name, g.mime, g.width, g.height, extra.ifEmpty { g.extra }, text), encrypt)
    }

    private fun seal(f: NoteRepository.NewFile, encrypt: Boolean): NoteRepository.NewFile {
        if (!encrypt) return f
        return try { NoteRepository.NewFile(f.staged.file.inputStream().use { store.stage(it, encrypt = true) }, f.name, f.mime, f.width, f.height, f.extra, f.text) } finally { f.staged.file.delete() }
    }

    /** Stores a photo with at most [MAX_SIDE] pixels per side, if that really saves space. */
    private fun shrink(f: NoteRepository.NewFile): NoteRepository.NewFile {
        val side = maxOf(f.width, f.height)
        if (f.mime !in PHOTO || side <= MAX_SIDE && f.staged.size < 3L shl 20) return f
        var small: StagedFile? = null
        try {
            var w = 0; var h = 0
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f.staged.file)) { d, i, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val s = MAX_SIDE.toFloat() / maxOf(i.size.width, i.size.height); if (s < 1) d.setTargetSize((i.size.width * s).toInt(), (i.size.height * s).toInt())
            }
            w = b.width; h = b.height
            val t = File.createTempFile("photo", null, f.staged.file.parentFile)
            try { t.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }; if (t.length() < f.staged.size * 0.8) small = t.inputStream().use { store.stage(it) } } finally { t.delete(); b.recycle() }
            val s = small ?: return f
            f.staged.file.delete()
            return NoteRepository.NewFile(s, f.name.substringBeforeLast('.') + ".jpg", "image/jpeg", w, h, f.extra)
        } catch (e: IOException) { small?.file?.delete(); return f }
    }

    /** Looks at the content, not only at the claimed type. */
    private fun attachment(s: StagedFile, name: String, declared: String): NoteRepository.NewFile? {
        if (s.size == 0L) { s.file.delete(); return null }
        if (isPdf(s)) {
            // A PDF that Android cannot show is still kept as it is.
            val pages = runCatching { ParcelFileDescriptor.open(s.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { r -> r.openPage(0).use { Triple(r.pageCount, it.width, it.height) } } } }.getOrDefault(Triple(0, 0, 0))
            return NoteRepository.NewFile(s, if (name.contains('.')) name else "$name.pdf", "application/pdf", pages.second, pages.third, FileInfo(pages = pages.first).toJson())
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(s.file.path, o)
        if (o.outWidth > 0 && o.outHeight > 0) {
            // Phones store upright photos lying down, together with a note on how to turn them.
            val turned = try { ExifInterface(s.file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) in 5..8 } catch (e: IOException) { false }
            return NoteRepository.NewFile(s, name, o.outMimeType ?: declared, if (turned) o.outHeight else o.outWidth, if (turned) o.outWidth else o.outHeight)
        }
        val type = declared.takeIf { '/' in it && !it.contains('*') && it != "application/octet-stream" } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        // A file that only pretends to be a PDF, a picture or one of the app's own drawings is stored as an ordinary file.
        if (type.startsWith("application/vnd.mynotes") || type == "application/pdf" || type.startsWith("image/")) return NoteRepository.NewFile(s, name, "application/octet-stream")
        if (type.startsWith("video/") || type.startsWith("audio/")) try {
            MediaMetadataRetriever().use { m ->
                m.setDataSource(s.file.path)
                fun n(k: Int) = m.extractMetadata(k)?.toLongOrNull() ?: 0
                val side = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
                val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                return NoteRepository.NewFile(s, name, type, if (side) h else w, if (side) w else h, FileInfo(duration = n(MediaMetadataRetriever.METADATA_KEY_DURATION)).toJson())
            }
        } catch (e: RuntimeException) { return NoteRepository.NewFile(s, name, type) }
        return NoteRepository.NewFile(s, name, type)
    }

    private fun isPdf(s: StagedFile) = s.file.inputStream().use { it.readNBytes(1024) }.toString(Charsets.ISO_8859_1).contains("%PDF-")

    companion object {
        const val WORD = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private const val MAX_TEXT = 8 shl 20
        private const val MAX_SIDE = 3000
        private val PHOTO = setOf("image/jpeg", "image/heic", "image/heif", "image/avif")
        /** Types offered in the "import files" picker. */
        val PICKER = arrayOf("text/*", "image/*", "application/pdf", WORD)
    }
}
