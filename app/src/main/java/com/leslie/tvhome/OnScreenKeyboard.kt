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

    private val keyH get() = dp(34f)
    private val gap get() = dp(6f)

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
                bottomRow("!#1", "English (US)"),
            )
        }
        Page.ARABIC -> listOf(
            digits(),
            "ض ص ث ق ف غ ع ه خ ح ج".split(" ").map { K(it) },
            "ش س ي ب ل ا ت ن م ك ط".split(" ").map { K(it) },
            "ئ ء ؤ ر لا ى ة و ز ظ".split(" ").map { K(it) } + listOf(fn("back", "back", 1.5f)),
            bottomRow("!#1", "العربية"),
        )
        Page.NUMBERS -> listOf(
            digits(),
            "+ × ÷ = / _ < > [ ]".split(" ").map { K(it) },
            "! @ # $ % ^ & * ( )".split(" ").map { K(it) },
            "- ' \" : ; , ? ~ |".split(" ").map { K(it) } + listOf(fn("back", "back", 1.5f)),
            bottomRow("ABC", "English (US)"),
        )
    }

    /** Samsung bottom row: symbols key, comma, space with the language name, period, enter. */
    private fun bottomRow(pageKey: String, langName: String) = listOf(
        fn(if (pageKey == "ABC") "ABC" else "123", if (pageKey == "ABC") "abc" else "num", 1.5f),
        fn("lang", "lang", 1.3f),
        K(I18n.text(R.string.kb_space), " ", 5.4f),
        fn("eye", "eye", 1.3f),
        fn(I18n.text(R.string.kb_done), "done", 2.0f),
    )

    fun showArabic() { page = Page.ARABIC; clampFocus(); invalidate() }

    private val dark: Boolean get() = forceDark
        ?: ((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private val barH get() = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (pad * 2 + keyH * 5 + gap * 4).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    private val pad get() = dp(8f)

    /** tvOS style: frosted translucent keys, the focused key turns white, grows and lifts. */
    override fun onDraw(canvas: Canvas) {
        val d = dark
        val keyC = if (d) Color.argb(46, 255, 255, 255) else Color.argb(34, 20, 24, 40)
        val fnC = if (d) Color.argb(28, 255, 255, 255) else Color.argb(24, 20, 24, 40)
        val inkC = if (d) Color.WHITE else Color.rgb(24, 26, 32)
        val w = width.toFloat()
        val radius = dp(12f)
        val rows = rows()
        val inner = w - pad * 2
        val unit = rows.minOf { r -> (inner - gap * (r.size - 1)) / r.sumOf { it.span.toDouble() }.toFloat() }
        var y = pad + barH
        var focusRect: RectF? = null
        var focusKey: K? = null
        for ((ri, row) in rows.withIndex()) {
            val rowW = unit * row.sumOf { it.span.toDouble() }.toFloat() + gap * (row.size - 1)
            var x = (w - rowW) / 2f
            for (ci in row.indices) {
                val k = row[ci]
                val kw = unit * k.span
                val r = RectF(x, y, x + kw, y + keyH)
                if (ri == focusRow && ci == focusCol && hasFocus()) { focusRect = r; focusKey = k }
                else {
                    fill.color = if (k.id != null && k.id != "done") fnC else keyC
                    canvas.drawRoundRect(r, radius, radius, fill)
                    drawKey(canvas, k, r, inkC)
                }
                x += kw + gap
            }
            y += keyH + gap
        }
        val fr = focusRect
        val fk = focusKey
        if (fr != null && fk != null) {
            val g = RectF(fr); g.inset(-dp(5f), -dp(3.5f))
            fill.color = Color.WHITE
            fill.setShadowLayer(dp(14f), 0f, dp(6f), Color.argb(110, 0, 0, 0))
            canvas.drawRoundRect(g, radius + dp(3f), radius + dp(3f), fill)
            fill.clearShadowLayer()
            drawKey(canvas, fk, g, Color.rgb(20, 22, 28))
        }
    }

    private fun drawKey(c: Canvas, k: K, r: RectF, col: Int) {
        val cx = r.centerX(); val cy = r.centerY()
        val s = dp(1f)
        line.color = col
        line.strokeWidth = 1.9f * s
        line.style = Paint.Style.STROKE
        when (k.id) {
            "shift" -> {
                val on = page == Page.LATIN_SHIFT
                val p = Path().apply {
                    moveTo(cx, cy - 8 * s); lineTo(cx + 8 * s, cy + 1 * s); lineTo(cx + 3.5f * s, cy + 1 * s)
                    lineTo(cx + 3.5f * s, cy + 8 * s); lineTo(cx - 3.5f * s, cy + 8 * s); lineTo(cx - 3.5f * s, cy + 1 * s)
                    lineTo(cx - 8 * s, cy + 1 * s); close()
                }
                line.style = if (on) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                c.drawPath(p, line)
            }
            "back" -> {
                val p = Path().apply {
                    moveTo(cx - 11 * s, cy); lineTo(cx - 5 * s, cy - 7 * s); lineTo(cx + 10 * s, cy - 7 * s)
                    lineTo(cx + 10 * s, cy + 7 * s); lineTo(cx - 5 * s, cy + 7 * s); close()
                }
                c.drawPath(p, line)
                c.drawLine(cx - 1 * s, cy - 3 * s, cx + 5 * s, cy + 3 * s, line)
                c.drawLine(cx + 5 * s, cy - 3 * s, cx - 1 * s, cy + 3 * s, line)
            }
            "lang" -> {
                val rad = 8 * s
                c.drawCircle(cx, cy, rad, line)
                c.drawLine(cx - rad, cy, cx + rad, cy, line)
                c.drawOval(RectF(cx - rad * 0.45f, cy - rad, cx + rad * 0.45f, cy + rad), line)
            }
            "eye" -> {
                // User-supplied SVG Repo vectors bundled as drawables; tinted to the key colour.
                val d = androidx.core.content.ContextCompat.getDrawable(context, if (showPassword) R.drawable.ic_kb_eye else R.drawable.ic_kb_eye_off)?.mutate()
                if (d != null) {
                    val h = (13 * s).toInt()
                    d.setTint(col)
                    d.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                    d.draw(c)
                }
            }
            else -> {
                val fnText = k.id != null
                val sp = if (k.span > 3f) 16f else if (fnText) 15f else 22f
                ink.textSize = dp(sp)
                ink.typeface = Fonts.inter(context, if (fnText) 600 else 500, sp)
                ink.color = col
                val ty = cy - (ink.descent() + ink.ascent()) / 2
                c.drawText(k.label, cx, ty, ink)
            }
        }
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
        var forceDark: Boolean? = null
        private val FOCUS = Color.rgb(61, 128, 245)
        private val ACCENT_DARK = Color.rgb(44, 99, 214)
    }

    init {
        isFocusable = true
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        isFocusableInTouchMode = true
    }
}
