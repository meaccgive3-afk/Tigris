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
        val checkW = if (connected) h * 0.62f else 0f
        val fanW = h * 1.0f
        val lockW = if (secured) h * 0.5f else 0f
        val total = checkW + fanW + lockW
        var x = if (rtl) b.right - total else b.left.toFloat()
        // Slot order start -> end: check, fan, lock. Under RTL the whole strip is right-aligned
        // and the order is reversed so the check sits at the start (right) side.
        val slots = if (rtl) listOf('L', 'F', 'C') else listOf('C', 'F', 'L')
        for (sl in slots) {
            when (sl) {
                'C' -> if (connected) { drawCheck(canvas, x, b.top.toFloat(), checkW, h); x += checkW }
                'F' -> { drawFan(canvas, x, b.top.toFloat(), fanW, h); x += fanW }
                'L' -> if (secured) { drawLock(canvas, x, b.top.toFloat(), lockW, h); x += lockW }
            }
        }
    }

    private fun drawCheck(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        paint.style = Paint.Style.STROKE; paint.strokeWidth = h * 0.09f
        paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND; paint.color = Color.WHITE
        val p = Path()
        val l = x + w * 0.10f; val r = x + w * 0.80f
        val cy = y + h * 0.52f
        p.moveTo(l, cy); p.lineTo(l + (r - l) * 0.36f, cy + h * 0.17f); p.lineTo(r, cy - h * 0.20f)
        c.drawPath(p, paint)
    }

    private fun drawFan(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val cx = x + w / 2
        val cy = y + h * 0.86f
        val arcs = (level.coerceIn(1, 4) - 1)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        c.drawCircle(cx, cy, h * 0.075f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = h * 0.085f; paint.strokeCap = Paint.Cap.ROUND
        for (i in 1..3) {
            val r = h * (0.20f + 0.20f * i)
            paint.color = if (i <= arcs) Color.WHITE else Color.argb(80, 255, 255, 255)
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 225f, 90f, false, paint)
        }
    }

    private fun drawLock(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val lw = w * 0.62f; val lh = h * 0.30f
        val lx = x + (w - lw) / 2 + w * 0.05f
        val ly = y + h * 0.80f - lh
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        c.drawRoundRect(RectF(lx, ly, lx + lw, ly + lh), lw * 0.2f, lw * 0.2f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = h * 0.07f
        c.drawArc(RectF(lx + lw * 0.2f, ly - lh * 0.75f, lx + lw * 0.8f, ly + lh * 0.2f), 180f, 180f, false, paint)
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
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = s * 0.075f
        canvas.drawCircle(cx, cy, s * 0.17f, paint)
        canvas.drawCircle(cx, cy, s * 0.07f, paint)
        paint.strokeWidth = s * 0.10f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val c = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
            canvas.drawLine(cx + c * s * 0.27f, cy + sn * s * 0.27f, cx + c * s * 0.34f, cy + sn * s * 0.34f, paint)
        }
        paint.strokeWidth = s * 0.075f
        canvas.drawCircle(cx, cy, s * 0.27f, paint)
    }
}
