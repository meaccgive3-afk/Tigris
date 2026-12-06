package com.leslie.tvhome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import android.widget.EditText

/**
 * In-app on-screen keyboard for TV text entry (Wi-Fi passwords first). The system leanback IME
 * cannot be relied on: some TVs show none, and a priv-app install should not depend on Android
 * components the user may have removed. One focusable view, fully D-pad driven, drawn in the
 * app's glass style. Latin with shift, Arabic, and numbers/symbols pages; a show/hide key toggles
 * password visibility on the attached [target].
 */
class OnScreenKeyboard(context: Context) : View(context) {

    private enum class Page { LATIN, LATIN_SHIFT, ARABIC, NUMBERS }

    /** text == null means an action key, dispatched by label. */
    private data class K(val label: String, val text: String? = label, val span: Float = 1f)

    var target: EditText? = null
    var onDone: (() -> Unit)? = null
    var showPassword = false
        private set

    /** Match the initial visibility state of the attached field. */
    fun syncShow(v: Boolean) { showPassword = v }

    private var page = Page.LATIN
    private var focusRow = 0
    private var focusCol = 0

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private val keyH get() = dp(44f)
    private val gap get() = dp(8f)

    private fun rows(): List<List<K>> = when (page) {
        Page.LATIN -> listOf(
            "q w e r t y u i o p".split(" ").map { K(it) },
            "a s d f g h j k l".split(" ").map { K(it) },
            listOf(K("⇧", null, 1.5f)) + "z x c v b n m".split(" ").map { K(it) } + listOf(K("⌫", null, 1.5f)),
            bottomRow("123", "عربي"),
        )
        Page.LATIN_SHIFT -> listOf(
            "Q W E R T Y U I O P".split(" ").map { K(it) },
            "A S D F G H J K L".split(" ").map { K(it) },
            listOf(K("⇧", null, 1.5f)) + "Z X C V B N M".split(" ").map { K(it) } + listOf(K("⌫", null, 1.5f)),
            bottomRow("123", "عربي"),
        )
        Page.ARABIC -> listOf(
            "ض ص ث ق ف غ ع ه خ ح ج".split(" ").map { K(it) },
            "ش س ي ب ل ا ت ن م ك ط".split(" ").map { K(it) },
            "ئ ء ؤ ر لا ى ة و ز ظ".split(" ").map { K(it) } + listOf(K("⌫", null, 1.5f)),
            bottomRow("123", "ABC"),
        )
        Page.NUMBERS -> listOf(
            "1 2 3 4 5 6 7 8 9 0".split(" ").map { K(it) },
            "- _ @ . # % & * ( )".split(" ").map { K(it) },
            "? ! : ; ' \" / \\ = +".split(" ").map { K(it) },
            bottomRow("ABC", "عربي"),
        )
    }

    private fun bottomRow(pageKey: String, langKey: String) = listOf(
        K(pageKey, null, 1.4f), K(langKey, null, 1.4f), K(I18n.text(R.string.kb_space), " ", 4f),
        K(if (showPassword) I18n.text(R.string.kb_hide) else I18n.text(R.string.kb_show), null, 1.6f),
        K(I18n.text(R.string.kb_done), null, 1.6f),
    )

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER
    }
    private val rects = ArrayList<RectF>()
    private val keys = ArrayList<K>()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (keyH * 4 + gap * 3).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        rects.clear(); keys.clear()
        val rows = rows()
        val w = width.toFloat()
        var y = 0f
        val radius = dp(10f)
        for ((ri, row) in rows.withIndex()) {
            val totalSpan = row.sumOf { it.span.toDouble() }.toFloat()
            val unit = (w - gap * (row.size - 1)) / totalSpan
            var x = 0f
            val rtl = page == Page.ARABIC
            val order = if (rtl) row.indices.reversed().toList() else row.indices.toList()
            for (ci in order) {
                val k = row[ci]
                val kw = unit * k.span
                val r = RectF(x, y, x + kw, y + keyH)
                val focused = ri == focusRow && ci == focusCol && hasFocus()
                bg.color = Color.argb(if (focused) 150 else 50, 255, 255, 255)
                canvas.drawRoundRect(r, radius, radius, bg)
                if (focused) {
                    stroke.color = Color.WHITE; stroke.strokeWidth = dp(2.5f)
                    canvas.drawRoundRect(r, radius, radius, stroke)
                }
                txt.textSize = dp(if (k.label.length > 2) 15f else 20f)
                txt.typeface = if (k.label == "عربي" || k.label == "ABC" || k.text != null) android.graphics.Typeface.DEFAULT else android.graphics.Typeface.DEFAULT_BOLD
                val cy = r.centerY() - (txt.descent() + txt.ascent()) / 2
                canvas.drawText(k.label, r.centerX(), cy, txt)
                rects.add(r); keys.add(k)
                x += kw + gap
            }
            y += keyH + gap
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
        when {
            k.text != null -> insert(k.text)
            k.label == "⇧" -> { page = if (page == Page.LATIN) Page.LATIN_SHIFT else Page.LATIN; clampFocus() }
            k.label == "⌫" -> backspace()
            k.label == "123" -> { page = Page.NUMBERS; clampFocus() }
            k.label == "ABC" -> { page = Page.LATIN; clampFocus() }
            k.label == "عربي" -> { page = Page.ARABIC; clampFocus() }
            k.label == I18n.text(R.string.kb_show) || k.label == I18n.text(R.string.kb_hide) -> toggleShow()
            k.label == I18n.text(R.string.kb_done) -> onDone?.invoke()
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
        if (t != null) {
            val sel = t.selectionStart
            t.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                if (showPassword) android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            t.setSelection(sel.coerceAtLeast(0))
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }
}
