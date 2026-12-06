package com.leslie.tvhome

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Wi-Fi row icons in the Tizen style: four ascending signal bars, a padlock badge for secured
 * networks, and a leading check mark for the connected one. Drawn vectorially so it renders
 * identically in tests and mirrors under RTL.
 */
class WifiIcon(
    private val level: Int,        // 0..4 bars lit
    private val secured: Boolean,
    private val connected: Boolean,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var rtl = false

    override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean {
        rtl = layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
        return true
    }

    override fun isAutoMirrored() = true

    override fun draw(canvas: Canvas) {
        val b = bounds
        val h = b.height().toFloat()
        val pad = h * 0.06f
        var x = b.left + pad
        val white = Color.WHITE

        if (connected) {
            // Check mark, roughly a third of the width.
            val s = h * 0.34f
            val cy = b.top + h * 0.52f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = h * 0.075f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = white
            val p = Path()
            if (!rtl) {
                p.moveTo(x, cy); p.lineTo(x + s * 0.38f, cy + s * 0.38f); p.lineTo(x + s, cy - s * 0.42f)
            } else {
                p.moveTo(x + s, cy); p.lineTo(x + s * 0.62f, cy + s * 0.38f); p.lineTo(x, cy - s * 0.42f)
            }
            canvas.drawPath(p, paint)
            x += s + h * 0.22f
        }

        // Signal bars: four ascending bars inside the remaining width (leave room for the lock).
        val areaW = (b.right - pad) - x - if (secured) h * 0.34f else 0f
        val barW = areaW / 4 * 0.62f
        val step = areaW / 4
        val bottom = b.bottom - pad
        paint.style = Paint.Style.FILL
        for (i in 0 until 4) {
            val bh = h * 0.22f + h * 0.19f * i
            val bx = if (!rtl) x + i * step else x + areaW - (i + 1) * step + (step - barW)
            paint.color = if (i < level) white else Color.argb(70, 255, 255, 255)
            canvas.drawRoundRect(RectF(bx, bottom - bh, bx + barW, bottom), barW * 0.35f, barW * 0.35f, paint)
        }

        if (secured) {
            // Padlock: shackle arc + body, bottom-right of the icon.
            val lw = h * 0.30f
            val lh = h * 0.26f
            val lx = (b.right - pad) - lw
            val ly = bottom - lh
            paint.color = white
            canvas.drawRoundRect(RectF(lx, ly, lx + lw, ly + lh), lw * 0.18f, lw * 0.18f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = h * 0.055f
            val sh = RectF(lx + lw * 0.22f, ly - lh * 0.55f, lx + lw * 0.78f, ly + lh * 0.15f)
            canvas.drawArc(sh, 180f, 180f, false, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = -1
    override fun getIntrinsicHeight() = -1
}
