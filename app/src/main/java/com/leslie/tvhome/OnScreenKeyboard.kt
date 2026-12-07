package com.leslie.tvhome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import android.widget.EditText

/**
 * In-app on-screen keyboard for TV text entry (Wi-Fi passwords first). The system leanback IME
 * cannot be relied on: some TVs show none, and a priv-app install should not depend on Android
 * components the user may have removed. One focusable view, fully D-pad driven. Solid dark rounded
 * keys with an accent focus state, a number row on top, icon keys (shift, backspace, language
 * globe, show/hide eye) and an accent action key. Latin with shift, Arabic, and symbols pages.
 */
class OnScreenKeyboard(context: Context) : View(context) {

    private enum class Page { LATIN, LATIN_SHIFT, ARABIC, NUMBERS }

    /** [id] != null means a function key; otherwise [text] is typed. */
    private data class K(val label: String, val text: String? = label, val span: Float = 1f, val id: String? = null)

    var target: EditText? = null
    var onDone: (() -> Unit)? = null
    var onShowChanged: ((Boolean) -> Unit)? = null
    var showPassword = false
        private set

    /** Match the initial visibility state of the attached field. */
    fun syncShow(v: Boolean) { showPassword = v }

    private var page = Page.LATIN
    private var focusRow = 0
    private var focusCol = 0

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private val keyH get() = dp(37f)
    private val gap get() = dp(5f)

    private fun fn(label: String, id: String, span: Float) = K(label, null, span, id)

    private fun digits() = "1 2 3 4 5 6 7 8 9 0".split(" ").map { K(it) }

    private fun rows(): List<List<K>> = when (page) {
        Page.LATIN, Page.LATIN_SHIFT -> {
            val up = page == Page.LATIN_SHIFT
            fun l(s: String) = s.split(" ").map { K(if (up) it.uppercase() else it) }
            listOf(
                digits(),
                l("q w e r t y u i o p"),
                l("a s d f g h j k l"),
                listOf(fn("shift", "shift", 1.5f)) + l("z x c v b n m") + listOf(fn("back", "back", 1.5f)),
                bottomRow("123"),
            )
        }
        Page.ARABIC -> listOf(
            digits(),
            "ض ص ث ق ف غ ع ه خ ح ج".split(" ").map { K(it) },
            "ش س ي ب ل ا ت ن م ك ط".split(" ").map { K(it) },
            "ئ ء ؤ ر لا ى ة و ز ظ".split(" ").map { K(it) } + listOf(fn("back", "back", 1.5f)),
            bottomRow("ABC"),
        )
        Page.NUMBERS -> listOf(
            digits(),
            "- _ @ . # % & * ( )".split(" ").map { K(it) },
            "? ! : ; ' \" / \\ = +".split(" ").map { K(it) },
            listOf(fn("back", "back", 1.5f)) + "~ ^ < > [ ] { } |".split(" ").map { K(it) },
            bottomRow("ABC"),
        )
    }

    private fun bottomRow(pageKey: String) = listOf(
        fn(pageKey, if (pageKey == "123") "num" else "abc", 1.6f),
        fn("lang", "lang", 1.2f),
        K(I18n.text(R.string.kb_space), " ", 5f),
        fn("eye", "eye", 1.2f),
        fn(I18n.text(R.string.kb_done), "done", 2.2f),
    )

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val rects = ArrayList<RectF>()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (keyH * 5 + gap * 4).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        rects.clear()
        val rows = rows()
        val w = width.toFloat()
        // One unit width for every row: the tightest row decides, shorter rows are centred.
        val unit = rows.minOf { r -> (w - gap * (r.size - 1)) / r.sumOf { it.span.toDouble() }.toFloat() }
        val radius = dp(11f)
        var y = 0f
        for ((ri, row) in rows.withIndex()) {
            val rowW = unit * row.sumOf { it.span.toDouble() }.toFloat() + gap * (row.size - 1)
            var x = (w - rowW) / 2f
            for (ci in row.indices) {
                val k = row[ci]
                val kw = unit * k.span
                val r = RectF(x, y, x + kw, y + keyH)
                val focused = ri == focusRow && ci == focusCol && hasFocus()
                val action = k.id == "done"
                fill.color = when {
                    focused && action -> Color.rgb(112, 168, 255)
                    focused -> ACCENT
                    action -> ACCENT_DARK
                    k.id != null -> Color.rgb(38, 41, 48)
                    else -> Color.rgb(57, 61, 71)
                }
                canvas.drawRoundRect(r, radius, radius, fill)
                if (focused) {
                    ring.color = Color.WHITE; ring.strokeWidth = dp(2f)
                    val rr = RectF(r); rr.inset(dp(1f), dp(1f))
                    canvas.drawRoundRect(rr, radius, radius, ring)
                }
                drawKey(canvas, k, r)
                rects.add(r)
                x += kw + gap
            }
            y += keyH + gap
        }
    }

    private fun drawKey(c: Canvas, k: K, r: RectF) {
        val cx = r.centerX(); val cy = r.centerY()
        val s = dp(1f)
        line.strokeWidth = 2.2f * s
        line.style = Paint.Style.STROKE
        when (k.id) {
            "shift" -> {
                val on = page == Page.LATIN_SHIFT
                val p = Path().apply {
                    moveTo(cx, cy - 9 * s); lineTo(cx + 9 * s, cy + 1 * s); lineTo(cx + 4 * s, cy + 1 * s)
                    lineTo(cx + 4 * s, cy + 9 * s); lineTo(cx - 4 * s, cy + 9 * s); lineTo(cx - 4 * s, cy + 1 * s)
                    lineTo(cx - 9 * s, cy + 1 * s); close()
                }
                line.style = if (on) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                c.drawPath(p, line)
            }
            "back" -> {
                val p = Path().apply {
                    moveTo(cx - 12 * s, cy); lineTo(cx - 5 * s, cy - 8 * s); lineTo(cx + 12 * s, cy - 8 * s)
                    lineTo(cx + 12 * s, cy + 8 * s); lineTo(cx - 5 * s, cy + 8 * s); close()
                }
                c.drawPath(p, line)
                c.drawLine(cx - 1 * s, cy - 3.5f * s, cx + 6 * s, cy + 3.5f * s, line)
                c.drawLine(cx + 6 * s, cy - 3.5f * s, cx - 1 * s, cy + 3.5f * s, line)
            }
            "lang" -> {
                val rad = 9 * s
                c.drawCircle(cx, cy, rad, line)
                c.drawLine(cx - rad, cy, cx + rad, cy, line)
                c.drawOval(RectF(cx - rad * 0.45f, cy - rad, cx + rad * 0.45f, cy + rad), line)
            }
            "eye" -> {
                val p = Path().apply {
                    moveTo(cx - 12 * s, cy)
                    quadTo(cx, cy - 12 * s, cx + 12 * s, cy)
                    quadTo(cx, cy + 12 * s, cx - 12 * s, cy)
                }
                c.drawPath(p, line)
                c.drawCircle(cx, cy, 3.4f * s, line)
                if (!showPassword) c.drawLine(cx - 9 * s, cy + 9 * s, cx + 9 * s, cy - 9 * s, line)
            }
            else -> {
                val fnText = k.id != null
                ink.textSize = dp(if (fnText) 15f else 20f)
                ink.typeface = Fonts.inter(context, if (fnText) 600 else 500, if (fnText) 15f else 20f)
                ink.color = Color.WHITE
                val ty = cy - (ink.descent() + ink.ascent()) / 2
                c.drawText(k.label, cx, ty, ink)
            }
        }
    }

    private fun indexOf(row: Int, col: Int): Int {
        var i = 0
        val rows = rows()
        for (ri in rows.indices) {
            if (ri == row) return i + col.coerceIn(0, rows[ri].size - 1)
            i += rows[ri].size
        }
        return 0
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val rows = rows()
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (focusCol > 0) focusCol--; invalidate(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (focusCol < rows[focusRow].size - 1) focusCol++; invalidate(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (focusRow > 0) { focusRow--; focusCol = focusCol.coerceIn(0, rows[focusRow].size - 1); invalidate() }
                else { target?.requestFocus() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (focusRow < rows.size - 1) { focusRow++; focusCol = focusCol.coerceIn(0, rows[focusRow].size - 1); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            activate(rows()[focusRow][focusCol])
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun activate(k: K) {
        when (k.id) {
            null -> k.text?.let { insert(it) }
            "shift" -> { page = if (page == Page.LATIN) Page.LATIN_SHIFT else Page.LATIN; clampFocus() }
            "back" -> backspace()
            "num" -> { page = Page.NUMBERS; clampFocus() }
            "abc" -> { page = Page.LATIN; clampFocus() }
            "lang" -> { page = if (page == Page.ARABIC) Page.LATIN else Page.ARABIC; clampFocus() }
            "eye" -> toggleShow()
            "done" -> onDone?.invoke()
        }
        invalidate()
    }

    private fun clampFocus() {
        val rows = rows()
        focusRow = focusRow.coerceIn(0, rows.size - 1)
        focusCol = focusCol.coerceIn(0, rows[focusRow].size - 1)
    }

    private fun insert(s: String) {
        val t = target ?: return
        val st = t.selectionStart.coerceAtLeast(0)
        t.text.insert(st, s)
        if (page == Page.LATIN_SHIFT) { page = Page.LATIN; clampFocus() }
    }

    private fun backspace() {
        val t = target ?: return
        val st = t.selectionStart.coerceAtLeast(0)
        if (st > 0) t.text.delete(st - 1, st)
    }

    private fun toggleShow() {
        val t = target
        showPassword = !showPassword
        onShowChanged?.invoke(showPassword)
        if (t != null) {
            val sel = t.selectionStart
            t.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (showPassword) android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            t.setSelection(sel.coerceAtLeast(0))
        }
    }

    companion object {
        private val ACCENT = Color.rgb(61, 121, 235)
        private val ACCENT_DARK = Color.rgb(44, 99, 214)
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }
}
