package com.avrokeyboard.mobile

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.TextView
import org.json.JSONObject

class AvroIME : InputMethodService() {

    private class KeyLayout(val name: String, val keys: Map<String, List<String>>)

    private val rowNumbers = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    private val rowTop = listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P")
    private val rowMid = listOf("A", "S", "D", "F", "G", "H", "J", "K", "L")
    private val rowLow = listOf("Z", "X", "C", "V", "B", "N", "M", "COMMA", "PERIOD")
    private val rowExtra = listOf("OEM3", "MINUS", "PLUS", "OEM4", "OEM6", "OEM5", "OEM1", "OEM7", "OEM2")

    private var layouts: List<KeyLayout> = emptyList()
    private var current = 0
    private var shift = false
    private var alt = false
    private var board: LinearLayout? = null
    private val ui = Handler(Looper.getMainLooper())

    private val repeatDelete = object : Runnable {
        override fun run() {
            deleteOne()
            ui.postDelayed(this, 50)
        }
    }

    override fun onCreate() {
        super.onCreate()
        layouts = loadLayouts()
        current = getSharedPreferences("avro", MODE_PRIVATE).getInt("layout", 0)
        if (current !in layouts.indices) current = 0
    }

    override fun onCreateInputView(): View {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.setBackgroundColor(0xFF1E272C.toInt())
        b.setPadding(dp(3), dp(4), dp(3), dp(4))
        board = b
        render()
        return b
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        shift = false
        alt = false
        render()
    }

    private fun loadLayouts(): List<KeyLayout> {
        val result = ArrayList<KeyLayout>()
        val files = assets.list("layouts")?.filter { it.endsWith(".json") }?.sorted() ?: return result
        for (f in files) {
            try {
                val text = assets.open("layouts/$f").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val obj = JSONObject(text)
                val keysObj = obj.getJSONObject("keys")
                val map = HashMap<String, List<String>>()
                for (k in keysObj.keys()) {
                    val arr = keysObj.getJSONArray(k)
                    map[k] = List(4) { i -> if (i < arr.length()) arr.getString(i) else "" }
                }
                result.add(KeyLayout(obj.getString("name"), map))
            } catch (e: Exception) {
                // skip a broken layout file
            }
        }
        return result
    }

    private fun render() {
        val b = board ?: return
        b.removeAllViews()
        if (layouts.isEmpty()) {
            val msg = makeKey("Layout files not found", 1f, 0xFF37474F.toInt())
            b.addView(newRow().also { it.addView(msg) })
            return
        }
        val lay = layouts[current]
        b.addView(row(lay, rowNumbers, 0f))
        b.addView(row(lay, rowTop, 0f))
        b.addView(row(lay, rowMid, 0.5f))
        b.addView(lowRow(lay))
        b.addView(row(lay, rowExtra, 0.5f))
        b.addView(bottomRow(lay))
    }

    private fun newRow(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        return l
    }

    private fun spacer(w: Float): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        return v
    }

    private fun row(lay: KeyLayout, names: List<String>, pad: Float): LinearLayout {
        val l = newRow()
        if (pad > 0f) l.addView(spacer(pad))
        for (n in names) l.addView(charKey(lay, n, 1f))
        if (pad > 0f) l.addView(spacer(pad))
        return l
    }

    private fun lowRow(lay: KeyLayout): LinearLayout {
        val l = newRow()
        for (n in rowLow) l.addView(charKey(lay, n, 1f))
        l.addView(backKey())
        return l
    }

    private fun charKey(lay: KeyLayout, name: String, w: Float): TextView {
        val mod = (if (shift) 1 else 0) + (if (alt) 2 else 0)
        val ch = charFor(lay, name, mod)
        val t = makeKey(shown(ch), w, 0xFF37474F.toInt())
        if (ch.isNotEmpty()) {
            t.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                typeBangla(ch)
                if (shift || alt) {
                    shift = false
                    alt = false
                    render()
                }
            }
        } else {
            t.alpha = 0.4f
        }
        return t
    }

    private fun backKey(): TextView {
        val t = makeKey("Del", 1.5f, 0xFF546E7A.toInt())
        t.textSize = 13f
        t.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    deleteOne()
                    ui.postDelayed(repeatDelete, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ui.removeCallbacks(repeatDelete)
            }
            false
        }
        return t
    }

    private fun deleteOne() {
        val ic = currentInputConnection ?: return
        val sel = ic.getSelectedText(0)
        if (sel != null && sel.isNotEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun bottomRow(lay: KeyLayout): LinearLayout {
        val l = newRow()
        val on = 0xFF00897B.toInt()
        val off = 0xFF546E7A.toInt()

        val s = makeKey("Shift", 1.4f, if (shift) on else off)
        s.textSize = 13f
        s.setOnClickListener {
            shift = !shift
            render()
        }

        val khanda = makeKey(if (banglaOn) "\u09CE" else "", 1f, off)
        val taka = makeKey(if (banglaOn) "\u09F3" else "", 1f, off)
        for ((k, c) in listOf(khanda to "\u09CE", taka to "\u09F3")) {
            if (banglaOn) {
                k.setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    currentInputConnection?.commitText(c, 1)
                }
            } else {
                k.alpha = 0.4f
            }
        }

        val pick = makeKey("Kbd", 1.2f, off)
        pick.textSize = 13f
        pick.setOnClickListener {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }

        val name = makeKey(if (banglaOn) lay.name else "English", 2.2f, if (banglaOn) on else off)
        name.textSize = 13f
        name.setOnClickListener { toggleBangla() }

        val space = makeKey("", 2.4f, 0xFF37474F.toInt())
        space.setOnClickListener { currentInputConnection?.commitText(" ", 1) }

        val enter = makeKey("Enter", 1.4f, off)
        enter.textSize = 13f
        enter.setOnClickListener {
            if (!sendDefaultEditorAction(true)) currentInputConnection?.commitText("\n", 1)
        }

        l.addView(s)
        l.addView(khanda)
        l.addView(taka)
        l.addView(pick)
        l.addView(name)
        l.addView(space)
        l.addView(enter)
        return l
    }

    // ---------- physical keyboard support ----------
    private var banglaOn = true

    private fun layoutKeyName(keyCode: Int): String? {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return ('A' + (keyCode - KeyEvent.KEYCODE_A)).toString()
        }
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return (keyCode - KeyEvent.KEYCODE_0).toString()
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_GRAVE -> "OEM3"
            KeyEvent.KEYCODE_MINUS -> "MINUS"
            KeyEvent.KEYCODE_EQUALS -> "PLUS"
            KeyEvent.KEYCODE_LEFT_BRACKET -> "OEM4"
            KeyEvent.KEYCODE_RIGHT_BRACKET -> "OEM6"
            KeyEvent.KEYCODE_BACKSLASH -> "OEM5"
            KeyEvent.KEYCODE_SEMICOLON -> "OEM1"
            KeyEvent.KEYCODE_APOSTROPHE -> "OEM7"
            KeyEvent.KEYCODE_COMMA -> "COMMA"
            KeyEvent.KEYCODE_PERIOD -> "PERIOD"
            KeyEvent.KEYCODE_SLASH -> "OEM2"
            else -> null
        }
    }

    private fun leftAlt(event: KeyEvent): Boolean =
        (event.metaState and KeyEvent.META_ALT_LEFT_ON) != 0

    private fun plainTyping(event: KeyEvent): Boolean =
        !event.isCtrlPressed && !event.isMetaPressed && !leftAlt(event)

    private fun toggleBangla() {
        // mode cycle: English -> first layout -> next layout ... -> English
        if (!banglaOn) {
            banglaOn = true
            current = 0
        } else if (current + 1 < layouts.size) {
            current++
        } else {
            banglaOn = false
        }
        render()
        val msg = if (banglaOn && layouts.isNotEmpty()) layouts[current].name else "English"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (leftAlt(event) && !event.isCtrlPressed) {
            if (keyCode == KeyEvent.KEYCODE_SPACE) {
                toggleBangla()
                return true
            }
        }
        if (!banglaOn || layouts.isEmpty() || !plainTyping(event)) return super.onKeyDown(keyCode, event)
        val name = layoutKeyName(keyCode) ?: return super.onKeyDown(keyCode, event)
        val altGr = (event.metaState and KeyEvent.META_ALT_RIGHT_ON) != 0
        val mod = (if (event.isShiftPressed) 1 else 0) + (if (altGr) 2 else 0)
        val ch = layouts[current].keys[name]?.get(mod) ?: ""
        if (ch.isNotEmpty()) typeBangla(ch)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (leftAlt(event) && keyCode == KeyEvent.KEYCODE_SPACE) return true
        if (banglaOn && layouts.isNotEmpty() && plainTyping(event) && layoutKeyName(keyCode) != null) return true
        return super.onKeyUp(keyCode, event)
    }
    private fun englishChar(name: String, shifted: Boolean): String {
        if (name.length == 1 && name[0].isLetter()) {
            return if (shifted) name.uppercase() else name.lowercase()
        }
        val p = when (name) {
            "1" -> "1!"
            "2" -> "2@"
            "3" -> "3#"
            "4" -> "4\$"
            "5" -> "5%"
            "6" -> "6^"
            "7" -> "7&"
            "8" -> "8*"
            "9" -> "9("
            "0" -> "0)"
            "OEM3" -> "`~"
            "MINUS" -> "-_"
            "PLUS" -> "=+"
            "OEM4" -> "[{"
            "OEM6" -> "]}"
            "OEM5" -> "\\|"
            "OEM1" -> ";:"
            "OEM7" -> "'\""
            "COMMA" -> ",<"
            "PERIOD" -> ".>"
            "OEM2" -> "/?"
            else -> return ""
        }
        return if (shifted) p.substring(1, 2) else p.substring(0, 1)
    }

    private fun charFor(lay: KeyLayout, name: String, mod: Int): String {
        if (!banglaOn) {
            return if ((mod and 2) != 0) "" else englishChar(name, (mod and 1) != 0)
        }
        return lay.keys[name]?.get(mod) ?: ""
    }

    // kar sign -> full vowel (used at word start, after space, after a vowel, after hasanta)
    private val karToVowel = mapOf(
        "\u09BE" to "\u0986",
        "\u09BF" to "\u0987",
        "\u09C0" to "\u0988",
        "\u09C1" to "\u0989",
        "\u09C2" to "\u098A",
        "\u09C3" to "\u098B",
        "\u09C7" to "\u098F",
        "\u09C8" to "\u0990",
        "\u09CB" to "\u0993",
        "\u09CC" to "\u0994"
    )

    private fun isConsonantLike(c: Char): Boolean =
        (c in '\u0995'..'\u09B9') || c == '\u09DC' || c == '\u09DD' || c == '\u09DF' ||
            c == '\u09BC' || c == '\u0981'

    private fun typeBangla(ch: String) {
        val ic = currentInputConnection ?: return
        val vowel = karToVowel[ch]
        if (vowel == null) {
            ic.commitText(ch, 1)
            return
        }
        val before = ic.getTextBeforeCursor(1, 0)
        val prev: Char? = if (before != null && before.isNotEmpty()) before[0] else null
        if (prev == '\u09CD') {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(vowel, 1)
        } else if (prev != null && isConsonantLike(prev)) {
            ic.commitText(ch, 1)
        } else {
            ic.commitText(vowel, 1)
        }
    }

    // ---------- end physical keyboard support ----------

    private fun shown(s: String): String = when (s) {
        "\u200c" -> "ZWNJ"
        "\u200d" -> "ZWJ"
        else -> s
    }

    private fun makeKey(text: String, w: Float, color: Int): TextView {
        val t = TextView(this)
        t.text = text
        t.gravity = Gravity.CENTER
        t.textSize = 18f
        t.maxLines = 1
        t.setTextColor(Color.WHITE)
        t.isClickable = true
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        t.layoutParams = lp
        val sd = StateListDrawable()
        sd.addState(intArrayOf(android.R.attr.state_pressed), shape(0xFF90A4AE.toInt()))
        sd.addState(intArrayOf(), shape(color))
        t.background = sd
        return t
    }

    private fun shape(c: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(c)
        g.cornerRadius = dp(6).toFloat()
        return g
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
