package com.leslie.tvhome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** tvOS-style activity indicator: twelve rounded spokes, a bright head and a fading tail turning once a second. */
class TvSpinner(context: Context) : View(context) {
    var color: Int = Color.WHITE
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        val head = ((SystemClock.uptimeMillis() % 1000L) / 1000f * 12f).toInt()
        paint.strokeWidth = s * 0.085f
        for (i in 0 until 12) {
            val pos = ((head - i) % 12 + 12) % 12
            val a = (255 * (1f - pos / 12f * 0.86f)).toInt()
            paint.color = Color.argb(a * Color.alpha(color) / 255, Color.red(color), Color.green(color), Color.blue(color))
            val ang = Math.toRadians(i * 30.0 - 90.0)
            val r0 = s * 0.28f; val r1 = s * 0.48f
            c.drawLine(cx + (cos(ang) * r0).toFloat(), cy + (sin(ang) * r0).toFloat(),
                cx + (cos(ang) * r1).toFloat(), cy + (sin(ang) * r1).toFloat(), paint)
        }
        if (isShown) postInvalidateOnAnimation()
    }
}
