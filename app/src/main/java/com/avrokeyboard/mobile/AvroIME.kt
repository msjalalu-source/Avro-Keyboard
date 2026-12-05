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
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.addPrimaryClipChangedListener {
                readClipboard()
                render()
            }
        } catch (e: Exception) {
        }
        current = getSharedPreferences("avro", MODE_PRIVATE).getInt("layout", 0)
        if (current !in layouts.indices) current = 0
        loadPins()
    }

    override fun onCreateInputView(): View {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.setBackgroundColor(0xFF121212.toInt())
        b.setPadding(dp(3), dp(4), dp(3), dp(4))
        board = b
        pinConn = PinConn(b)
        render()
        return b
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        karPhase = 0
        karKar = null
        val itype = info?.inputType ?: 0
        val icls = itype and android.text.InputType.TYPE_MASK_CLASS
        val ivar = itype and android.text.InputType.TYPE_MASK_VARIATION
        hideClips = (icls == android.text.InputType.TYPE_CLASS_TEXT && (ivar == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD || ivar == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || ivar == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) || (icls == android.text.InputType.TYPE_CLASS_NUMBER && ivar == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        readClipboard()
        pinOpen = false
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

    private var numOpen = false
    private var pinOpen = false
    private val pins = ArrayList<String>()
    private var pinView: TextView? = null
    private var pinConn: PinConn? = null
    private var symOpen = false
    private val clips = ArrayList<String>()
    private var hideClips = false
    private var karPhase = 0
    private var karKar: String? = null

    private fun roundShape(c: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(c)
        g.cornerRadius = dp(8).toFloat()
        return g
    }

    private fun keyDrawable(c: Int): StateListDrawable {
        val sd = StateListDrawable()
        sd.addState(intArrayOf(android.R.attr.state_pressed), roundShape(0xFF5A5A5E.toInt()))
        sd.addState(intArrayOf(), roundShape(c))
        return sd
    }

    private fun disp(s: String): String {
        val t = shown(s)
        if (t.isEmpty() || t == "ZWNJ" || t == "ZWJ") return t
        val ty = Character.getType(t[0])
        return if (ty == Character.NON_SPACING_MARK.toInt() || ty == Character.COMBINING_SPACING_MARK.toInt()) "\u25CC" + t else t
    }

    private fun plainKey(text: String, w: Float, color: Int, size: Float): TextView {
        val t = TextView(this)
        t.text = text
        t.gravity = Gravity.CENTER
        t.textSize = size
        t.maxLines = 1
        t.setTextColor(0xFFEDEDED.toInt())
        t.isClickable = true
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        t.layoutParams = lp
        t.background = keyDrawable(color)
        return t
    }

    private fun cornerKey(main: String, corner: String, w: Float, onTap: () -> Unit): View {
        val f = android.widget.FrameLayout(this)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        f.layoutParams = lp
        f.background = keyDrawable(0xFF2C2C2E.toInt())
        f.isClickable = true
        val m = TextView(this)
        m.text = main
        m.gravity = Gravity.CENTER
        m.textSize = if (main.length > 2) 15f else 21f
        m.maxLines = 1
        m.setTextColor(0xFFEDEDED.toInt())
        f.addView(m, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (corner.isNotEmpty()) {
            val c = TextView(this)
            c.text = corner
            c.textSize = 11f
            c.maxLines = 1
            c.setTextColor(0xFFFFD54F.toInt())
            val clp = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
            clp.setMargins(0, dp(3), dp(5), 0)
            f.addView(c, clp)
        }
        if (main.isNotEmpty()) {
            f.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        } else {
            f.alpha = 0.4f
        }
        return f
    }

    private fun clipChip(t: String): View {
        val s = t.trim().replace("\n", " ")
        val short = if (s.codePointCount(0, s.length) > 3) s.substring(0, s.offsetByCodePoints(0, 3)) + "\u2026" else s
        val v = TextView(this)
        v.text = short
        v.textSize = 12f
        v.maxLines = 1
        v.gravity = Gravity.CENTER
        v.setTextColor(0xFFEDEDED.toInt())
        v.background = keyDrawable(0xFF2C2C2E.toInt())
        v.isClickable = true
        val lp = LinearLayout.LayoutParams(0, dp(24), 1f)
        lp.gravity = Gravity.CENTER_VERTICAL
        lp.setMargins(dp(2), 0, dp(2), 0)
        v.layoutParams = lp
        v.setOnClickListener { x ->
            x.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            commitRaw(t)
        }
        return v
    }

    private fun arrowRow(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(33))
        var n = 0
        if (!hideClips) {
            for (c in clips) {
                if (n >= 3) break
                l.addView(clipChip(c))
                n++
            }
        }
        l.addView(spacer((if (symOpen) 9 - n else 8 - n).toFloat()))
        if (symOpen) {
            l.addView(spacer(1f))
        } else {
            val pn = TextView(this)
            pn.text = "\uD83D\uDCCC"
            pn.gravity = Gravity.CENTER
            pn.textSize = 15f
            pn.alpha = if (pinOpen) 1f else 0.6f
            val plp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            plp.setMargins(dp(2), 0, dp(2), 0)
            pn.layoutParams = plp
            pn.setOnClickListener { togglePin() }
            l.addView(pn)
            val a = TextView(this)
            a.text = if (numOpen) "\u25BC" else "\u25B2"
            a.gravity = Gravity.CENTER
            a.textSize = 9.6f
            a.setTextColor(0xFFB0B0B0.toInt())
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            lp.setMargins(dp(2), 0, dp(2), 0)
            a.layoutParams = lp
            a.setOnClickListener {
                numOpen = !numOpen
                render()
            }
            l.addView(a)
        }
        return l
    }


    private fun addClip(t: String) {
        if (t.isBlank()) return
        clips.remove(t)
        clips.add(0, t)
        while (clips.size > 5) clips.removeAt(clips.size - 1)
    }

    private fun readClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            val t = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            addClip(t)
        } catch (e: Exception) {
        }
    }

    private fun symKeys(chars: List<String>): LinearLayout {
        val l = newRow()
        for (c in chars) l.addView(cornerKey(c, "", 1f) { commitRaw(c) })
        return l
    }

    private fun render() {
        // DARK_KEYS
        // SYM_KEY
        // CLIP_STRIP
        val b = board ?: return
        b.removeAllViews()
        if (layouts.isEmpty()) {
            val msg = makeKey("Layout files not found", 1f, 0xFF37474F.toInt())
            b.addView(newRow().also { it.addView(msg) })
            return
        }
        val lay = layouts[current]
        b.addView(arrowRow())
        if (pinOpen) {
            b.addView(pinBoxRow())
            b.addView(pinListView())
        }
        if (symOpen && banglaOn && lay.name == "Bijoy") {
            bijoySymbolRows(b)
        } else if (symOpen) {
            val digits = if (banglaOn) "\u09E7\u09E8\u09E9\u09EA\u09EB\u09EC\u09ED\u09EE\u09EF\u09E6" else "1234567890"
            b.addView(symKeys(digits.map { it.toString() }))
            b.addView(symKeys(listOf("@", "#", if (banglaOn) "\u09F3" else "\$", "%", "&", "*", "-", "+", "(", ")")))
            b.addView(symKeys(listOf("!", "?", "\"", "'", ":", ";", "/", ",", "~", "^")))
            b.addView(symKeys(if (banglaOn) listOf("[", "]", "{", "}", "<", ">", "=", "_", "\u09CE", "\u0983") else listOf("[", "]", "{", "}", "<", ">", "=", "_", "\\", "|")))
        } else {
            if (numOpen) b.addView(row(lay, rowNumbers, 0f))
            b.addView(row(lay, rowTop, 0f))
            b.addView(row(lay, rowMid, 0.5f))
            b.addView(lowRow(lay))
        }
        b.addView(bottomRow(lay))
    }



    private fun bijoySymbolRows(b: LinearLayout) {
        b.addView(symKeys("\u09E7\u09E8\u09E9\u09EA\u09EB\u09EC\u09ED\u09EE\u09EF\u09E6".map { it.toString() }))
        val r2 = newRow()
        r2.addView(spacer(0.5f))
        for (c in listOf("!", "@", "#", "\u09F3", "%", "^", "&", "*")) r2.addView(cornerKey(c, "", 1f) { commitRaw(c) })
        val khanda = if (shift) "\u0983" else "\u09CE"
        val khandaCorner = if (shift) "" else "\u0983"
        r2.addView(cornerKey(khanda, khandaCorner, 1f) {
            commitRaw(khanda)
            if (shift) {
                shift = false
                render()
            }
        })
        r2.addView(spacer(0.5f))
        b.addView(r2)
        val r3 = newRow()
        val sk = plainKey("\u21E7", 1.4f, if (shift) 0xFF00897B.toInt() else 0xFF1E1E20.toInt(), 22f)
        sk.setOnClickListener {
            shift = !shift
            render()
        }
        r3.addView(sk)
        for (c in listOf("(", ")", "-", "+", ":", ";", "\u0964")) r3.addView(cornerKey(c, "", 1f) { commitRaw(c) })
        r3.addView(backKey())
        b.addView(r3)
    }

    private fun conn(): android.view.inputmethod.InputConnection? = if (pinOpen) pinConn else currentInputConnection

    private inner class PinConn(v: View) : android.view.inputmethod.BaseInputConnection(v, true) {
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            val r = super.commitText(text, newCursorPosition)
            pinRefresh()
            return r
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            val r = super.setComposingText(text, newCursorPosition)
            pinRefresh()
            return r
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val r = super.deleteSurroundingText(beforeLength, afterLength)
            pinRefresh()
            return r
        }

        override fun finishComposingText(): Boolean {
            val r = super.finishComposingText()
            pinRefresh()
            return r
        }
    }

    private fun pinRefresh() {
        pinView?.text = pinConn?.editable?.toString() ?: ""
    }

    private fun loadPins() {
        try {
            val s = getSharedPreferences("avro", MODE_PRIVATE).getString("pins", null) ?: return
            val a = org.json.JSONArray(s)
            for (i in 0 until a.length()) pins.add(a.getString(i))
        } catch (e: Exception) {
        }
    }

    private fun savePins() {
        try {
            getSharedPreferences("avro", MODE_PRIVATE).edit().putString("pins", org.json.JSONArray(pins).toString()).apply()
        } catch (e: Exception) {
        }
    }

    private fun togglePin() {
        flushKar()
        if (pinOpen) {
            pinOpen = false
            karPhase = 0
            karKar = null
        } else {
            pinOpen = true
            symOpen = false
            pinConn?.editable?.clear()
        }
        render()
    }

    private fun savePin() {
        flushKar()
        val t = pinConn?.editable?.toString()?.trim() ?: ""
        if (t.isEmpty()) return
        pins.remove(t)
        pins.add(0, t)
        while (pins.size > 30) pins.removeAt(pins.size - 1)
        savePins()
        pinConn?.editable?.clear()
        render()
    }

    private fun pinInsert(t: String) {
        pinOpen = false
        karPhase = 0
        karKar = null
        commitRaw(t)
        render()
    }

    private fun pinBoxRow(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        val box = TextView(this)
        box.textSize = 16f
        box.setTextColor(0xFFEDEDED.toInt())
        box.setHintTextColor(0xFF777777.toInt())
        box.hint = "\u09B2\u09BF\u0996\u09C1\u09A8\u2026"
        box.setPadding(dp(10), 0, dp(10), 0)
        box.gravity = Gravity.CENTER_VERTICAL
        box.maxLines = 1
        box.ellipsize = android.text.TextUtils.TruncateAt.START
        box.background = roundShape(0xFF2C2C2E.toInt())
        val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 4f)
        blp.setMargins(dp(2), dp(2), dp(2), dp(2))
        box.layoutParams = blp
        pinView = box
        pinRefresh()
        val save = plainKey("\u09B8\u09C7\u09AD", 1.3f, 0xFF00897B.toInt(), 14f)
        save.setOnClickListener { savePin() }
        l.addView(box)
        l.addView(save)
        return l
    }

    private fun pinListView(): View {
        val sv = android.widget.ScrollView(this)
        sv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        if (pins.isEmpty()) {
            val e = TextView(this)
            e.text = "\u0995\u09BF\u099B\u09C1\u0020\u09AA\u09BF\u09A8\u0020\u0995\u09B0\u09BE\u0020\u09A8\u09C7\u0987"
            e.textSize = 13f
            e.gravity = Gravity.CENTER
            e.setTextColor(0xFF9E9E9E.toInt())
            e.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88))
            col.addView(e)
        }
        for (p in pins) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40))
            val t = TextView(this)
            t.text = p.replace("\n", " ")
            t.textSize = 15f
            t.maxLines = 1
            t.ellipsize = android.text.TextUtils.TruncateAt.END
            t.gravity = Gravity.CENTER_VERTICAL
            t.setPadding(dp(10), 0, dp(10), 0)
            t.setTextColor(0xFFEDEDED.toInt())
            t.background = keyDrawable(0xFF2C2C2E.toInt())
            t.isClickable = true
            val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 5f)
            tlp.setMargins(dp(2), dp(2), dp(2), dp(2))
            t.layoutParams = tlp
            t.setOnClickListener { pinInsert(p) }
            val x = plainKey("\u2715", 1f, 0xFF1E1E20.toInt(), 14f)
            x.setOnClickListener {
                pins.remove(p)
                savePins()
                render()
            }
            r.addView(t)
            r.addView(x)
            col.addView(r)
        }
        sv.addView(col)
        return sv
    }

    private fun newRow(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50))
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
        val sk = plainKey("\u21E7", 1.4f, if (shift) 0xFF00897B.toInt() else 0xFF1E1E20.toInt(), 22f)
        sk.setOnClickListener {
            shift = !shift
            render()
        }
        l.addView(sk)
        for (n in listOf("Z", "X", "C", "V", "B", "N", "M")) l.addView(charKey(lay, n, 1f))
        l.addView(backKey())
        return l
    }


    private fun charKey(lay: KeyLayout, name: String, w: Float): View {
        val mod = (if (shift) 1 else 0) + (if (alt) 2 else 0)
        val ch = charFor(lay, name, mod)
        var corner = ""
        if (!shift && !alt) {
            val sh = charFor(lay, name, 1)
            val englishLetter = !banglaOn && name.length == 1 && name[0].isLetter()
            if (!englishLetter && sh.isNotEmpty() && sh != ch) corner = disp(sh)
        }
        return cornerKey(disp(ch), corner, w) {
            typeBangla(ch)
            if (shift || alt) {
                shift = false
                alt = false
                render()
            }
        }
    }


    private fun backKey(): TextView {
        val t = plainKey("\u232B", 1.4f, 0xFF1E1E20.toInt(), 20f)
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
        val ic = conn() ?: return
        if (karPhase == 1) {
            ic.commitText("", 1)
            karPhase = 0
            karKar = null
            return
        }
        karPhase = 0
        karKar = null
        val sel = ic.getSelectedText(0)
        if (sel != null && sel.isNotEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun bottomRow(lay: KeyLayout): LinearLayout {
        val l = newRow()
        val dark = 0xFF1E1E20.toInt()

        val globe = plainKey("\uD83C\uDF10", 1.3f, dark, 20f)
        globe.setOnClickListener { toggleBangla() }

        val sw = plainKey(if (symOpen) (if (banglaOn) "\u0985\u0986" else "ABC") else "123", 1.3f, dark, 14f)
        sw.setOnClickListener {
            flushKar()
            if (pinOpen) {
                pinOpen = false
                karPhase = 0
                karKar = null
            }
            symOpen = !symOpen
            render()
        }

        val space = plainKey(if (banglaOn) lay.name else "English", if (symOpen) 3.4f else 3.2f, 0xFF2C2C2E.toInt(), 13f)
        space.setTextColor(0xFF9E9E9E.toInt())
        space.setOnClickListener { commitRaw(" ") }

        val sh = shift && !symOpen
        val dandaMain = if (banglaOn) "\u0964" else "."
        val dandaCorner = if (banglaOn) "." else "?"
        val dm = if (sh) dandaCorner else dandaMain
        val dc = if (sh || symOpen) "" else dandaCorner
        val danda = cornerKey(dm, dc, 1f) {
            commitRaw(dm)
            if (shift) {
                shift = false
                render()
            }
        }

        val enter = plainKey("\u21B5", 1.6f, dark, 22f)
        enter.setOnClickListener {
            if (pinOpen) {
                savePin()
                return@setOnClickListener
            }
            flushKar()
            if (!sendDefaultEditorAction(true)) conn()?.commitText("\n", 1)
        }

        if (banglaOn && lay.name == "Bijoy") {
            l.addView(sw)
            l.addView(globe)
            l.addView(space)
            l.addView(charKey(lay, "COMMA", 1f))
            l.addView(charKey(lay, "OEM2", 1f))
            l.addView(enter)
            return l
        }
        l.addView(globe)
        l.addView(sw)
        l.addView(space)
        l.addView(danda)
        if (symOpen) l.addView(backKey()) else l.addView(charKey(lay, "COMMA", 1f))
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
        flushKar()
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

    private fun isBnLetter(c: Char): Boolean =
        (c in '\u0995'..'\u09B9') || c == '\u09DC' || c == '\u09DD' || c == '\u09DF'

    private fun flushKar() {
        val k = karKar
        if (k != null && (karPhase == 1 || karPhase == 3)) conn()?.commitText(k, 1)
        karPhase = 0
        karKar = null
    }

    private fun commitRaw(s: String) {
        flushKar()
        conn()?.commitText(s, 1)
    }

    private fun typeBangla(ch: String) {
        // BIJOY_ORDER
        // VOWEL_G_ONLY
        val ic = conn() ?: return
        val kar = karKar
        if (kar != null && karPhase == 1) {
            if (ch.length == 1 && isBnLetter(ch[0])) {
                ic.commitText(ch + kar, 1)
                karPhase = 2
                return
            }
            flushKar()
        } else if (kar != null && karPhase == 2) {
            if (ch.startsWith("\u09CD")) {
                ic.deleteSurroundingText(1, 0)
                if (ch.length == 1) {
                    ic.commitText(ch, 1)
                    karPhase = 3
                } else {
                    ic.commitText(ch + kar, 1)
                }
                return
            }
            if (kar == "\u09C7" && ch == "\u09BE") {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("\u09CB", 1)
                karPhase = 0
                karKar = null
                return
            }
            if (kar == "\u09C7" && ch == "\u09D7") {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("\u09CC", 1)
                karPhase = 0
                karKar = null
                return
            }
            karPhase = 0
            karKar = null
        } else if (kar != null && karPhase == 3) {
            if (ch.length == 1 && isBnLetter(ch[0])) {
                ic.commitText(ch + kar, 1)
                karPhase = 2
                return
            }
            flushKar()
        }

        val before1 = ic.getTextBeforeCursor(1, 0)
        val prev: Char? = if (before1 != null && before1.isNotEmpty()) before1[0] else null
        val isPre = ch == "\u09BF" || ch == "\u09C7" || ch == "\u09C8"
        if (isPre && prev != '\u09CD') {
            karKar = ch
            karPhase = 1
            ic.setComposingText("\u25CC" + ch, 1)
            return
        }
        val vowel = karToVowel[ch]
        if (vowel != null) {
            if (prev == '\u09CD') {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(vowel, 1)
            } else {
                ic.commitText(ch, 1)
            }
            return
        }
        if (ch == "\u09B0\u09CD") {
            val before = ic.getTextBeforeCursor(14, 0)?.toString() ?: ""
            var i = before.length - 1
            while (i >= 0 && before[i] in "\u09BE\u09BF\u09C0\u09C1\u09C2\u09C3\u09C7\u09C8\u09CB\u09CC\u09D7") i--
            if (i >= 0 && isBnLetter(before[i])) {
                var start = i
                while (start >= 2 && before[start - 1] == '\u09CD' && isBnLetter(before[start - 2])) start -= 2
                val n = before.length - start
                ic.deleteSurroundingText(n, 0)
                ic.commitText(ch + before.substring(start), 1)
                return
            }
        }
        ic.commitText(ch, 1)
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
