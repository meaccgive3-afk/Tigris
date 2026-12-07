package com.leslie.tvhome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Decorative idle slides: Saudi, Islamic, heritage and nature scenes drawn entirely in code
 * (original artwork, no images, no official emblems or logos, nothing to download). Each slide
 * has slow motion of its own, slides cross-fade, and the whole picture drifts a few pixels so
 * an OLED panel never holds a still image. The slide time comes from the Prefs frame length.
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
    private var origin = timeSource()
    private var shift = 0
    private var running = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()

    private class Slide(val phrase: Int, val draw: (HeritageView, Canvas, Float, Float, Float) -> Unit)

    private val slides = listOf(
        Slide(R.string.heritage_pride) { s, c, w, h, t -> s.sceneDunesGreen(c, w, h, t) },
        Slide(R.string.heritage_alhamdulillah) { s, c, w, h, t -> s.sceneGeometry(c, w, h, t) },
        Slide(R.string.heritage_subhan) { s, c, w, h, t -> s.sceneDusk(c, w, h, t) },
        Slide(R.string.heritage_homeland) { s, c, w, h, t -> s.sceneOasis(c, w, h, t) },
        Slide(R.string.heritage_mashallah) { s, c, w, h, t -> s.sceneMountains(c, w, h, t) },
    )

    fun slideCount() = slides.size
    fun start() { running = true; origin = timeSource(); invalidate() }
    fun stop() { running = false }
    fun jump(dir: Int) { shift += dir; origin = timeSource() - (slideMillis * 0); invalidate() }

    private val frame = Runnable { invalidate() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        val now = timeSource() - origin
        val idx = Math.floorMod((now / slideMillis).toInt() + shift, slides.size)
        val local = (now % slideMillis) / 1000f
        val fade = 1.6f
        // Slow breathing drift of the whole picture (burn-in protection).
        val dx = (sin(now / 9000.0) * 10 * resources.displayMetrics.density).toFloat()
        val dy = (cos(now / 11000.0) * 6 * resources.displayMetrics.density).toFloat()
        c.drawColor(Color.BLACK)
        c.save(); c.translate(dx, dy)
        if (local < fade) {
            val prev = Math.floorMod(idx - 1, slides.size)
            drawSlide(c, prev, w, h, slideMillis / 1000f + local)
            val sc = c.saveLayerAlpha(-dx, -dy, w - dx, h - dy, (255 * (local / fade)).toInt())
            drawSlide(c, idx, w, h, local)
            c.restoreToCount(sc)
        } else drawSlide(c, idx, w, h, local)
        c.restore()
        if (running) { removeCallbacks(frame); postDelayed(frame, 33) }
    }

    /** Draws slide [i] with its title; [t] is seconds since it began (drives the motion). */
    fun drawSlide(c: Canvas, i: Int, w: Float, h: Float, t: Float) {
        val s = slides[i]
        s.draw(this, c, w, h, t)
        title(c, I18n.text(s.phrase), w, h, t)
    }

    private fun d() = resources.displayMetrics.density

    private fun title(c: Canvas, text: String, w: Float, h: Float, t: Float) {
        val a = (t / 1.8f).coerceIn(0f, 1f)
        val size = h * 0.15f * (0.94f + 0.06f * a)
        txt.typeface = Fonts.inter(context, 700, 32f)
        txt.textSize = size
        val y = h * 0.47f + (sin(t * 0.6f) * h * 0.006f)
        txt.setShadowLayer(size * 0.25f, 0f, size * 0.04f, Color.argb((120 * a).toInt(), 0, 0, 0))
        txt.color = Color.argb((255 * a).toInt(), 252, 240, 205)
        c.drawText(text, w / 2, y, txt)
        txt.clearShadowLayer()
        // Thin gold rule with a small diamond under the phrase.
        line.color = Color.argb((200 * a).toInt(), 222, 184, 96); line.strokeWidth = 2f * d()
        val ry = y + size * 0.28f; val half = w * 0.12f * a
        c.drawLine(w / 2 - half, ry, w / 2 - 14 * d(), ry, line)
        c.drawLine(w / 2 + 14 * d(), ry, w / 2 + half, ry, line)
        path.reset(); path.moveTo(w / 2, ry - 7 * d()); path.lineTo(w / 2 + 7 * d(), ry); path.lineTo(w / 2, ry + 7 * d()); path.lineTo(w / 2 - 7 * d(), ry); path.close()
        p.style = Paint.Style.FILL; p.color = Color.argb((230 * a).toInt(), 222, 184, 96); c.drawPath(path, p)
    }

    private fun gradient(c: Canvas, w: Float, h: Float, top: Int, bottom: Int) {
        p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        c.drawRect(-60f, -60f, w + 60f, h + 60f, p); p.shader = null
    }

    private fun stars(c: Canvas, w: Float, h: Float, t: Float, n: Int, seed: Int, maxY: Float) {
        val r = Random(seed); p.style = Paint.Style.FILL
        repeat(n) {
            val x = r.nextFloat() * w; val y = r.nextFloat() * h * maxY
            val tw = 0.5f + 0.5f * sin(t * (0.8f + r.nextFloat() * 1.6f) + r.nextFloat() * 6f)
            p.color = Color.argb((60 + 170 * tw).toInt(), 255, 248, 225)
            c.drawCircle(x, y, (1f + r.nextFloat() * 1.8f) * d() * (0.7f + 0.5f * tw), p)
        }
    }

    /** A rolling dune ridge: layered sine curves that drift sideways at [speed] px per second. */
    private fun dune(c: Canvas, w: Float, h: Float, t: Float, base: Float, amp: Float, wave: Float, speed: Float, color: Int, seed: Float) {
        path.reset(); path.moveTo(-10f, h + 10f)
        var x = -10f
        while (x <= w + 20f) {
            val y = base + amp * sin((x + t * speed) / wave * 2 * PI + seed).toFloat() + amp * 0.35f * sin((x + t * speed) / (wave * 0.43f) * 2 * PI + seed * 2).toFloat()
            path.lineTo(x, y); x += 16f
        }
        path.lineTo(w + 20f, h + 10f); path.close()
        p.style = Paint.Style.FILL; p.color = color; c.drawPath(path, p)
    }

    private fun palm(c: Canvas, x: Float, ground: Float, hgt: Float, sway: Float, color: Int) {
        val topX = x + sway * hgt * 0.05f; val topY = ground - hgt
        line.color = color; line.strokeWidth = hgt * 0.035f
        path.reset(); path.moveTo(x, ground); path.quadTo(x + hgt * 0.06f + sway * hgt * 0.02f, ground - hgt * 0.5f, topX, topY)
        c.drawPath(path, line)
        line.strokeWidth = hgt * 0.022f
        for (k in 0 until 9) {
            val a = PI * (0.08 + 0.84 * k / 8.0) + sway * 0.04
            val len = hgt * (0.34f + 0.06f * (k % 2))
            val ex = topX + (cos(a) * len).toFloat(); val ey = topY - (sin(a) * len * 0.55f).toFloat() + len * 0.38f
            path.reset(); path.moveTo(topX, topY)
            path.quadTo(topX + (cos(a) * len * 0.55f).toFloat(), topY - (sin(a) * len * 0.9f).toFloat(), ex, ey)
            c.drawPath(path, line)
        }
    }

    /** Najdi-style row of triangles, as used on the painted doors and walls of the region. */
    private fun triBand(c: Canvas, w: Float, y: Float, size: Float, down: Boolean, color: Int) {
        p.style = Paint.Style.FILL; p.color = color
        var x = 0f
        while (x < w + size) {
            path.reset()
            if (down) { path.moveTo(x, y); path.lineTo(x + size, y); path.lineTo(x + size / 2, y + size) }
            else { path.moveTo(x, y); path.lineTo(x + size, y); path.lineTo(x + size / 2, y - size) }
            path.close(); c.drawPath(path, p); x += size
        }
    }

    private fun sceneDunesGreen(c: Canvas, w: Float, h: Float, t: Float) {
        gradient(c, w, h, Color.rgb(8, 82, 52), Color.rgb(4, 38, 26))
        p.shader = RadialGradient(w / 2, h * 0.45f, w * 0.55f, Color.argb(90, 255, 230, 150), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        stars(c, w, h, t, 60, 7, 0.5f)
        dune(c, w, h, t, h * 0.80f, h * 0.035f, w * 0.9f, 14f, Color.argb(255, 176, 140, 70), 1f)
        dune(c, w, h, t, h * 0.86f, h * 0.03f, w * 0.7f, 22f, Color.argb(255, 140, 108, 52), 3f)
        dune(c, w, h, t, h * 0.93f, h * 0.025f, w * 0.5f, 34f, Color.argb(255, 96, 72, 36), 5f)
        palm(c, w * 0.12f, h * 0.9f, h * 0.38f, sin(t * 0.7f), Color.rgb(12, 28, 18))
        palm(c, w * 0.88f, h * 0.9f, h * 0.30f, sin(t * 0.7f + 1f), Color.rgb(12, 28, 18))
        triBand(c, w, 0f, h * 0.035f, true, Color.argb(210, 222, 184, 96))
        triBand(c, w, h, h * 0.035f, false, Color.argb(210, 222, 184, 96))
    }

    /** Eight-pointed star lattice, slowly turning: the classic Islamic geometric tiling. */
    private fun sceneGeometry(c: Canvas, w: Float, h: Float, t: Float) {
        gradient(c, w, h, Color.rgb(8, 44, 70), Color.rgb(4, 22, 40))
        line.strokeWidth = 1.6f * d()
        val cell = h * 0.22f
        val ang = t * 2.2f
        var gy = -cell
        while (gy < h + cell) {
            var gx = -cell
            while (gx < w + cell) {
                val cx = gx + cell / 2; val cy = gy + cell / 2
                val far = (kotlin.math.abs(cx - w / 2) / w + kotlin.math.abs(cy - h / 2) / h)
                line.color = Color.argb((120 - 90 * far).toInt().coerceIn(18, 120), 222, 184, 96)
                c.save(); c.translate(cx, cy); c.rotate(ang)
                for (k in 0 until 2) {
                    c.rotate(45f * k)
                    c.drawRect(-cell * 0.30f, -cell * 0.30f, cell * 0.30f, cell * 0.30f, line)
                }
                c.restore()
                gx += cell
            }
            gy += cell
        }
        p.shader = RadialGradient(w / 2, h * 0.45f, w * 0.5f, Color.argb(190, 4, 22, 40), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
    }

    private fun sceneDusk(c: Canvas, w: Float, h: Float, t: Float) {
        gradient(c, w, h, Color.rgb(34, 20, 70), Color.rgb(226, 120, 66))
        stars(c, w, h, t, 90, 11, 0.45f)
        // Crescent moon that rises very slowly.
        val mx = w * 0.78f; val my = h * 0.22f - t * 1.5f; val r = h * 0.075f
        p.style = Paint.Style.FILL; p.color = Color.argb(60, 255, 240, 200); c.drawCircle(mx, my, r * 1.8f, p)
        p.color = Color.rgb(255, 240, 205); c.drawCircle(mx, my, r, p)
        p.color = Color.rgb(54, 30, 84); c.drawCircle(mx + r * 0.42f, my - r * 0.12f, r * 0.92f, p)
        dune(c, w, h, t, h * 0.74f, h * 0.04f, w * 1.0f, 10f, Color.rgb(140, 62, 56), 0.5f)
        dune(c, w, h, t, h * 0.82f, h * 0.035f, w * 0.8f, 18f, Color.rgb(92, 38, 52), 2f)
        dune(c, w, h, t, h * 0.92f, h * 0.03f, w * 0.6f, 30f, Color.rgb(44, 20, 44), 4f)
    }

    private fun sceneOasis(c: Canvas, w: Float, h: Float, t: Float) {
        val rise = (t / 40f).coerceIn(0f, 1f)
        gradient(c, w, h, Color.rgb(24, 70, 96), Color.rgb(250, 190, 110))
        p.shader = RadialGradient(w / 2, h * (0.78f - 0.1f * rise), h * 0.45f, Color.argb(210, 255, 236, 170), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p); p.shader = null
        p.style = Paint.Style.FILL; p.color = Color.rgb(255, 238, 180); c.drawCircle(w / 2, h * (0.80f - 0.1f * rise), h * 0.06f, p)
        dune(c, w, h, t, h * 0.82f, h * 0.02f, w * 1.2f, 6f, Color.rgb(112, 130, 66), 1f)
        for (i in 0 until 9) palm(c, w * (0.08f + 0.105f * i), h * 0.9f, h * (0.2f + 0.12f * ((i * 5) % 4) / 3f), sin(t * 0.8f + i), Color.rgb(8, 30, 22))
        dune(c, w, h, t, h * 0.92f, h * 0.012f, w * 0.7f, 12f, Color.rgb(8, 30, 22), 3f)
    }

    private fun sceneMountains(c: Canvas, w: Float, h: Float, t: Float) {
        gradient(c, w, h, Color.rgb(120, 176, 190), Color.rgb(230, 236, 214))
        val layers = listOf(Color.rgb(116, 150, 140), Color.rgb(78, 122, 100), Color.rgb(44, 88, 66), Color.rgb(22, 56, 42))
        for ((i, col) in layers.withIndex()) {
            dune(c, w, h, t, h * (0.58f + 0.1f * i), h * (0.07f + 0.015f * i), w * (1.3f - 0.2f * i), 4f + 7f * i, col, i * 1.7f)
            // Drifting mist band between ridges.
            p.shader = LinearGradient(0f, h * (0.60f + 0.1f * i), 0f, h * (0.72f + 0.1f * i), Color.argb(70, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            p.style = Paint.Style.FILL; c.drawRect(((t * (6 + 4 * i)) % w) - w, h * (0.60f + 0.1f * i), ((t * (6 + 4 * i)) % w) + w, h * (0.74f + 0.1f * i), p); p.shader = null
        }
        // Terrace dots (fields) near the front.
        p.color = Color.argb(150, 222, 184, 96)
        val r = Random(5)
        repeat(40) { c.drawCircle(r.nextFloat() * w, h * (0.86f + 0.12f * r.nextFloat()), 2.2f * d(), p) }
    }
}
