package app.mynotes.ui.camera

import androidx.activity.result.PickVisualMediaRequest
import kotlinx.coroutines.flow.first
import app.mynotes.ui.ask.assistError
import app.mynotes.domain.Embed
import app.mynotes.data.Inbox
import app.mynotes.cloud.CloudException
import app.mynotes.cloud.Assistant
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfDocument
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.files.LowStorageException
import app.mynotes.domain.clock
import app.mynotes.media.Look
import app.mynotes.media.Paper
import app.mynotes.media.Quad
import app.mynotes.ui.common.AppIcon
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.ConfirmDialog
import app.mynotes.ui.common.Body
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.stamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** NOTE makes a well-ordered note from one picture. RECEIPT hands one photo to an entry of the money book. */
enum class CameraUse { PHOTO, SCAN, TEXT, NOTE, RECEIPT; val single get() = this == TEXT || this == NOTE }

/** One scanned page: the photo stays untouched until the scan is finished, so every step can be undone. */
class ScanPage(val photo: Bitmap, val quad: Quad, val look: Look = Look.ENHANCED, val turn: Int = 0) {
    fun with(quad: Quad = this.quad, look: Look = this.look, turn: Int = this.turn) = ScanPage(photo, quad, look, turn)
    fun result(max: Int = 2200): Bitmap = Paper.turned(Paper.apply(Paper.straighten(photo, quad, max), look), turn)
}

/** Files from the camera wait here only until they are part of the note. A private note's photo is encrypted right after it is taken. */
private fun AppContainer.shots() = File(app.cacheDir, "camera").apply { mkdirs() }

@Composable
fun CameraScreen(noteId: String, use: CameraUse, back: () -> Unit) {
    val context = LocalContext.current; val app = context.container
    fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }; var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; asked = true }
    LaunchedEffect(Unit) { if (!allowed) { app.lock.expectResult(); ask.launch(Manifest.permission.CAMERA) } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) { if (use == CameraUse.PHOTO || use == CameraUse.RECEIPT) Photos(noteId, use == CameraUse.RECEIPT, back) else Scanner(noteId, use, back) }
        else if (asked) Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) { Body(stringResource(R.string.camera_denied), color = Color.White); Button(back) { Text(stringResource(R.string.back)) } }
    }
}

private class Lens(val preview: PreviewView) { var camera: Camera? by mutableStateOf(null); var failed by mutableStateOf(false) }

@Composable
private fun rememberLens(front: Boolean, vararg uses: androidx.camera.core.UseCase): Lens {
    val context = LocalContext.current; val owner = LocalLifecycleOwner.current
    val lens = remember { Lens(PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE }) }
    LaunchedEffect(front, uses.toList()) {
        try {
            val p = ProcessCameraProvider.awaitInstance(context); p.unbindAll()
            val v = Preview.Builder().build().apply { surfaceProvider = lens.preview.surfaceProvider }
            lens.camera = p.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, v, *uses); lens.failed = false
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { lens.failed = true }
    }
    DisposableEffect(Unit) { onDispose { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } } }
    return lens
}

private suspend fun ImageCapture.shoot(context: Context, to: File) = suspendCancellableCoroutine { k ->
    takePicture(ImageCapture.OutputFileOptions.Builder(to).build(), context.mainExecutor, object : ImageCapture.OnImageSavedCallback {
        override fun onImageSaved(r: ImageCapture.OutputFileResults) = k.resume(Unit)
        override fun onError(e: ImageCaptureException) = k.resumeWithException(IOException(e))
    })
}

/** Stores a finished file in the note. The open editor shows files that its text does not mention yet. */
private suspend fun AppContainer.keep(noteId: String, f: File, name: String, mime: String, text: String = "", then: ((Embed) -> Unit)? = null): String {
    val note = notes.load(noteId) ?: throw IOException("note"); val shrink = settings.now().shrinkPhotos
    val s = importer.stageFile(f, name, mime, note.isPrivate, shrink) ?: throw IOException("empty")
    val a = notes.attach(noteId, s.staged, s.name, s.mime, s.width, s.height, text = text.ifEmpty { s.text }, extra = s.extra)
    val e = Embed(file = a.ref, name = a.name)
    if (then != null) then(e) else inbox.put(noteId, Inbox.Item(listOf(e)))
    return a.id
}

@Composable
private fun Photos(noteId: String, receipt: Boolean, back: () -> Unit) {
    val context = LocalContext.current; val res = LocalResources.current; val app = context.container; val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current
    var front by remember { mutableStateOf(false) }; var video by remember { mutableStateOf(false) }; var flash by remember { mutableIntStateOf(0) }; var busy by remember { mutableStateOf(false) }; var count by remember { mutableIntStateOf(0) }
    val photo = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val film = remember { VideoCapture.withOutput(Recorder.Builder().setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD))).build()) }
    val lens = rememberLens(front, if (video) film else photo)
    var run by remember { mutableStateOf<Recording?>(null) }; var millis by remember { mutableLongStateOf(0L) }
    val name = { stamp(context, System.currentTimeMillis()) }
    fun say(t: Int) { scope.launch { snackbar.showSnackbar(res.getString(t)) } }
    fun leave() { val r = run; if (r != null) r.stop() else if (!busy) back() }
    BackHandler { leave() }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun shoot() = scope.launch {
        busy = true; val f = File(app.shots(), "${System.nanoTime()}.jpg")
        try { photo.flashMode = when (flash) { 1 -> ImageCapture.FLASH_MODE_ON; 2 -> ImageCapture.FLASH_MODE_AUTO; else -> ImageCapture.FLASH_MODE_OFF }; photo.shoot(context, f)
            if (receipt) { app.money.shot.value = f; busy = false; back(); return@launch }
            val private = app.notes.load(noteId)?.isPrivate == true
            if (!private && app.settings.now().savePhotos) withContext(Dispatchers.IO) { app.toGallery(f, res.getString(R.string.photo_name, name())) }
            app.keep(noteId, f, res.getString(R.string.photo_name, name()) + ".jpg", "image/jpeg"); count++
        } catch (e: Exception) { f.delete(); say(if (e is LowStorageException) R.string.err_storage else R.string.camera_failed) }
        busy = false
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun film() {
        run?.let { it.stop(); return }
        if (app.files.dir.usableSpace < 300L shl 20) { say(R.string.err_storage); return }
        val f = File(app.shots(), "${System.nanoTime()}.mp4"); millis = 0
        run = film.output.prepareRecording(context, FileOutputOptions.Builder(f).build()).apply { if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) withAudioEnabled() }.start(context.mainExecutor) { e ->
            if (e is VideoRecordEvent.Status) millis = e.recordingStats.recordedDurationNanos / 1_000_000
            if (e is VideoRecordEvent.Finalize) { run = null; busy = true
                // Not tied to this screen, so a video survives leaving it early.
                app.scope.launch { val ok = runCatching { if (f.length() == 0L) throw IOException("empty"); app.keep(noteId, f, res.getString(R.string.video_name, name()) + ".mp4", "video/mp4") }.isSuccess; withContext(Dispatchers.Main) { busy = false; if (ok) count++ else { f.delete(); say(R.string.camera_failed) } } } }
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            BarButton(R.drawable.ic_close, R.string.close, tint = Color.White) { leave() }
            if (run != null) Text(clock(millis), color = Color(0xFFFF6B60), style = MaterialTheme.typography.titleMedium)
            else if (!video) TextButton({ flash = (flash + 1) % 3 }) { AppIcon(R.drawable.ic_flash, stringResource(R.string.flash), tint = if (flash == 0) Color.Gray else Color(0xFFFFD54A)); Text(stringResource(listOf(R.string.flash_off, R.string.flash_on, R.string.flash_auto)[flash]), color = Color.White) }
            BarButton(R.drawable.ic_flip, R.string.flip_camera, run == null, Color.White) { front = !front }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { AndroidView({ lens.preview }, Modifier.fillMaxSize()); if (lens.failed) Body(stringResource(R.string.camera_failed), color = Color.White); SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) }
        if (!receipt) Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.Center) { FilterChip(!video, { if (run == null) video = false }, { Text(stringResource(R.string.photo)) }); Box(Modifier.size(12.dp)); FilterChip(video, { if (run == null) { video = true; if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { app.lock.expectResult(); mic.launch(Manifest.permission.RECORD_AUDIO) } } }, { Text(stringResource(R.string.video)) }) }
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 20.dp, 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (count > 0) stringResource(R.string.added_count, count) else "", Modifier.weight(1f), Color.White)
            val label = stringResource(if (video) (if (run == null) R.string.start_video else R.string.stop) else R.string.take_photo)
            Box(Modifier.size(76.dp).border(4.dp, Color.White, CircleShape).padding(8.dp).clip(if (run != null) RoundedCornerShape(14.dp) else CircleShape).background(if (video) Color(0xFFE5483D) else Color.White).clickable(!busy && lens.camera != null) { if (video) film() else shoot() }.semantics { contentDescription = label }, Alignment.Center) { if (busy) CircularProgressIndicator(Modifier.size(28.dp), Color.DarkGray) }
            Box(Modifier.weight(1f), Alignment.CenterEnd) { TextButton({ leave() }, enabled = !busy) { Text(stringResource(R.string.done), color = Color.White) } }
        }
    }
}

private fun AppContainer.toGallery(f: File, name: String) = runCatching {
    val r = app.contentResolver; val v = android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg"); put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Jarvis Note"); put(android.provider.MediaStore.Images.Media.IS_PENDING, 1) }
    val u = r.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!; r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; v.clear(); v.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0); r.update(u, v, null, null)
}

@Composable
private fun Scanner(noteId: String, use: CameraUse, back: () -> Unit) {
    val context = LocalContext.current; val res = LocalResources.current; val app = context.container; val scope = rememberCoroutineScope(); val snackbar = LocalSnackbar.current
    val pages = remember { mutableStateListOf<ScanPage>() }; var open by remember { mutableStateOf<Int?>(null) }
    var found by remember { mutableStateOf<Quad?>(null) }; var ratio by remember { mutableStateOf(0.75f) }; var auto by remember { mutableStateOf(true) }; var torch by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }
    val photo = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val worker = remember { Executors.newSingleThreadExecutor() }; DisposableEffect(Unit) { onDispose { worker.shutdown() } }
    val look = remember { ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().apply { setAnalyzer(worker) { i -> i.use {
        val b = Paper.turned(it.toBitmap(), it.imageInfo.rotationDegrees); val q = Paper.find(b); val r = b.width.toFloat() / b.height
        context.mainExecutor.execute { found = q; ratio = r } } } } }
    val lens = rememberLens(false, photo, look)

    fun shoot() = scope.launch { if (busy) return@launch; busy = true; val f = File(app.shots(), "${System.nanoTime()}.jpg")
        try { photo.shoot(context, f); val p = withContext(Dispatchers.Default) { val b = decode(f); ScanPage(b, Paper.find(b) ?: Quad.FULL, if (use.single) Look.COLOR else Look.ENHANCED) }; pages.add(p); if (use.single) open = pages.lastIndex } catch (e: Exception) { snackbar.showSnackbar(res.getString(R.string.camera_failed)) } finally { f.delete(); busy = false } }
    fun add(l: List<android.net.Uri>) = scope.launch { if (busy || l.isEmpty()) return@launch; busy = true
        try { for (u in l) { val f = File(app.shots(), "${System.nanoTime()}.jpg"); try { pages.add(withContext(Dispatchers.IO) { (context.contentResolver.openInputStream(u) ?: throw java.io.IOException("gone")).use { i -> f.outputStream().use { i.copyTo(it) } }; val b = decode(f); ScanPage(b, (if (use.single) null else Paper.find(b)) ?: Quad.FULL, if (use.single) Look.COLOR else Look.ENHANCED) }) } finally { f.delete() } }; if (use.single) open = pages.lastIndex }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(res.getString(R.string.picture_failed)) } finally { busy = false } }
    val one = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { add(listOfNotNull(it)) }; val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { add(it) }
    // Takes the picture by itself once the sheet has been still for a moment.
    val now by rememberUpdatedState(found)
    LaunchedEffect(auto, pages.size, open, busy, use) { if (!auto || use.single || open != null || busy) return@LaunchedEffect; if (pages.isNotEmpty()) delay(2200); var last: Quad? = null; var still = 0; while (true) { delay(200); val q = now; val l = last; still = if (q != null && l != null && q.far(l) < 0.025f && q.area > 0.2f) still + 1 else 0; last = q; if (still >= 6) { shoot(); break } } }

    fun save() = scope.launch { busy = true
        try {
            if (use == CameraUse.NOTE) {
                val b = withContext(Dispatchers.Default) { pages.last().result() }
                // Without the assistant, or if it cannot be reached, the phone reads the picture itself. The picture is kept
                // in any case, so nothing is lost if a word was read wrongly.
                var hint: Int? = R.string.picture_plain
                val smart = if (app.assistant.mayRead(noteId)) try { app.assistant.picture(noteId, b).also { hint = null } } catch (e: java.io.IOException) { hint = assistError(e); null } else null
                val (title, doc) = if (smart != null) Assistant.split(smart) else "" to Inbox.lines(app.ocr.text(b))
                if (title.isBlank() && doc.isBlank) hint = R.string.ocr_nothing
                val f = withContext(Dispatchers.Default) { File(app.shots(), "${System.nanoTime()}.jpg").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) } } }
                app.keep(noteId, f, res.getString(R.string.picture_name, stamp(context, System.currentTimeMillis())) + ".jpg", "image/jpeg", listOf(title, doc.plainText).filter { it.isNotBlank() }.joinToString("\n")) { e -> app.inbox.put(noteId, Inbox.Item(listOf(e), doc, title)) }
                hint?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() }
            } else
            if (use == CameraUse.TEXT) { val t = app.ocr.text(withContext(Dispatchers.Default) { pages.last().result() }); if (t.isBlank()) { snackbar.showSnackbar(res.getString(R.string.ocr_nothing)); return@launch }; app.inbox.put(noteId, Inbox.Item(doc = Inbox.lines(t))) }
            else { val f = withContext(Dispatchers.Default) { File(app.shots(), "${System.nanoTime()}.pdf").also { writePdf(pages, it) } }; val id = app.keep(noteId, f, res.getString(R.string.scan_name, stamp(context, System.currentTimeMillis())) + ".pdf", "application/pdf")
                // Makes the scan searchable. It goes on when this screen is closed.
                app.ocr.start(id) { } }
            back()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: CloudException) { snackbar.showSnackbar(res.getString(assistError(e))) } catch (e: Exception) { snackbar.showSnackbar(res.getString(if (e is LowStorageException) R.string.err_storage else R.string.scan_failed)) } catch (e: OutOfMemoryError) { snackbar.showSnackbar(res.getString(R.string.scan_failed)) } finally { busy = false } }

    val o = open
    if (o != null && o < pages.size) { PageEditor(pages[o], when (use) { CameraUse.TEXT -> R.string.extract_text; CameraUse.NOTE -> R.string.picture_make; else -> R.string.keep }, busy, { pages[o] = it }, { pages.removeAt(o); open = null }) { if (use.single) save() else open = null }; return }
    var quit by remember { mutableStateOf(false) }; fun leave() { if (pages.isEmpty()) back() else quit = true }; BackHandler { leave() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            BarButton(R.drawable.ic_close, R.string.close, tint = Color.White) { leave() }
            if (use == CameraUse.SCAN) FilterChip(auto, { auto = !auto }, { Text(stringResource(R.string.auto_capture), color = if (auto) MaterialTheme.colorScheme.onSecondaryContainer else Color.White) })
            BarButton(R.drawable.ic_flash, R.string.flash, tint = if (torch) Color(0xFFFFD54A) else Color.White) { torch = !torch; lens.camera?.cameraControl?.enableTorch(torch) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            AndroidView({ lens.preview }, Modifier.fillMaxSize())
            if (lens.failed) Body(stringResource(R.string.camera_failed), color = Color.White)
            else found?.let { q -> Canvas(Modifier.fillMaxSize()) { val w = minOf(size.width, size.height * ratio); val h = w / ratio; val x = (size.width - w) / 2; val y = (size.height - h) / 2; val p = Path().apply { for (i in 0..3) { val a = x + q.p[i * 2] * w; val b = y + q.p[i * 2 + 1] * h; if (i == 0) moveTo(a, b) else lineTo(a, b) }; close() }; drawPath(p, Color(0x44FFD54A)); drawPath(p, Color(0xFFFFD54A), style = Stroke(3.dp.toPx())) } }
            Text(stringResource(if (found == null) R.string.scan_search else R.string.scan_hold), Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(12.dp, 6.dp), Color.White, style = MaterialTheme.typography.labelLarge)
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        if (pages.isNotEmpty()) LazyRow(Modifier.height(92.dp).padding(vertical = 6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { itemsIndexed(pages) { i, p -> val b by produceState<Bitmap?>(null, p) { value = withContext(Dispatchers.Default) { p.result(260) } }; val n = stringResource(R.string.page_n, i + 1); Box(Modifier.size(62.dp, 80.dp).clip(RoundedCornerShape(6.dp)).background(Color.DarkGray).clickable { open = i }.semantics { contentDescription = n }) { b?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } } } }
        Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 20.dp, 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                BarButton(R.drawable.ic_image, R.string.choose_picture, tint = Color.White) { if (!busy) { app.lock.expectResult(); PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly).let { if (use.single) one.launch(it) else many.launch(it) } } }
                if (pages.isNotEmpty()) Text(stringResource(R.string.n_pages, pages.size), color = Color.White, maxLines = 1)
            }
            val label = stringResource(R.string.take_photo)
            Box(Modifier.size(76.dp).border(4.dp, Color.White, CircleShape).padding(8.dp).clip(CircleShape).background(Color.White).clickable(!busy && lens.camera != null) { shoot() }.semantics { contentDescription = label }, Alignment.Center) { if (busy) CircularProgressIndicator(Modifier.size(28.dp), Color.DarkGray) }
            Box(Modifier.weight(1f), Alignment.CenterEnd) { if (pages.isNotEmpty()) TextButton({ save() }, enabled = !busy) { Text(stringResource(R.string.save), color = Color.White) } }
        }
    }
    if (quit) ConfirmDialog(stringResource(R.string.discard_scan), stringResource(R.string.discard_scan_text), stringResource(R.string.discard), dismiss = { quit = false }) { back() }
}

private fun decode(f: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val s = 2600f / maxOf(i.size.width, i.size.height); if (s < 1) d.setTargetSize((i.size.width * s).toInt(), (i.size.height * s).toInt()) }

/** One page at a time in memory. A4 width, the height follows the sheet. */
internal fun writePdf(pages: List<ScanPage>, to: File) {
    val d = PdfDocument()
    try { pages.forEachIndexed { i, p -> val b = p.result(); val up = b.height >= b.width; val w = if (up) 595 else 842; val h = (w.toFloat() * b.height / b.width).toInt(); val g = d.startPage(PdfDocument.PageInfo.Builder(w, h, i + 1).create()); g.canvas.drawBitmap(b, null, android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)); d.finishPage(g) }; to.outputStream().use(d::writeTo) } finally { d.close() }
}

@Composable
internal fun PageEditor(p: ScanPage, action: Int, busy: Boolean, change: (ScanPage) -> Unit, retake: () -> Unit, done: () -> Unit) {
    var crop by remember(p.photo) { mutableStateOf(false) }; var q by remember(p.photo, crop) { mutableStateOf(p.quad) }
    BackHandler { if (crop) crop = false else done() }
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(20.dp), Alignment.Center) {
            if (crop) {
                val r = p.photo.width.toFloat() / p.photo.height; val w = minOf(constraints.maxWidth.toFloat(), constraints.maxHeight * r); val h = w / r; val x = (constraints.maxWidth - w) / 2; val y = (constraints.maxHeight - h) / 2
                Image(p.photo.asImageBitmap(), stringResource(R.string.corners_hint), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                var held by remember { mutableIntStateOf(-1) }
                Canvas(Modifier.fillMaxSize().pointerInput(x, y, w, h) {
                    detectDragGestures({ s -> held = (0..3).minBy { (Offset(x + q.p[it * 2] * w, y + q.p[it * 2 + 1] * h) - s).getDistance() } }, { held = -1 }, { held = -1 }) { c, d -> c.consume(); if (held >= 0) { val n = q.moved(held, q.p[held * 2] + d.x / w, q.p[held * 2 + 1] + d.y / h); if (n.valid) q = n } }
                }) {
                    val path = Path().apply { for (i in 0..3) { val a = x + q.p[i * 2] * w; val b = y + q.p[i * 2 + 1] * h; if (i == 0) moveTo(a, b) else lineTo(a, b) }; close() }
                    drawPath(path, Color(0xFFFFD54A), style = Stroke(2.5.dp.toPx())); for (i in 0..3) { val c = Offset(x + q.p[i * 2] * w, y + q.p[i * 2 + 1] * h); drawCircle(Color(0x66FFD54A), 16.dp.toPx(), c); drawCircle(Color(0xFFFFD54A), 5.dp.toPx(), c) }
                }
            } else { val b by produceState<Bitmap?>(null, p) { value = withContext(Dispatchers.Default) { p.result(1400) } }; b?.let { Image(it.asImageBitmap(), stringResource(R.string.page_preview), Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator() }
        }
        if (crop) Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween) { TextButton({ crop = false }) { Text(stringResource(R.string.cancel), color = Color.White) }; TextButton({ q = Quad.FULL }) { Text(stringResource(R.string.whole_picture), color = Color.White) }; TextButton({ change(p.with(quad = q)); crop = false }) { Text(stringResource(R.string.done), color = Color.White) } }
        else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) { for ((l, n) in listOf(Look.COLOR to R.string.look_color, Look.ENHANCED to R.string.look_enhanced, Look.GREY to R.string.look_grey, Look.BLACK_WHITE to R.string.look_bw)) FilterChip(p.look == l, { change(p.with(look = l)) }, { Text(stringResource(n), color = if (p.look == l) MaterialTheme.colorScheme.onSecondaryContainer else Color.White) }) }
            Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                TextButton(retake, enabled = !busy) { Text(stringResource(R.string.retake), color = Color.White) }
                BarButton(R.drawable.ic_crop, R.string.crop, tint = Color.White) { crop = true }; BarButton(R.drawable.ic_rotate, R.string.rotate, tint = Color.White) { change(p.with(turn = (p.turn + 90) % 360)) }
                if (busy) CircularProgressIndicator(Modifier.size(28.dp), Color.White) else TextButton(done) { Text(stringResource(action), color = Color.White) }
            }
        }
    }
}
