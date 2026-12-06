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
        val checkW = if (connected) h * 0.70f else 0f
        val fanW = h
        val total = checkW + fanW
        // Strip is start-aligned: left under LTR, right under RTL. The check sits at the start side.
        var x = if (rtl) b.right - total else b.left.toFloat()
        val top = b.top.toFloat()
        val order = if (rtl) listOf('F', 'C') else listOf('C', 'F')
        for (sl in order) {
            if (sl == 'C') { if (connected) drawCheck(canvas, x, top, checkW, h); x += checkW }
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
            // Outlined padlock badge at the end-bottom corner, clear of the arcs.
            val bw = h * 0.30f; val bh = h * 0.22f; val st = h * 0.065f
            val bottom = cy + 2.3f * sw
            val lx = if (rtl) cx - 3.1f * sw - bw else cx + 3.1f * sw
            val ly = bottom - bh
            paint.color = Color.WHITE; paint.strokeWidth = st; paint.strokeCap = Paint.Cap.ROUND
            c.drawRoundRect(RectF(lx + st / 2, ly + st / 2, lx + bw - st / 2, bottom - st / 2), bw * 0.22f, bw * 0.22f, paint)
            val sx0 = lx + bw * 0.28f; val sx1 = lx + bw * 0.72f
            c.drawArc(RectF(sx0, ly - bh * 0.62f, sx1, ly + bh * 0.2f), 180f, 180f, false, paint)
        }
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
