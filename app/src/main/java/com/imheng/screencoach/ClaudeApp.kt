package com.imheng.screencoach

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.io.File

/** The official Claude app, which answers with the user's own Claude plan. This app never uses a paid service. */
object ClaudeApp {
    const val PLAY_STORE = "https://play.google.com/store/apps/details?id=com.anthropic.claude"

    /** Changed only by the on-device test. */
    @Volatile internal var packageName = "com.anthropic.claude"

    fun acceptsPictures(context: Context) = sendIntent().resolveActivity(context.packageManager) != null

    fun open(context: Context, picture: Uri, text: String) = context.startActivity(
        sendIntent()
            .putExtra(Intent.EXTRA_STREAM, picture)
            .putExtra(Intent.EXTRA_TEXT, text)
            .apply { clipData = ClipData.newRawUri(null, picture) }
            // Makes each question a new one for Android, which otherwise may only bring the last one to the front.
            .setIdentifier(picture.toString())
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /**
     * A new session in the Claude app with this message ready to send. Claude goes on there while the user is in another
     * app, and talks to them through [Link].
     */
    fun call(context: Context, message: String) {
        val model = BuildConfig.MODEL.let { if (it.isEmpty()) "" else "&model=$it" }
        val session = "code/new?q=${Uri.encode(message)}$model"
        val links = listOf("https://claude.ai/$session", "claude://$session").map { Intent(Intent.ACTION_VIEW, it.toUri()) }
        val inApp = links.map { Intent(it).setPackage(packageName) }.firstOrNull { it.resolveActivity(context.packageManager) != null }
        // An older Claude app may not know these links. The website does the same.
        context.startActivity((inApp ?: links.first()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun sendIntent() = Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(packageName)

    /**
     * Saves the picture where only the receiving app may read it. The question is also written under the picture,
     * in case the Claude app takes over only the picture and not the text.
     */
    fun save(context: Context, screen: Bitmap, text: String): Uri {
        val file = File(folder(context).apply { mkdirs() }, "screen-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { withCaption(screen, text).compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /** Old pictures are removed at the next start, when the Claude app has long read them. */
    fun forgetPictures(context: Context) {
        folder(context).deleteRecursively()
    }

    private fun folder(context: Context) = File(context.cacheDir, "pictures")

    private fun withCaption(screen: Bitmap, text: String): Bitmap {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
        }
        val margin = 20
        val caption = StaticLayout.Builder.obtain(text, 0, text.length, paint, screen.width - 2 * margin).build()
        val result = createBitmap(screen.width, screen.height + caption.height + 2 * margin)
        Canvas(result).apply {
            drawColor(Color.BLACK)
            drawBitmap(screen, 0f, 0f, null)
            translate(margin.toFloat(), (screen.height + margin).toFloat())
            caption.draw(this)
        }
        return result
    }
}
