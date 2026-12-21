package com.example.glasskeyboard

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView

class GlassKeyboardService : InputMethodService() {
    private val ru = listOf("йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю")
    private val en = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val sym = listOf("1234567890", "-/:;()₽&@\"", ".,?!'")

    private var lang = 0          // 0 = русская, 1 = английская
    private var numbers = false
    private var shift = 0         // 0 выкл, 1 одна буква, 2 caps lock
    private var lastShift = 0L
    private var root: LinearLayout? = null
    private val handler = Handler(Looper.getMainLooper())
    private var repeater: Runnable? = null

    private val dark get() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val ink get() = if (dark) Color.WHITE else Color.rgb(20, 20, 31)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View {
        // Прозрачное окно клавиатуры + размытие того, что находится за ним (Android 12+)
        window.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(120)
        }
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(10))
            // Матовая "вуаль" поверх размытия
            setBackgroundColor(if (dark) Color.argb(95, 20, 22, 34) else Color.argb(90, 255, 255, 255))
        }
        root = r
        build()
        return r
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        numbers = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
        shift = 0
        autoCaps()
        rebuild()
    }

    private fun rebuild() { root?.post { build() } }

    private fun autoCaps() {
        if (shift == 2) return
        val info = currentInputEditorInfo ?: return
        val on = (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0
        val s = if (on) 1 else 0
        if (s != shift) { shift = s; rebuild() }
    }

    private fun type(s: String) {
        currentInputConnection?.commitText(s, 1)
        autoCaps()
    }

    private fun backspace() {
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        autoCaps()
    }

    private fun enter() {
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noAction = info == null ||
            (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0 ||
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
        if (noAction) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        else currentInputConnection?.performEditorAction(action)
        autoCaps()
    }

    private fun tapShift() {
        val now = SystemClock.uptimeMillis()
        shift = if (shift == 1 && now - lastShift < 350) 2 else if (shift == 0) 1 else 0
        lastShift = now
        rebuild()
    }

    private fun build() {
        val r = root ?: return
        r.removeAllViews()
        val rows = if (numbers) sym else if (lang == 0) ru else en
        rows.forEachIndexed { i, chars ->
            val row = row()
            if (!numbers && lang == 1 && i == 1) row.setPadding(dp(16), 0, dp(16), 0)
            if (i == 2 && !numbers) {
                row.addView(key(if (shift == 2) "⇪" else "⇧", 1.5f, if (shift > 0) 3 else 1) { tapShift() })
            }
            chars.forEach { c ->
                val label = if (shift > 0 && !numbers) c.toString().uppercase() else c.toString()
                row.addView(key(label, 1f) { type(label) })
            }
            if (i == 2) row.addView(key("⌫", 1.5f, 1, true) { backspace() })
            r.addView(row)
        }
        val bottom = row()
        bottom.addView(key(if (numbers) (if (lang == 0) "АБВ" else "ABC") else "123", 1.4f, 1) {
            numbers = !numbers; rebuild()
        })
        bottom.addView(key("🌐", 1f, 1) { lang = 1 - lang; numbers = false; rebuild() })
        bottom.addView(key(if (lang == 0) "пробел" else "space", 4.5f) { type(" ") })
        bottom.addView(key("↵", 1.8f, 2) { enter() })
        r.addView(bottom)
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    // kind: 0 обычная, 1 служебная, 2 акцентная (ввод), 3 активный shift
    private fun fg(kind: Int) = when (kind) { 2 -> Color.WHITE; 3 -> Color.BLACK; else -> ink }

    private fun shape(kind: Int, down: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(9).toFloat()
        setStroke(dp(1), Color.argb(if (dark) 60 else 110, 255, 255, 255))
        setColor(when {
            down || kind == 3 -> Color.argb(225, 255, 255, 255)
            kind == 2 -> Color.argb(215, 10, 132, 255)
            else -> Color.argb(
                if (dark) (if (kind == 1) 28 else 52) else (if (kind == 1) 85 else 150),
                255, 255, 255
            )
        })
    }

    private fun stopRepeat() {
        repeater?.let { handler.removeCallbacks(it) }
        repeater = null
    }

    private fun key(label: String, weight: Float, kind: Int = 0, hold: Boolean = false, act: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.gravity = Gravity.CENTER
        t.textSize = if (kind == 1 || kind == 3) 16f else 20f
        t.setTextColor(fg(kind))
        t.layoutParams = LinearLayout.LayoutParams(0, dp(46), weight).apply {
            setMargins(dp(3), dp(4), dp(3), dp(4))
        }
        t.background = shape(kind, false)
        t.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.background = shape(kind, true)
                    t.setTextColor(Color.BLACK)
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    act()
                    if (hold) {
                        val r = object : Runnable {
                            override fun run() { act(); handler.postDelayed(this, 55) }
                        }
                        repeater = r
                        handler.postDelayed(r, 400)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stopRepeat()
                    v.background = shape(kind, false)
                    t.setTextColor(fg(kind))
                }
            }
            true
        }
        return t
    }
}
