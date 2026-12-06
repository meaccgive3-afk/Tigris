package com.leslie.tvhome

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View

/**
 * Wi-Fi row icon: the classic fan (dot plus three arcs) with 4 levels (dot only, 1, 2, 3 arcs
 * lit, the rest dimmed), a padlock for secured networks and a check mark for the connected one.
 * Slots run start to end; under RTL the slot order mirrors, the shapes themselves do not.
 */
class WifiIcon(
    private val level: Int,        // 1..4 (dot only .. all arcs); 0 is treated as 1
    private val secured: Boolean,
    private val connected: Boolean,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var rtl = false

    override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean {
        rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        return true
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val h = b.height().toFloat()
        val checkW = 0f  // connected state is shown by text and accent colour, no check mark
        val fanW = h
        val total = checkW + fanW
        // Strip is start-aligned: left under LTR, right under RTL. The check sits at the start side.
        var x = if (rtl) b.right - total else b.left.toFloat()
        val top = b.top.toFloat()
        val order = if (rtl) listOf('F', 'C') else listOf('C', 'F')
        for (sl in order) {
            if (sl == 'C') { if (connected && checkW > 0f) drawCheck(canvas, x, top, checkW, h); x += checkW }
            else { drawFan(canvas, x, top, fanW, h); x += fanW }
        }
    }

    private fun drawCheck(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = h * 0.09f
        paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND; paint.color = Color.WHITE
        val p = Path()
        val l = x + w * 0.10f; val r = x + w * 0.80f
        val cy = y + h * 0.50f
        p.moveTo(l, cy); p.lineTo(l + (r - l) * 0.36f, cy + h * 0.15f); p.lineTo(r, cy - h * 0.17f)
        c.drawPath(p, paint)
    }

    /**
     * Fan: filled dot plus three concentric 90 degree arcs centred upward. One stroke width, round
     * caps, even spacing (radii 2.6w, 4.4w, 6.2w, dot radius 0.9w). Optically centred in the slot;
     * the lock is a small badge at the end-bottom corner of the same slot.
     */
    private fun drawFan(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        // Standard Wi-Fi glyph: arcs share one centre at the dot, 90 degrees each, radii 2.8w/4.9w/7.0w.
        val sw = minOf(0.88f * w / 9.8f, 0.80f * h / 8.0f)
        val r3 = 6.7f * sw
        val dotR = 0.8f * sw
        val glyphH = r3 + sw / 2 + dotR
        val glyphW = 2 * r3 * 0.7071f + sw
        val cx = x + w / 2
        val cy = y + (h - glyphH) / 2 + r3 + sw / 2
        val lit = level.coerceIn(1, 4) - 1
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        c.drawCircle(cx, cy, dotR, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = sw; paint.strokeCap = Paint.Cap.ROUND
        for (i in 1..3) {
            val r = (0.7f + 2.0f * i) * sw
            paint.color = if (i <= lit) Color.WHITE else Color.argb(77, 255, 255, 255)
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 225f, 90f, false, paint)
        }
        if (secured) {
            // Padlock badge (user-supplied SVG Repo outline padlock, per-icon licence not verified, 24 unit box, stroke 2), bottom-end corner, clear of the arcs.
            val u = h * 0.36f / 20f
            val gw = 18f * u
            val bottom = cy + 1.9f * sw
            val gx = if (rtl) cx - 2.2f * sw - gw else cx + 2.2f * sw
            val gy = bottom - 20f * u
            val m = android.graphics.Matrix().apply { postScale(u, u); postTranslate(gx - 3f * u, gy - 2f * u) }
            val lp = Path(LOCK_PATH); lp.transform(m)
            paint.color = Color.WHITE; paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * u * 1.0f; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
            c.drawPath(lp, paint)
        }
    }

    private companion object {
        val LOCK_PATH: Path = androidx.core.graphics.PathParser.createPathFromPathData(
            "M7 10.0288C7.47142 10 8.05259 10 8.8 10H15.2C15.9474 10 16.5286 10 17 10.0288M7 10.0288C6.41168 10.0647 5.99429 10.1455 5.63803 10.327C5.07354 10.6146 4.6146 11.0735 4.32698 11.638C4 12.2798 4 13.1198 4 14.8V16.2C4 17.8802 4 18.7202 4.32698 19.362C4.6146 19.9265 5.07354 20.3854 5.63803 20.673C6.27976 21 7.11984 21 8.8 21H15.2C16.8802 21 17.7202 21 18.362 20.673C18.9265 20.3854 19.3854 19.9265 19.673 19.362C20 18.7202 20 17.8802 20 16.2V14.8C20 13.1198 20 12.2798 19.673 11.638C19.3854 11.0735 18.9265 10.6146 18.362 10.327C18.0057 10.1455 17.5883 10.0647 17 10.0288M7 10.0288V8C7 5.23858 9.23858 3 12 3C14.7614 3 17 5.23858 17 8V10.0288")
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = -1
    override fun getIntrinsicHeight() = -1
}

/** Gear button: ring, hub and eight teeth, drawn so it needs no vector asset. Gets a round highlight on focus. */
class GearView(context: android.content.Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.TRANSPARENT) }
    init {
        background = ring
        setOnFocusChangeListener { _, on -> ring.setColor(if (on) Color.argb(235, 255, 255, 255) else Color.TRANSPARENT); invalidate() }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = minOf(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        paint.color = if (isFocused) Color.argb(235, 0, 0, 0) else Color.argb(235, 255, 255, 255)
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = s * 0.045f
        val path = Path()
        val teeth = 8
        val ro = s * 0.37f; val ri = s * 0.29f
        for (k in 0 until teeth) {
            val base = Math.toRadians(k * 360.0 / teeth)
            val w = Math.toRadians(360.0 / teeth)
            val pts = listOf(base - w * 0.30 to ri, base - w * 0.17 to ro, base + w * 0.17 to ro, base + w * 0.30 to ri)
            for ((n, pt) in pts.withIndex()) {
                val x = cx + (Math.cos(pt.first) * pt.second).toFloat(); val y = cy + (Math.sin(pt.first) * pt.second).toFloat()
                if (k == 0 && n == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
        path.close()
        canvas.drawPath(path, paint)
        canvas.drawCircle(cx, cy, s * 0.11f, paint)
    }
}
