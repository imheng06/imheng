package app.mynotes.importer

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

    /** Copies one file chosen in the editor. Null if it is neither a picture nor a PDF. */
    suspend fun stageAttachment(uri: Uri, encrypt: Boolean): NoteRepository.NewFile? = withContext(Dispatchers.IO) {
        val (name, mime) = describe(uri)
        val plain = open(uri).use { store.stage(it) }
        val f = attachment(plain, name, mime) ?: return@withContext null
        if (!encrypt) return@withContext f
        try { NoteRepository.NewFile(plain.file.inputStream().use { store.stage(it, encrypt = true) }, f.name, f.mime, f.width, f.height) } finally { plain.file.delete() }
    }

    /** Looks at the content, not at the claimed type, and drops the copy if it cannot be shown. */
    private fun attachment(s: StagedFile, name: String, declared: String): NoteRepository.NewFile? {
        if (isPdf(s)) return NoteRepository.NewFile(s, if (name.contains('.')) name else "$name.pdf", "application/pdf")
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(s.file.path, o)
        if (o.outWidth > 0 && o.outHeight > 0) return NoteRepository.NewFile(s, name, o.outMimeType ?: declared, o.outWidth, o.outHeight)
        s.file.delete()
        return null
    }

    private fun isPdf(s: StagedFile) = s.file.inputStream().use { it.readNBytes(1024) }.toString(Charsets.ISO_8859_1).contains("%PDF-")

    companion object {
        const val WORD = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private const val MAX_TEXT = 8 shl 20
        /** Types offered in the "import files" picker. */
        val PICKER = arrayOf("text/*", "image/*", "application/pdf", WORD)
    }
}
