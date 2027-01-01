package app.mynotes.ui.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mynotes.AppContainer
import app.mynotes.R
import app.mynotes.container
import app.mynotes.data.AttachmentItem
import app.mynotes.data.db.AttachmentEntity
import app.mynotes.domain.FileKind
import app.mynotes.domain.Markup
import app.mynotes.domain.clock
import app.mynotes.ui.common.BarButton
import app.mynotes.ui.common.EmptyState
import app.mynotes.ui.common.LocalSnackbar
import app.mynotes.ui.common.Page
import app.mynotes.ui.common.Thumbnails
import app.mynotes.ui.common.fileSize
import app.mynotes.ui.ink.InkRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class Opened(val item: AttachmentItem, val entity: AttachmentEntity, val layer: Markup?)

@Composable
fun ViewerScreen(id: String, back: () -> Unit, markup: (String) -> Unit = {}) {
    val context = LocalContext.current; val c = context.container
    // Drawing on a file and coming back shows the new state.
    var visit by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { visit++; onPauseOrDispose { } }
    val opened by produceState<Result<Opened>?>(null, id, visit) {
        value = withContext(Dispatchers.IO) { runCatching { val e = c.notes.attachmentEntity(id)!!; Opened(c.notes.attachmentsNow(e.noteId).first { it.id == id }, e, c.notes.layersOf(e).firstOrNull()?.let { c.notes.markup(it) }) } }
    }
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val res = LocalResources.current
    val o = opened?.getOrNull()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(o?.item?.mime ?: "application/octet-stream")) { uri ->
        if (uri != null && o != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { c.app.contentResolver.openOutputStream(uri, "wt")!!.use { out -> c.exports.write(o.entity, out) } }.isSuccess }
            snackbar.showSnackbar(res.getString(if (ok) R.string.copy_saved else R.string.err_general))
        }
    }
    Page(o?.item?.name.orEmpty(), back, {
        if (o != null) Row {
            if (o.item.isPdf || o.item.isImage) BarButton(R.drawable.ic_pen, R.string.markup) { markup(id) }
            BarButton(R.drawable.ic_share, R.string.share) { scope.launch { runCatching { c.exports.shareFile(context, o.item) }.onFailure { snackbar.showSnackbar(res.getString(R.string.export_failed)) } } }
            BarButton(R.drawable.ic_download, R.string.save_copy) { c.lock.expectResult(); save.launch(o.item.name) }
        }
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).clipToBounds(), Alignment.Center) {
            when {
                opened == null -> CircularProgressIndicator()
                o == null -> EmptyState(R.drawable.ic_file, stringResource(R.string.open_failed))
                o.item.isPdf -> PdfPages(c, o.entity, o.layer)
                o.item.isImage -> Picture(c, o)
                o.item.kind == FileKind.VIDEO -> VideoView(c, o.entity)
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(R.drawable.ic_file, o.item.name, fileSize(o.item.size) + "\n" + stringResource(R.string.open_elsewhere_hint))
                    Button({ scope.launch { runCatching { c.exports.shareFile(context, o.item, view = true) }.onFailure { snackbar.showSnackbar(res.getString(R.string.no_app_for_file)) } } }) { Text(stringResource(R.string.open_elsewhere)) }
                }
            }
        }
    }
}

/** Plays from an open descriptor, so a private video is never written to the disk in the clear. */
@Composable
private fun VideoView(c: AppContainer, a: AttachmentEntity) {
    val player = remember(a.id) { MediaPlayer() }
    var ready by remember(a.id) { mutableStateOf(false) }; var failed by remember(a.id) { mutableStateOf(false) }; var playing by remember(a.id) { mutableStateOf(false) }
    var ratio by remember(a.id) { mutableFloatStateOf(16f / 9) }; var at by remember(a.id) { mutableLongStateOf(0L) }; var length by remember(a.id) { mutableLongStateOf(0L) }
    LaunchedEffect(a.id) {
        c.player.pause()
        try { withContext(Dispatchers.IO) { c.files.openSeekable(a).use { player.setDataSource(it.fileDescriptor) }; player.prepare() }
            length = player.duration.toLong(); if (player.videoHeight > 0) ratio = player.videoWidth.toFloat() / player.videoHeight; ready = true
            player.setOnCompletionListener { playing = false; at = length }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }
    DisposableEffect(a.id) { onDispose { player.release() } }
    LifecycleResumeEffect(a.id) { onPauseOrDispose { if (playing) { runCatching { player.pause() }; playing = false } } }
    LaunchedEffect(playing) { while (playing) { at = runCatching { player.currentPosition.toLong() }.getOrDefault(at); delay(120) } }
    if (failed) { EmptyState(R.drawable.ic_video, stringResource(R.string.open_failed)); return }
    fun toggle() { if (!ready) return; if (playing) player.pause() else player.start(); playing = !playing }
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f, false).aspectRatio(ratio).background(Color.Black).clickable { toggle() }, Alignment.Center) {
            AndroidView({ x -> SurfaceView(x).apply { holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) { runCatching { player.setDisplay(h) } }
                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, i: Int) {}
                override fun surfaceDestroyed(h: SurfaceHolder) { runCatching { player.setDisplay(null) } }
            }) } }, Modifier.fillMaxSize())
            if (!ready) CircularProgressIndicator()
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) R.string.pause else R.string.play, ready) { toggle() }
            val label = stringResource(R.string.position)
            Slider(if (length > 0) at.toFloat() / length else 0f, { at = (it * length).toLong(); runCatching { player.seekTo(at, MediaPlayer.SEEK_CLOSEST) } }, Modifier.weight(1f).semantics { contentDescription = label }, enabled = ready)
            Text("${clock(at)} / ${clock(length)}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Pinch to zoom and drag. One finger keeps scrolling the content below while not zoomed in. */
@Composable
private fun Zoomable(content: @Composable () -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (zoom > 1f) { zoom = 1f; pan = Offset.Zero } else { zoom = 2.5f; pan = Offset((size.width / 2f - it.x) * 1.5f, (size.height / 2f - it.y) * 1.5f) } }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val e = awaitPointerEvent()
                        if (e.changes.size > 1 || zoom > 1f) {
                            val z = (zoom * e.calculateZoom()).coerceIn(1f, 6f)
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val focus = e.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) center else it } - center
                            val p = (pan - focus) * (z / zoom) + focus + e.calculatePan()
                            val mx = size.width * (z - 1) / 2; val my = size.height * (z - 1) / 2
                            pan = Offset(p.x.coerceIn(-mx, mx), p.y.coerceIn(-my, my)); zoom = z
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
        Alignment.Center,
    ) { content() }
}

@Composable
private fun Picture(c: AppContainer, o: Opened) {
    val b by produceState<Result<Bitmap>?>(null, o) { value = withContext(Dispatchers.IO) { runCatching { InkRenderer.over(c.thumbnails.image(o.entity, 2800), o.layer?.pages?.get(0)) } } }
    val r = b
    when {
        r == null -> CircularProgressIndicator()
        r.isFailure -> EmptyState(R.drawable.ic_image, stringResource(R.string.open_failed))
        else -> Zoomable { Image(r.getOrThrow().asImageBitmap(), o.item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

/** Android's PDF renderer allows one open page at a time, hence the lock. */
private class Pdf(val renderer: PdfRenderer) {
    private val lock = Mutex()
    private var closed = false
    val ratios: List<Float> = List(renderer.pageCount) { i -> renderer.openPage(i).use { it.width.toFloat() / it.height.coerceAtLeast(1) } }
    suspend fun page(i: Int, width: Int): Bitmap? = lock.withLock { if (closed) null else withContext(Dispatchers.IO) { renderer.openPage(i).use { Thumbnails.render(it, width) } } }
    suspend fun close() = lock.withLock { if (!closed) { closed = true; renderer.close() } }
}

@Composable
private fun PdfPages(c: AppContainer, a: AttachmentEntity, layer: Markup?) {
    val pdf by produceState<Result<Pdf>?>(null, a.id) { value = withContext(Dispatchers.IO) { runCatching { Pdf(PdfRenderer(c.files.openSeekable(a))) } } }
    val p = pdf?.getOrNull()
    DisposableEffect(p) { onDispose { if (p != null) c.scope.launch { p.close() } } }
    if (pdf == null) { CircularProgressIndicator(); return }
    if (p == null) { EmptyState(R.drawable.ic_pdf, stringResource(R.string.open_failed)); return }
    val list = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Render sharper than the screen so that zooming in stays readable, within reason for memory.
        val px = (constraints.maxWidth * 1.6f).toInt().coerceAtMost(2000)
        Zoomable {
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(p.ratios.size) { i ->
                    val b by produceState<Bitmap?>(null, i, px, layer) { value = runCatching { p.page(i, px)?.let { InkRenderer.over(it, layer?.pages?.get(i)) } }.getOrNull() }
                    Box(Modifier.fillMaxWidth().aspectRatio(p.ratios[i].coerceIn(0.1f, 10f)).background(Color.White)) { b?.let { Image(it.asImageBitmap(), stringResource(R.string.page_of, i + 1, p.ratios.size), Modifier.fillMaxSize()) } }
                }
            }
        }
        val current by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
        Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f)) {
            Text(stringResource(R.string.page_of, current, p.ratios.size), Modifier.padding(14.dp, 6.dp), MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.labelMedium)
        }
    }
}
