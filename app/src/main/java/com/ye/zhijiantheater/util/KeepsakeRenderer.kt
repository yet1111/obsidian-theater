package com.ye.zhijiantheater.util

import kotlinx.coroutines.CancellationException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.ye.zhijiantheater.data.model.VolumeColophonCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Standalone Canvas artwork. The caller owns (and must recycle) the returned bitmap. */
import java.io.File
import okio.source
import okio.buffer

object KeepsakeRenderer {
    private const val WIDTH = 1080
    private const val MARGIN = 84f
    private const val CONTENT_WIDTH = 912
    private const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
    private val obsidian = Color.rgb(21, 17, 14)
    private val ivory = Color.rgb(242, 233, 221)
    private val amber = Color.rgb(255, 208, 140)
    private val muted = Color.rgb(176, 157, 132)
    private val goldLine = Color.argb(85, 255, 201, 130)

    suspend fun renderQuotePostcard(
        okHttpClient: OkHttpClient,
        novelTitle: String,
        heroineName: String,
        storyDate: String,
        speaker: String,
        quoteText: String,
        artworkUrl: String? = null,
        localArtworkFile: File? = null,
    ): Bitmap = render(okHttpClient, artworkUrl, localArtworkFile) { artwork ->
        val quoteTop = if (artwork == null) 230f else 760f
        var lineLimit = if (artwork == null) 15 else 7
        val excerpt = shorten(quoteText.ifBlank { "此刻，值得珍藏。" }, 260)
        var quote = layout(excerpt, 41f, ivory, lineLimit)
        while (quoteTop + quote.height > 1140f && lineLimit > 1) {
            lineLimit--
            quote = layout(excerpt, 41f, ivory, lineLimit)
        }
        val byline = layout("${shorten(speaker.ifBlank { heroineName }, 60)} · 《${shorten(novelTitle, 80)}》", 28f, amber, 2)
        val date = layout(shorten(storyDate, 100), 24f, muted, 2, width = 530)
        val footerTop = 1180f
        val height = WIDTH * 4 / 3
        drawBitmap(height) { canvas ->
            drawText(canvas, "THEATER / A MOMENT TO KEEP", MARGIN, 121f, 21f, muted)
            if (artwork != null) drawArtwork(canvas, artwork, 158f)
            drawText(canvas, "“", MARGIN - 5f, quoteTop - 13f, 125f, amber)
            drawLayout(canvas, quote, MARGIN, quoteTop)
            divider(canvas, footerTop)
            drawLayout(canvas, byline, MARGIN, footerTop + 28f)
            drawLayout(canvas, date, MARGIN, footerTop + 42f + byline.height)
            drawText(canvas, "指尖剧场 · 珍藏", WIDTH - MARGIN, height - 83f, 24f, amber, right = true)
        }
    }

    suspend fun renderVolumeColophon(
        okHttpClient: OkHttpClient,
        card: VolumeColophonCard,
        artworkUrl: String? = null,
        localArtworkFile: File? = null,
    ): Bitmap = render(okHttpClient, artworkUrl, localArtworkFile) { artwork ->
        val title = layout(shorten(card.volumeTitle.ifBlank { "故事，暂落于此" }, 100), 55f, ivory, 2)
        val metadata = layout(listOf(shorten(card.storyDate, 100), shorten(card.stageLabel, 100),
            card.archiveVersion?.let { "v$it" }.orEmpty(), "${card.turns} 轮")
            .filter(String::isNotBlank).joinToString(" · "), 25f, muted, 2)
        val content = listOf(
            "「本卷摘句」" to card.highlightQuote,
            "「剧情停点」" to card.summary,
            "「卷尾留白」" to card.closingExcerpt,
        ).filter { it.second.isNotBlank() }.map { (heading, body) ->
            SectionText(heading, shorten(body, if (heading == "「本卷摘句」") 260 else 600),
                if (heading == "「本卷摘句」") 43f else 38f,
                if (heading == "「本卷摘句」") amber else ivory)
        }
        val footer = layout("《${shorten(card.novelTitle, 80)}》 · 指尖剧场", 27f, amber, 2)
        val bodyTop = 154f + title.height + 24f + metadata.height + 52f + if (artwork == null) 0f else 620f
        val bodyBudget = 2400f - bodyTop - footer.height - 164f
        val lineLimits = IntArray(content.size) { 16 }
        fun measure(index: Int): Section {
            val item = content[index]
            return Section(item.heading, layout(item.text, item.size, item.color, lineLimits[index]))
        }
        val sections = content.indices.map(::measure).toMutableList()
        fun measuredBodyHeight() = sections.sumOf { it.body.height + 100 }
        // Reflow and ellipsize the longest section; never squeeze the type vertically.
        while (measuredBodyHeight() > bodyBudget) {
            val longest = sections.indices.filter { lineLimits[it] > 1 }
                .maxByOrNull { sections[it].body.height } ?: break
            lineLimits[longest]--
            sections[longest] = measure(longest)
        }
        val height = (bodyTop + measuredBodyHeight() + footer.height + 164).roundToInt().coerceIn(1400, 2400)
        drawBitmap(height) { canvas ->
            drawText(canvas, "封卷纪念页", MARGIN, 111f, 26f, amber)
            drawLayout(canvas, title, MARGIN, 154f)
            val metadataTop = 178f + title.height
            drawLayout(canvas, metadata, MARGIN, metadataTop)
            if (artwork != null) drawArtwork(canvas, artwork, metadataTop + metadata.height + 38f)
            var y = bodyTop
            for (section in sections) {
                drawText(canvas, section.heading, MARGIN, y + 28f, 26f, amber)
                drawLayout(canvas, section.body, MARGIN, y + 51f)
                y += section.body.height + 100f
            }
            val footerTop = height - footer.height - 105f
            divider(canvas, footerTop - 30f)
            drawLayout(canvas, footer, MARGIN, footerTop)
        }
    }

    private data class SectionText(val heading: String, val text: String, val size: Float, val color: Int)
    private data class Section(val heading: String, val body: StaticLayout)

    /** Assign inside each dispatcher so cancellation at the return boundary cannot leak bitmaps. */
    private suspend fun render(client: OkHttpClient, url: String?, localFile: File?, draw: (Bitmap?) -> Bitmap): Bitmap {
        var artwork: Bitmap? = null
        var result: Bitmap? = null
        try {
            withContext(Dispatchers.IO) { artwork = fetchArtwork(client, url, localFile) }
            withContext(Dispatchers.Default) {
                currentCoroutineContext().ensureActive()
                result = draw(artwork)
            }
            return requireNotNull(result).also { result = null }
        } finally {
            artwork?.recycle()
            result?.recycle()
        }
    }

    /** Image failure never prevents an offline keepsake; compressed bytes and decoded pixels are bounded. */
    private fun decodeBoundedBytes(bytes: ByteArray): Bitmap? {
        if (bytes.size > MAX_IMAGE_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 2160 || bounds.outHeight / sample > 2160) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    }

    private fun fetchArtwork(client: OkHttpClient, url: String?, localFile: File?): Bitmap? {
        fun read(source: okio.BufferedSource) =
            if (source.request(MAX_IMAGE_BYTES + 1)) null else decodeBoundedBytes(source.readByteArray())
        return try {
            if (localFile?.isFile == true) localFile.source().buffer().use(::read)
            else if (url.isNullOrBlank()) null
            else client.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                    response.body?.takeIf { response.isSuccessful && it.contentLength() <= MAX_IMAGE_BYTES }?.let { read(it.source()) }
                }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (err: Exception) {
            TheaterLog.w("KeepsakeRenderer", "decode_image_failed", err)
            null
        } catch (oom: OutOfMemoryError) {
            TheaterLog.w("KeepsakeRenderer", "decode_oom", oom)
            null
        }
    }

    private fun shorten(raw: String, max: Int): String {
        val clean = raw.trim()
        if (clean.length <= max) return clean
        var prefix = clean.take(max - 1).trimEnd()
        if (prefix.lastOrNull()?.isHighSurrogate() == true) prefix = prefix.dropLast(1)
        return "$prefix…"
    }

    private fun paint(size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create("serif", Typeface.NORMAL)
    }

    private fun layout(text: String, size: Float, color: Int, lines: Int, width: Int = CONTENT_WIDTH): StaticLayout {
        val bounded = shorten(text, 2400)
        return StaticLayout.Builder.obtain(bounded, 0, bounded.length, paint(size, color), width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.55f)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun drawBitmap(height: Int, draw: (Canvas) -> Unit): Bitmap {
        require(height in 960..2800)
        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        var owned: Bitmap? = bitmap
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(obsidian)
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(WIDTH * 0.48f, height * 0.28f, height * 0.8f,
                    Color.rgb(36, 27, 20), obsidian, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, WIDTH.toFloat(), height.toFloat(), glow)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = goldLine
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            canvas.drawRect(36f, 36f, WIDTH - 36f, height - 36f, border)
            draw(canvas)
            owned = null
            return bitmap
        } finally {
            owned?.recycle()
        }
    }

    private fun drawArtwork(canvas: Canvas, bitmap: Bitmap, top: Float) {
        val width = CONTENT_WIDTH.toFloat()
        val height = width * 10f / 16f
        val sourceAspect = bitmap.width.toFloat() / bitmap.height
        val targetAspect = width / height
        val crop = if (sourceAspect > targetAspect) {
            val cropWidth = (bitmap.height * targetAspect).roundToInt().coerceIn(1, bitmap.width)
            val left = (bitmap.width - cropWidth) / 2
            Rect(left, 0, left + cropWidth, bitmap.height)
        } else {
            val cropHeight = (bitmap.width / targetAspect).roundToInt().coerceIn(1, bitmap.height)
            val y = (bitmap.height - cropHeight) / 2
            Rect(0, y, bitmap.width, y + cropHeight)
        }
        val frame = RectF(MARGIN, top, MARGIN + width, top + height)
        canvas.drawBitmap(bitmap, crop, frame, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        val fade = Paint().apply {
            shader = LinearGradient(0f, top + height * 0.57f, 0f, top + height,
                Color.TRANSPARENT, obsidian, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(frame, fade)
        canvas.drawRect(frame, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = goldLine
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        })
    }

    private fun drawLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        val checkpoint = canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, right: Boolean = false) {
        canvas.drawText(text, x, y, paint(size, color).apply { if (right) textAlign = Paint.Align.RIGHT })
    }

    private fun divider(canvas: Canvas, y: Float) {
        canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = goldLine
            strokeWidth = 1.5f
        })
    }
}
