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

    private val keyH get() = dp(31f)
    private val gap get() = dp(4f)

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
        fn(pageKey, if (pageKey == "ABC") "abc" else "num", 1.5f),
        fn("lang", "lang", 1.1f),
        K(",", ",", 1f),
        K(langName, " ", 4.6f),
        K(".", ".", 1f),
        fn("eye", "eye", 1.1f),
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

    private val barH get() = dp(26f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (pad * 2 + barH + gap + keyH * 5 + gap * 4).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    private val pad get() = dp(5f)

    override fun onDraw(canvas: Canvas) {
        val d = dark
        val panel = if (d) Color.rgb(28, 29, 32) else Color.rgb(236, 237, 241)
        val keyC = if (d) Color.rgb(60, 62, 68) else Color.WHITE
        val fnC = if (d) Color.rgb(43, 45, 50) else Color.rgb(212, 214, 221)
        val inkC = if (d) Color.rgb(240, 241, 245) else Color.rgb(28, 29, 33)
        val w = width.toFloat()
        val radius = dp(9f)
        fill.color = panel
        canvas.drawRoundRect(RectF(0f, 0f, w, height.toFloat()), dp(16f), dp(16f), fill)

        // Suggestion / toolbar strip: emoji, clipboard, settings, and the typed-text suggestion.
        drawToolbar(canvas, w, inkC, d)

        val rows = rows()
        val inner = w - pad * 2
        val unit = rows.minOf { r -> (inner - gap * (r.size - 1)) / r.sumOf { it.span.toDouble() }.toFloat() }
        var y = pad + barH + gap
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
                    focused -> FOCUS
                    action -> ACCENT_DARK
                    k.id != null && k.id != "lang" && k.id != "eye" -> fnC
                    k.id != null -> fnC
                    else -> keyC
                }
                canvas.drawRoundRect(r, radius, radius, fill)
                val white = focused || action
                drawKey(canvas, k, r, if (white) Color.WHITE else inkC)
                x += kw + gap
            }
            y += keyH + gap
        }
    }

    private fun drawToolbar(c: Canvas, w: Float, inkC: Int, d: Boolean) {
        val s = dp(1f)
        val cy = pad + barH / 2
        line.color = if (d) Color.rgb(170, 173, 182) else Color.rgb(104, 107, 116)
        line.style = Paint.Style.STROKE; line.strokeWidth = 1.6f * s
        var cx = pad + dp(26f)
        // smiley
        c.drawCircle(cx, cy, 8 * s, line)
        c.drawCircle(cx - 3 * s, cy - 2 * s, 0.6f * s, line); c.drawCircle(cx + 3 * s, cy - 2 * s, 0.6f * s, line)
        c.drawArc(RectF(cx - 4.5f * s, cy - 3 * s, cx + 4.5f * s, cy + 5 * s), 20f, 140f, false, line)
        // clipboard
        cx += dp(44f)
        c.drawRoundRect(RectF(cx - 6 * s, cy - 8 * s, cx + 6 * s, cy + 8 * s), 2 * s, 2 * s, line)
        c.drawLine(cx - 2.5f * s, cy - 8 * s, cx + 2.5f * s, cy - 8 * s, line)
        c.drawLine(cx - 3 * s, cy - 2 * s, cx + 3 * s, cy - 2 * s, line)
        c.drawLine(cx - 3 * s, cy + 2 * s, cx + 3 * s, cy + 2 * s, line)
        // gear
        cx += dp(44f)
        c.drawCircle(cx, cy, 3 * s, line)
        for (a in 0 until 8) {
            val r = Math.toRadians(a * 45.0)
            c.drawLine(cx + (6 * Math.cos(r)).toFloat() * s, cy + (6 * Math.sin(r)).toFloat() * s,
                cx + (9 * Math.cos(r)).toFloat() * s, cy + (9 * Math.sin(r)).toFloat() * s, line)
        }
        c.drawCircle(cx, cy, 6.5f * s, line)
        // Suggestions: the word being typed, centred, with separators.
        val word = target?.text?.toString()?.takeLast(12).orEmpty()
        ink.typeface = Fonts.inter(context, 400, 15f); ink.textSize = dp(14f); ink.color = inkC
        val sx = w / 2f
        line.color = if (d) Color.argb(70, 255, 255, 255) else Color.argb(60, 0, 0, 0)
        c.drawLine(sx - dp(70f), cy - dp(8f), sx - dp(70f), cy + dp(8f), line)
        c.drawLine(sx + dp(70f), cy - dp(8f), sx + dp(70f), cy + dp(8f), line)
        if (showPassword && word.isNotEmpty()) c.drawText(word, sx, cy - (ink.descent() + ink.ascent()) / 2, ink)
        // "..." at the end
        ink.textSize = dp(18f)
        c.drawText("···", w - pad - dp(26f), cy - (ink.descent() + ink.ascent()) / 2 - dp(1f), ink)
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
                val p = Path().apply {
                    moveTo(cx - 10 * s, cy)
                    quadTo(cx, cy - 10 * s, cx + 10 * s, cy)
                    quadTo(cx, cy + 10 * s, cx - 10 * s, cy)
                }
                c.drawPath(p, line)
                c.drawCircle(cx, cy, 3f * s, line)
                if (!showPassword) c.drawLine(cx - 8 * s, cy + 8 * s, cx + 8 * s, cy - 8 * s, line)
            }
            else -> {
                val fnText = k.id != null
                val sp = if (k.span > 3f) 13f else if (fnText) 14f else 19f
                ink.textSize = dp(sp)
                ink.typeface = Fonts.inter(context, if (fnText) 500 else 400, sp)
                ink.color = if (k.span > 3f) Color.argb(170, Color.red(col), Color.green(col), Color.blue(col)) else col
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
        isFocusableInTouchMode = true
    }
}
