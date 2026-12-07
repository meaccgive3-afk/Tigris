package com.leslie.tvhome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import org.json.JSONArray
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.sin

/**
 * Heritage screensaver: real photographs of Saudi Arabia (openly licensed, from Wikimedia Commons;
 * sources and licences are recorded in assets/heritage/credits.json and HERITAGE_CREDITS.md and
 * the credit is shown on each slide) with a short Arabic phrase over each one. Every photo
 * moves slowly (Ken Burns) from the moment it starts fading in until it has fully faded out, and
 * slides dissolve into one another with a long, eased cross-fade: the outgoing picture stays
 * underneath at full strength, so there is never a dip to black or a hard cut.
 */
class HeritageSaver(ctx: Context) : Saver {
    private val v = HeritageView(ctx)
    override val view: View get() = v
    override fun start() = v.start()
    override fun stop() = v.stop()
    override fun skip(dir: Int): Boolean { v.jump(dir); return true }
}

class HeritageView(ctx: Context) : View(ctx) {
    private val prefs = Prefs(ctx)
    /** Test hook: a manual clock in milliseconds. */
    var timeSource: () -> Long = { SystemClock.uptimeMillis() }
    var slideMillis: Long = prefs.frameSeconds.coerceIn(8, 120) * 1000L
    /** Cross-dissolve length; kept below half the slide so a photo always has quiet time. */
    private val fadeMillis get() = minOf(3500L, slideMillis * 45 / 100)

    private class Item(val file: String, val phrase: Int, val credit: String, val art: Boolean = false)

    private val items: List<Item> = run {
        val phrases = mapOf(
            "h1" to R.string.heritage_pride, "h2" to R.string.heritage_diriyah, "h3" to R.string.heritage_hegra,
            "h4" to R.string.heritage_beauty, "h5" to R.string.heritage_subhan, "h6" to R.string.heritage_mashallah,
            "h9" to R.string.heritage_heritage)
        val arr = runCatching { JSONArray(ctx.assets.open("heritage/credits.json").bufferedReader().use { it.readText() }) }.getOrNull()
        val all = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val o = arr!!.getJSONObject(i)
            val f = o.getString("file")
            val art = o.optString("kind") == "art"
            val phrase = if (art) 0 else (phrases[f.removeSuffix(".jpg")] ?: return@mapNotNull null)
            Item(f, phrase, (if (art) "Artwork: " else "Photo: ") + o.optString("author").substringBefore(" from ") + " · " + o.optString("license") + " · Wikimedia Commons", art)
        }
        // Finished calligraphy artwork is mixed in between the photos.
        val photos = all.filter { !it.art }; val arts = all.filter { it.art }
        val mixed = ArrayList<Item>()
        var ai = 0
        photos.forEachIndexed { i, ph -> mixed.add(ph); if (i % 2 == 0 && ai < arts.size) mixed.add(arts[ai++]) }
        while (ai < arts.size) mixed.add(arts[ai++])
        mixed
    }

    private var origin = timeSource()
    private var shift = 0
    private var running = false
    private val cache = HashMap<Int, Bitmap>()
    private val blurred = HashMap<Int, Bitmap>()
    private val pending = HashSet<Int>()
    private val io = Executors.newSingleThreadExecutor()
    private val matrix = Matrix()
    private val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val credit = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private var scrim: LinearGradient? = null
    private var vignette: RadialGradient? = null

    fun slideCount() = items.size
    fun start() { running = true; origin = timeSource(); preload(0); preload(1); invalidate() }
    fun stop() { running = false; io.shutdownNow(); cache.clear(); blurred.clear() }
    fun jump(dir: Int) { shift += dir; origin = timeSource(); invalidate() }

    private fun bitmap(i: Int): Bitmap? {
        cache[i]?.let { return it }
        // First use, or a skip: decode now (about 40 ms for a 1920 px JPEG), then prefetch the next.
        return decode(i)?.also { cache[i] = it }
    }

    private fun decode(i: Int): Bitmap? = runCatching {
        context.assets.open("heritage/" + items[i].file).use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    private fun preload(i: Int) {
        if (items.isEmpty() || io.isShutdown) return
        val k = Math.floorMod(i, items.size)
        if (cache.containsKey(k) || !pending.add(k)) return
        runCatching { io.execute { decode(k)?.let { b -> post { pending.remove(k); cache[k] = b; while (cache.size > 3) cache.remove(cache.keys.first { it != k }) } } } }
    }

    private fun d() = resources.displayMetrics.density
    private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * t * (t * (t * 6 - 15) + 10) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Color.BLACK)
        if (w <= 0f || items.isEmpty()) return
        val P = slideMillis; val X = fadeMillis
        val now = timeSource() - origin
        val k = Math.floorMod((now / P).toInt() + shift, items.size)
        val u = now % P
        val next = Math.floorMod(k + 1, items.size)
        // Burn-in drift of the whole picture, a few pixels.
        val dx = (sin(now / 9000.0) * 6 * d()).toFloat(); val dy = (cos(now / 11000.0) * 4 * d()).toFloat()
        c.save(); c.translate(dx, dy)
        // Outgoing/current slide: its motion began when its own fade-in began, X ms before u = 0.
        val progressK = (u + X).toFloat() / (P + X)
        bitmap(k)?.let { drawPhoto(c, it, w, h, progressK, k) }
        val fadeStart = P - X
        var f = 0f
        if (u > fadeStart) {
            f = smooth((u - fadeStart).toFloat() / X)
            bitmap(next)?.let { b ->
                val sc = c.saveLayerAlpha(-dx, -dy, w - dx, h - dy, (255 * f).toInt())
                drawPhoto(c, b, w, h, (u - fadeStart).toFloat() / (P + X), next)
                c.restoreToCount(sc)
            }
        }
        c.restore()
        val artW = (if (items[k].art) 1f - f else 0f) + (if (items[next].art) f else 0f)
        shade(c, w, h, 1f - artW.coerceIn(0f, 1f))
        // Titles fade in a beat after their photo and out before it leaves.
        val inK = smooth(((u + X) / 1000f - 1.2f) / 1.6f)
        label(c, k, w, h, inK * (1f - smooth(f * 2.2f)))
        if (u > fadeStart) label(c, next, w, h, smooth(((u - fadeStart) / 1000f - 1.2f) / 1.6f) * smooth((f - 0.35f) * 1.6f))
        if (u > P - 2500) preload(k + 2)
        if (u > P / 2) preload(k + 1)
        if (running) postInvalidateOnAnimation()
    }

    /** Cover-fits the picture, zooms 1.05 to 1.17 and pans across its own slack over [progress] 0..1. */
    private fun drawPhoto(c: Canvas, b: Bitmap, w: Float, h: Float, progress: Float, index: Int) {
        if (items[index].art && Math.abs(b.width.toFloat() / b.height / (w / h) - 1f) > 0.03f) { drawArt(c, b, w, h, progress, index); return }
        val base = maxOf(w / b.width, h / b.height)
        val zoomIn = index % 2 == 0
        val t = progress.coerceIn(0f, 1f)
        val z = if (zoomIn) 1.05f + 0.12f * t else 1.17f - 0.12f * t
        val s = base * z
        val sw = b.width * s; val sh = b.height * s
        val dirX = if (index % 3 == 0) 1f else -1f
        val slackX = (sw - w) / 2f; val slackY = (sh - h) / 2f
        val px = (t - 0.5f) * 2f * slackX * 0.6f * dirX
        val py = (0.5f - t) * 2f * slackY * (if (index % 2 == 0) 0.5f else -0.5f)
        matrix.reset()
        matrix.postScale(s, s)
        matrix.postTranslate((w - sw) / 2f + px, (h - sh) / 2f + py)
        c.drawBitmap(b, matrix, photo)
    }

    /** Finished artwork is shown whole (never cropped) over a soft, dimmed blow-up of itself. */
    private fun drawArt(c: Canvas, b: Bitmap, w: Float, h: Float, progress: Float, index: Int) {
        val t = progress.coerceIn(0f, 1f)
        val small = blurred.getOrPut(index) { Bitmap.createScaledBitmap(b, 24, maxOf(1, 24 * b.height / b.width), true) }
        val cover = maxOf(w / small.width, h / small.height) * 1.1f
        matrix.reset(); matrix.postScale(cover, cover)
        matrix.postTranslate((w - small.width * cover) / 2f, (h - small.height * cover) / 2f)
        c.drawBitmap(small, matrix, photo)
        p.style = Paint.Style.FILL; p.color = Color.argb(110, 0, 0, 0); c.drawRect(0f, 0f, w, h, p)
        val fit = minOf(w * 0.94f / b.width, h * 0.90f / b.height)
        val z = if (index % 2 == 0) 1f + 0.06f * t else 1.06f - 0.06f * t
        val s = fit * z
        matrix.reset(); matrix.postScale(s, s)
        matrix.postTranslate((w - b.width * s) / 2f, (h - b.height * s) / 2f - h * 0.015f)
        c.drawBitmap(b, matrix, photo)
    }

    private fun shade(c: Canvas, w: Float, h: Float, amount: Float) {
        if (amount <= 0.01f) return
        if (scrim == null) {
            scrim = LinearGradient(0f, h * 0.45f, 0f, h, Color.TRANSPARENT, Color.argb(190, 0, 0, 0), Shader.TileMode.CLAMP)
            vignette = RadialGradient(w / 2, h / 2, w * 0.75f, Color.TRANSPARENT, Color.argb(110, 0, 0, 0), Shader.TileMode.CLAMP)
        }
        p.style = Paint.Style.FILL
        p.alpha = (255 * amount).toInt(); p.shader = vignette; c.drawRect(0f, 0f, w, h, p)
        p.shader = scrim; c.drawRect(0f, h * 0.45f, w, h, p); p.shader = null; p.alpha = 255
    }

    private fun label(c: Canvas, i: Int, w: Float, h: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        val it = items[i]
        val a = (255 * alpha).toInt()
        if (it.art) { credit.typeface = Fonts.inter(context, 400, 14f); credit.textSize = h * 0.0185f; credit.color = Color.argb((200 * alpha).toInt(), 255, 255, 255); credit.setShadowLayer(4f, 0f, 1f, Color.argb((200 * alpha).toInt(), 0, 0, 0)); c.drawText(it.credit, w / 2, h - h * 0.02f, credit); credit.clearShadowLayer(); return }
        val size = h * 0.105f
        txt.typeface = Fonts.inter(context, 700, 32f)
        txt.textSize = size
        val y = h * 0.86f + (1f - alpha) * h * 0.012f
        txt.setShadowLayer(size * 0.18f, 0f, size * 0.03f, Color.argb((150 * alpha).toInt(), 0, 0, 0))
        txt.color = Color.argb(a, 255, 246, 222)
        c.drawText(context.getString(it.phrase), w / 2, y, txt)
        txt.clearShadowLayer()
        line.color = Color.argb((210 * alpha).toInt(), 226, 188, 100); line.strokeWidth = 2f * d()
        val ry = y - size * 1.0f; val half = w * 0.07f
        c.drawLine(w / 2 - half, ry, w / 2 - 12 * d(), ry, line)
        c.drawLine(w / 2 + 12 * d(), ry, w / 2 + half, ry, line)
        path.reset(); path.moveTo(w / 2, ry - 6 * d()); path.lineTo(w / 2 + 6 * d(), ry); path.lineTo(w / 2, ry + 6 * d()); path.lineTo(w / 2 - 6 * d(), ry); path.close()
        p.style = Paint.Style.FILL; p.color = Color.argb((230 * alpha).toInt(), 226, 188, 100); c.drawPath(path, p)
        credit.typeface = Fonts.inter(context, 400, 14f); credit.textSize = h * 0.0185f
        credit.color = Color.argb((190 * alpha).toInt(), 255, 255, 255)
        c.drawText(it.credit, w / 2, h - h * 0.028f, credit)
    }
}
