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
    private var shiftLock = false
    private var lastShiftTap = 0L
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
                if (isInputViewShown) render()
            }
        } catch (e: Exception) {
        }
        current = getSharedPreferences("avro", MODE_PRIVATE).getInt("layout", 0)
        if (current !in layouts.indices) current = 0
        loadPins()
        loadBlockedWords()
    }

    override fun onCreateInputView(): View {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.setBackgroundColor(th(0xFF121212.toInt()))
        b.setPadding(dp(3), dp(4), dp(3), dp(4))
        board = b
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
        val sp = getSharedPreferences("avro", MODE_PRIVATE)
        theme = sp.getInt("theme", 0)
        if (theme !in 0..2) theme = 0
        current = sp.getInt("layout", 0)
        if (current !in layouts.indices) current = 0
        pinOpen = false
        shift = false
        shiftLock = false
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
    private var symOpen = false
    private val clips = ArrayList<String>()
    private val clipTimes = HashMap<String, Long>()
    private val clipLife = 300000L
    private val clipExpiry = Runnable { if (isInputViewShown) render() }
    private var pinOpen = false
    private var listening = false
    private var recognizer: android.speech.SpeechRecognizer? = null
    private var theme = 0
    private val pins = ArrayList<String>()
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
        sd.addState(intArrayOf(android.R.attr.state_pressed), roundShape(th(0xFF5A5A5E.toInt())))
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
        t.setTextColor(th(0xFFEDEDED.toInt()))
        t.isClickable = true
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        t.layoutParams = lp
        t.background = keyDrawable(color)
        t.setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_DOWN) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            false
        }
        return t
    }

    private fun cornerKey(main: String, corner: String, w: Float, onHold: (() -> Unit)? = null, onTap: () -> Unit): View {
        val f = android.widget.FrameLayout(this)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        f.layoutParams = lp
        f.background = keyDrawable(th(0xFF2C2C2E.toInt()))
        f.isClickable = true
        val m = TextView(this)
        m.text = main
        m.gravity = Gravity.CENTER
        m.textSize = if (main.length > 2) 15f else 21f
        m.maxLines = 1
        m.setTextColor(th(0xFFEDEDED.toInt()))
        f.addView(m, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (corner.isNotEmpty()) {
            val c = TextView(this)
            c.text = corner
            c.textSize = 11f
            c.maxLines = 1
            c.setTextColor(th(0xFFFFD54F.toInt()))
            val clp = android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
            clp.setMargins(0, dp(3), dp(5), 0)
            f.addView(c, clp)
        }
        if (main.isNotEmpty()) {
            f.setOnClickListener { onTap() }
            if (onHold == null) onPress(f, onTap) else onPressHold(f, onTap, onHold)
        } else {
            f.alpha = 0.4f
        }
        return f
    }

    private fun clipChip(t: String, big: Boolean): View {
        val s = t.trim().replace("\n", " ")
        val max = if (big) 14 else 3
        val short = if (s.codePointCount(0, s.length) > max) s.substring(0, s.offsetByCodePoints(0, max)) + "\u2026" else s
        val v = TextView(this)
        v.text = if (big) "\uD83D\uDCCB " + short else short
        v.ellipsize = android.text.TextUtils.TruncateAt.END
        v.textSize = 12f
        v.maxLines = 1
        v.gravity = Gravity.CENTER
        v.setTextColor(th(0xFFEDEDED.toInt()))
        v.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(th(0xFF2C2C2E.toInt()))
            cornerRadius = dp(14).toFloat()
        }
        v.setPadding(dp(4), 0, dp(4), 0)
        v.isClickable = true
        val lp = LinearLayout.LayoutParams(0, dp(28), if (big) 3f else 1f)
        lp.gravity = Gravity.CENTER_VERTICAL
        lp.setMargins(if (big) dp(12) else dp(2), 0, dp(2), 0)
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
                l.addView(clipChip(c, n == 0))
                n++
            }
        }
        val used = if (n > 0) n + 2 else 0
        l.addView(spacer((if (symOpen) 9 - used else 6 - used).toFloat()))
        if (symOpen) {
            l.addView(spacer(1f))
        } else {
            val gn = TextView(this)
            gn.text = "\u2699"
            gn.gravity = Gravity.CENTER
            gn.textSize = 21f
            gn.setTextColor(th(0xFFEDEDED.toInt()))
            gn.paint.isFakeBoldText = true
            gn.setShadowLayer(2.5f, 0f, 0f, th(0xFFEDEDED.toInt()))
            val glp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            glp.setMargins(dp(2), 0, dp(2), 0)
            gn.layoutParams = glp
            gn.setOnClickListener {
                try {
                    startActivity(android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                }
            }
            l.addView(gn)
            val pn = TextView(this)
            pn.text = "\uD83D\uDCCC"
            pn.gravity = Gravity.CENTER
            pn.textSize = 15f
            pn.alpha = if (pinOpen) 1f else 0.6f
            val plp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            plp.setMargins(dp(2), 0, dp(2), 0)
            pn.layoutParams = plp
            pn.setOnClickListener { togglePin() }
            val a = TextView(this)
            a.text = if (numOpen) "\u25BC" else "\u25B2"
            a.gravity = Gravity.CENTER
            a.textSize = 11.5f
            a.setTextColor(th(0xFFB0B0B0.toInt()))
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            lp.setMargins(dp(2), 0, dp(2), 0)
            a.layoutParams = lp
            a.setOnClickListener {
                numOpen = !numOpen
                render()
            }
            l.addView(pn)
            val micWrap = android.widget.FrameLayout(this)
            val mwlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            mwlp.setMargins(dp(2), 0, dp(2), 0)
            micWrap.layoutParams = mwlp
            val mic = android.widget.ImageView(this)
            mic.setImageResource(R.drawable.ic_mic)
            mic.setColorFilter(th(0xFFEDEDED.toInt()))
            mic.setPadding(dp(5), dp(5), dp(5), dp(5))
            val disc = GradientDrawable()
            disc.shape = GradientDrawable.OVAL
            disc.setColor(if (listening) 0xFFC62828.toInt() else th(0xFF2C2C2E.toInt()))
            mic.background = disc
            mic.layoutParams = android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
            micWrap.addView(mic)
            micWrap.setOnClickListener { micClick() }
            l.addView(micWrap)
            if (arabicOn()) a.visibility = View.INVISIBLE
            l.addView(a)
        }
        return l
    }


    private fun addClip(t: String, ts: Long) {
        if (t.isBlank()) return
        val now = System.currentTimeMillis()
        val time = if (ts > 0L) ts else now
        if (now - time > clipLife) return
        clips.remove(t)
        clips.add(0, t)
        clipTimes[t] = time
        while (clips.size > 5) clipTimes.remove(clips.removeAt(clips.size - 1))
    }

    private fun pruneClips() {
        val now = System.currentTimeMillis()
        val iter = clips.iterator()
        while (iter.hasNext()) {
            val c = iter.next()
            if (now - (clipTimes[c] ?: 0L) > clipLife) {
                iter.remove()
                clipTimes.remove(c)
            }
        }
        ui.removeCallbacks(clipExpiry)
        if (clips.isNotEmpty()) {
            var oldest = now
            for (c in clips) oldest = minOf(oldest, clipTimes[c] ?: now)
            ui.postDelayed(clipExpiry, clipLife - (now - oldest) + 200L)
        }
    }

    private fun readClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            val t = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            val ts = if (android.os.Build.VERSION.SDK_INT >= 26) clip.description.timestamp else 0L
            addClip(t, ts)
        } catch (e: Exception) {
        }
    }

    private fun symKeys(chars: List<String>): LinearLayout {
        val l = newRow()
        for (c in chars) l.addView(cornerKey(c, "", 1f) { commitRaw(c) })
        return l
    }

    private fun arabicOn(): Boolean =
        banglaOn && layouts.isNotEmpty() && layouts[current].name == "\u0627\u0644\u0639\u0631\u0628\u064A\u0629"

    private fun arabicRows(b: LinearLayout, lay: KeyLayout) {
        b.addView(row(lay, listOf("OEM3") + rowNumbers, 0.5f))
        b.addView(row(lay, rowTop + listOf("OEM4", "OEM6"), 0f))
        b.addView(row(lay, rowMid + listOf("OEM1", "OEM7"), 0.5f))
        val l = newRow()
        val sk = shiftKey()
        (sk.layoutParams as LinearLayout.LayoutParams).weight = 1f
        l.addView(sk)
        for (n in rowLow + "OEM2") l.addView(charKey(lay, n, 1f))
        val bk = backKey()
        (bk.layoutParams as LinearLayout.LayoutParams).weight = 1f
        l.addView(bk)
        b.addView(l)
    }

    private fun onPress(v: View, action: () -> Unit) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    firePending()
                    view.isPressed = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    action()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.isPressed = false
            }
            true
        }
    }

    private var pendingTap: (() -> Unit)? = null
    private var pendingHold: Runnable? = null

    private fun firePending() {
        pendingHold?.let { ui.removeCallbacks(it) }
        pendingHold = null
        val t = pendingTap
        pendingTap = null
        t?.invoke()
    }

    private fun onPressHold(v: View, tap: () -> Unit, hold: () -> Unit) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    firePending()
                    view.isPressed = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val h = Runnable {
                        if (pendingTap === tap) {
                            pendingTap = null
                            pendingHold = null
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            hold()
                        }
                    }
                    pendingTap = tap
                    pendingHold = h
                    ui.postDelayed(h, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    if (pendingTap === tap) firePending()
                }
            }
            true
        }
    }

    private fun render() {
        val b = board ?: return
        pruneClips()
        b.removeAllViews()
        b.setBackgroundColor(th(0xFF121212.toInt()))
        if (layouts.isEmpty()) {
            val msg = makeKey("Layout files not found", 1f, th(0xFF37474F.toInt()))
            b.addView(newRow().also { it.addView(msg) })
            return
        }
        val lay = layouts[current]
        b.addView(arrowRow())
        if (pinOpen) {
            b.addView(pinBoxRow())
            b.addView(pinListView())
        } else if (symOpen && banglaOn && !arabicOn()) {
            bijoySymbolRows(b)
        } else if (symOpen) {
            englishSymbolRows(b)
        } else if (arabicOn()) {
            arabicRows(b, lay)
        } else {
            if (numOpen) b.addView(row(lay, rowNumbers, 0f))
            b.addView(row(lay, rowTop, 0f))
            if (lay.name == "Bijoy Com") b.addView(row(lay, rowMid + "OEM1", 0f)) else b.addView(row(lay, rowMid, 0.5f))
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
        var khandaHold: (() -> Unit)? = null
        if (!shift) khandaHold = { commitRaw("\u0983") }
        r2.addView(cornerKey(khanda, khandaCorner, 1f, khandaHold) {
            commitRaw(khanda)
            if (shift && !shiftLock) {
                shift = false
                render()
            }
        })
        r2.addView(spacer(0.5f))
        b.addView(r2)
        val r3 = newRow()
        r3.addView(shiftKey())
        for (c in listOf("(", ")", "-", "+", ":", ";", "\u0964")) r3.addView(cornerKey(c, "", 1f) { commitRaw(c) })
        r3.addView(backKey())
        b.addView(r3)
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

    private fun micClick() {
        if (hideClips) {
            Toast.makeText(this, "পাসওয়ার্ডের ঘরে ভয়েস টাইপ বন্ধ", Toast.LENGTH_SHORT).show()
            return
        }
        if (listening) {
            try {
                recognizer?.stopListening()
            } catch (e: Exception) {
                stopVoice()
            }
            return
        }
        if (checkCallingOrSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "মাইকের অনুমতি দিন, তারপর আবার মাইকে চাপুন", Toast.LENGTH_LONG).show()
            try {
                startActivity(android.content.Intent(this, MicPermissionActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
            }
            return
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "এই ফোনে ভয়েস টাইপ পাওয়া যাচ্ছে না", Toast.LENGTH_LONG).show()
            return
        }
        flushKar()
        startListening()
    }

    private fun startListening() {
        try {
            val old = recognizer
            recognizer = null
            old?.destroy()
            val r = android.speech.SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = r
            r.setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: android.os.Bundle?) {}
                override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                override fun onError(error: Int) {
                    stopVoice()
                    val msg = when (error) {
                        android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                        android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "কিছু শোনা যায়নি"
                        android.speech.SpeechRecognizer.ERROR_NETWORK,
                        android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        android.speech.SpeechRecognizer.ERROR_SERVER -> "ইন্টারনেট সমস্যা"
                        else -> "ভয়েস টাইপ করা যায়নি"
                    }
                    Toast.makeText(this@AvroIME, msg, Toast.LENGTH_SHORT).show()
                }
                override fun onResults(results: android.os.Bundle?) {
                    val list = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                    stopVoice()
                    val t = list?.firstOrNull()
                    if (t != null && t.isNotBlank()) commitRaw(t + " ")
                }
            })
            val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, if (banglaOn) "bn-BD" else "en-US")
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            i.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            listening = true
            render()
            r.startListening(i)
        } catch (e: Exception) {
            stopVoice()
        }
    }

    private fun stopVoice() {
        listening = false
        val r = recognizer
        recognizer = null
        ui.post {
            try {
                r?.destroy()
            } catch (e: Exception) {
            }
        }
        if (isInputViewShown) render()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        if (karPhase == 1) currentInputConnection?.commitText("", 1)
        karPhase = 0
        karKar = null
        if (listening) stopVoice()
    }

    override fun onDestroy() {
        try {
            recognizer?.destroy()
        } catch (e: Exception) {
        }
        recognizer = null
        super.onDestroy()
    }

    private fun togglePin() {
        flushKar()
        pinOpen = !pinOpen
        if (pinOpen) {
            symOpen = false
            readClipboard()
        }
        render()
    }

    private fun savePin() {
        val t = clips.firstOrNull() ?: return
        pins.remove(t)
        pins.add(0, t)
        while (pins.size > 30) pins.removeAt(pins.size - 1)
        savePins()
        render()
    }

    private fun pinInsert(t: String) {
        pinOpen = false
        commitRaw(t)
        render()
    }

    private fun pinBoxRow(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
        val box = TextView(this)
        box.textSize = 15f
        box.setTextColor(th(0xFFEDEDED.toInt()))
        box.setHintTextColor(th(0xFF777777.toInt()))
        box.hint = "\u0995\u09AA\u09BF\u0020\u0995\u09B0\u09BE\u0020\u09B2\u09C7\u0996\u09BE\u0020\u09A8\u09C7\u0987"
        box.text = (clips.firstOrNull() ?: "").replace("\n", " ")
        box.setPadding(dp(10), 0, dp(10), 0)
        box.gravity = Gravity.CENTER_VERTICAL
        box.maxLines = 1
        box.ellipsize = android.text.TextUtils.TruncateAt.END
        box.background = roundShape(th(0xFF2C2C2E.toInt()))
        val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 4f)
        blp.setMargins(dp(2), dp(2), dp(2), dp(2))
        box.layoutParams = blp
        val save = plainKey("\u09B8\u09C7\u09AD", 1.3f, th(0xFF00897B.toInt()), 14f)
        save.setOnClickListener { savePin() }
        l.addView(box)
        l.addView(save)
        return l
    }

    private fun pinListView(): View {
        val listH = dp(150 + (if (arabicOn()) 50 else if (numOpen) 50 else 0) - 44)
        val sv = android.widget.ScrollView(this)
        sv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listH)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        if (pins.isEmpty()) {
            val e = TextView(this)
            e.text = "\u0995\u09BF\u099B\u09C1\u0020\u09AA\u09BF\u09A8\u0020\u0995\u09B0\u09BE\u0020\u09A8\u09C7\u0987"
            e.textSize = 13f
            e.gravity = Gravity.CENTER
            e.setTextColor(th(0xFF9E9E9E.toInt()))
            e.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listH)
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
            t.setTextColor(th(0xFFEDEDED.toInt()))
            t.background = keyDrawable(th(0xFF2C2C2E.toInt()))
            t.isClickable = true
            val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 5f)
            tlp.setMargins(dp(2), dp(2), dp(2), dp(2))
            t.layoutParams = tlp
            t.setOnClickListener { pinInsert(p) }
            val x = plainKey("\u2715", 1f, th(0xFF1E1E20.toInt()), 14f)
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

    private var sym2 = false

    private fun englishSymbolRows(b: LinearLayout) {
        val first = if (sym2) "~`|•√π÷×¶∆" else "1234567890"
        val second = if (sym2) "\$¢€¥^°={}\\" else "@#£_&-+()/"
        val third = if (sym2) "%©®[]<>" else "*\"':;!?"
        b.addView(symKeys(first.map { it.toString() }))
        b.addView(symKeys(second.map { it.toString() }))
        val r3 = newRow()
        val more = plainKey(if (sym2) "?123" else "=\\<", 1.4f, th(0xFF1E1E20.toInt()), 14f)
        onPress(more) {
            sym2 = !sym2
            render()
        }
        r3.addView(more)
        for (c in third) r3.addView(cornerKey(c.toString(), "", 1f) { commitRaw(c.toString()) })
        r3.addView(backKey())
        b.addView(r3)
    }

    private val themes: List<Map<Int, Int>> = listOf(
        emptyMap(),
        mapOf(
            0xFF121212.toInt() to 0xFFE8EAED.toInt(),
            0xFF2C2C2E.toInt() to 0xFFFFFFFF.toInt(),
            0xFF1E1E20.toInt() to 0xFFCFD3D8.toInt(),
            0xFF5A5A5E.toInt() to 0xFFB0B5BC.toInt(),
            0xFFEDEDED.toInt() to 0xFF202124.toInt(),
            0xFFFFD54F.toInt() to 0xFF8A6D00.toInt(),
            0xFFB0B0B0.toInt() to 0xFF5F6368.toInt(),
            0xFF9E9E9E.toInt() to 0xFF5F6368.toInt(),
            0xFF777777.toInt() to 0xFF888888.toInt()
        ),
        mapOf(
            0xFF121212.toInt() to 0xFF0B2A3C.toInt(),
            0xFF2C2C2E.toInt() to 0xFF1F4E6B.toInt(),
            0xFF1E1E20.toInt() to 0xFF163A52.toInt(),
            0xFF5A5A5E.toInt() to 0xFF2E6C91.toInt(),
            0xFFEDEDED.toInt() to 0xFFFFFFFF.toInt(),
            0xFFB0B0B0.toInt() to 0xFFB3D4E6.toInt(),
            0xFF9E9E9E.toInt() to 0xFFB3D4E6.toInt(),
            0xFF00897B.toInt() to 0xFF26A69A.toInt()
        )
    )

    private fun th(c: Int): Int = themes[theme][c] ?: c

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

    private fun shiftKey(): TextView {
        val col = if (shiftLock) th(0xFFF57C00.toInt()) else if (shift) th(0xFF00897B.toInt()) else th(0xFF1E1E20.toInt())
        val sk = plainKey("\u21E7", 1.4f, col, 22f)
        onPress(sk) {
            val now = android.os.SystemClock.uptimeMillis()
            if (shiftLock) {
                shiftLock = false
                shift = false
            } else if (shift && now - lastShiftTap < 500L) {
                shiftLock = true
            } else {
                shift = !shift
            }
            lastShiftTap = now
            render()
        }
        return sk
    }

    private fun lowRow(lay: KeyLayout): LinearLayout {
        val l = newRow()
        l.addView(shiftKey())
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
        var hold: (() -> Unit)? = null
        if (!shift && !alt) {
            val up = charFor(lay, name, 1)
            if (up.isNotEmpty() && up != ch) hold = { typeBangla(up) }
        }
        return cornerKey(disp(ch), corner, w, hold) {
            typeBangla(ch)
            if ((shift && !shiftLock) || alt) {
                if (!shiftLock) shift = false
                alt = false
                render()
            }
        }
    }


    private fun backKey(): TextView {
        val t = plainKey("\u232B", 1.4f, th(0xFF1E1E20.toInt()), 20f)
        t.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    firePending()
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
        val dark = th(0xFF1E1E20.toInt())

        val globe = plainKey("\uD83C\uDF10", 1.3f, dark, 20f)
        onPress(globe) { toggleBangla() }

        val sw = plainKey(if (symOpen) (if (arabicOn()) "\u0623\u0628" else if (banglaOn) "\u0985\u0986" else "ABC") else "123", 1.3f, dark, 14f)
        onPress(sw) {
            flushKar()
            pinOpen = false
            symOpen = !symOpen
            sym2 = false
            render()
        }

        val space = plainKey(if (banglaOn) lay.name else "English", 3.2f, th(0xFF2C2C2E.toInt()), 13f)
        space.setTextColor(th(0xFF9E9E9E.toInt()))
        var spaceDownX = 0f
        var spaceSwiped = false
        space.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    firePending()
                    spaceDownX = e.x
                    spaceSwiped = false
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!spaceSwiped && Math.abs(e.x - spaceDownX) > dp(40)) {
                        spaceSwiped = true
                        ui.post { toggleBangla() }
                    }
                }
            }
            false
        }
        space.setOnClickListener { if (!spaceSwiped) commitRaw(" ") }

        val sh = shift && !symOpen
        val dandaMain = if (banglaOn) "\u0964" else "."
        val dandaCorner = if (banglaOn) "." else "?"
        val dm = if (sh) dandaCorner else dandaMain
        val dc = if (sh || symOpen) "" else dandaCorner
        var dandaHold: (() -> Unit)? = null
        if (!sh && !symOpen) dandaHold = { commitRaw(dandaCorner) }
        val danda = cornerKey(dm, dc, 1f, dandaHold) {
            commitRaw(dm)
            if (shift && !shiftLock) {
                shift = false
                render()
            }
        }

        val enter = plainKey("\u21B5", 1.6f, dark, 22f)
        onPress(enter) {
            flushKar()
            if (stripBlocked()) return@onPress
            if (!sendDefaultEditorAction(true)) currentInputConnection?.commitText("\n", 1)
        }

        if (arabicOn()) {
            l.addView(sw)
            l.addView(globe)
            l.addView(space)
            for (c in listOf("\u060C", ".")) l.addView(cornerKey(c, "", 1f) { commitRaw(c) })
            l.addView(enter)
            return l
        }
        if (banglaOn && lay.name.startsWith("Bijoy")) {
            l.addView(sw)
            l.addView(globe)
            l.addView(space)
            l.addView(charKey(lay, "COMMA", 1f))
            l.addView(charKey(lay, "OEM2", 1f))
            l.addView(enter)
            return l
        }
        l.addView(sw)
        l.addView(globe)
        l.addView(space)
        l.addView(danda)
        l.addView(charKey(lay, "COMMA", 1f))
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
        symOpen = false
        pinOpen = false
        // mode cycle: English -> first layout -> next layout ... -> English
        banglaOn = !banglaOn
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
        (c in '\u0995'..'\u09B9') || c == '\u09DC' || c == '\u09DD' || c == '\u09DF' || c == '\u09CE'

    private fun isLetterUnit(c: String): Boolean =
        c.isNotEmpty() && isBnLetter(c[0]) && (c.length == 1 || (c.length == 2 && c[1] == '\u09BC'))

    private fun flushKar() {
        val k = karKar
        if (k != null && (karPhase == 1 || karPhase == 3)) currentInputConnection?.commitText(k, 1)
        karPhase = 0
        karKar = null
    }

    private val blockedWords = HashSet<String>()

    private fun normWord(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            val t = Character.getType(c)
            if (Character.isLetterOrDigit(c) || t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()) {
                sb.append(Character.toLowerCase(c))
            }
        }
        return sb.toString()
    }

    private fun loadBlockedWords() {
        try {
            assets.open("blocked_words.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val w = normWord(line)
                    if (w.isNotEmpty()) blockedWords.add(w)
                }
            }
        } catch (e: Exception) {
        }
    }

    private fun stripBlocked(): Boolean {
        if (blockedWords.isEmpty()) return false
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(40, 0)?.toString() ?: return false
        val token = before.substring(before.indexOfLast { it.isWhitespace() } + 1)
        if (token.isEmpty() || !blockedWords.contains(normWord(token))) return false
        ic.deleteSurroundingText(token.length, 0)
        Toast.makeText(this, "এই শব্দ লেখা যাবে না", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun commitRaw(s: String) {
        flushKar()
        if (s.isNotEmpty() && !Character.isLetterOrDigit(s[0]) && stripBlocked()) return
        currentInputConnection?.commitText(s, 1)
    }

    private fun typeBangla(ch: String) {
        typeBanglaRaw(ch)
        liveBlock()
    }

    private fun liveBlock() {
        if (blockedWords.isEmpty() || karPhase == 1 || karPhase == 3) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(40, 0)?.toString() ?: return
        val token = before.substring(before.indexOfLast { it.isWhitespace() } + 1)
        if (token.isEmpty()) return
        val n = normWord(token)
        if (n == "x" || !blockedWords.contains(n)) return
        ic.deleteSurroundingText(token.length, 0)
        karPhase = 0
        karKar = null
        Toast.makeText(this, "এই শব্দ লেখা যাবে না", Toast.LENGTH_SHORT).show()
    }

    private fun typeBanglaRaw(ch: String) {
        // BIJOY_ORDER
        // VOWEL_G_ONLY
        val ic = currentInputConnection ?: return
        val kar = karKar
        if (kar != null && karPhase == 1) {
            if (isLetterUnit(ch)) {
                ic.commitText(ch + kar, 1)
                karPhase = 2
                return
            }
            flushKar()
        } else if (kar != null && karPhase == 2) {
            if (ch.startsWith("\u09CD")) {
                if (ch.length == 1 && layouts.isNotEmpty() && layouts[current].name.startsWith("Bijoy")) {
                    ic.commitText(ch, 1)
                    karPhase = 4
                    return
                }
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
        } else if (kar != null && karPhase == 4) {
            val v4 = karToVowel[ch]
            if (v4 != null) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(v4, 1)
                karPhase = 0
                karKar = null
                return
            }
            if (isLetterUnit(ch)) {
                ic.deleteSurroundingText(2, 0)
                ic.commitText("\u09CD" + ch + kar, 1)
                karPhase = 2
                return
            }
            karPhase = 0
            karKar = null
        } else if (kar != null && karPhase == 3) {
            val v3 = if (layouts.isNotEmpty() && layouts[current].name.startsWith("Bijoy")) karToVowel[ch] else null
            if (v3 != null) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(kar + v3, 1)
                karPhase = 0
                karKar = null
                return
            }
            if (isLetterUnit(ch)) {
                ic.commitText(ch + kar, 1)
                karPhase = 2
                return
            }
            flushKar()
        }

        val before1 = ic.getTextBeforeCursor(1, 0)
        val prev: Char? = if (before1 != null && before1.isNotEmpty()) before1[0] else null
        val isPre = layouts.isNotEmpty() && layouts[current].name.startsWith("Bijoy") && (ch == "\u09BF" || ch == "\u09C7" || ch == "\u09C8")
        if (isPre && prev != '\u09CD') {
            karKar = ch
            karPhase = 1
            ic.setComposingText("\u25CC" + ch, 1)
            return
        }
        val vowel = karToVowel[ch]
        if (vowel != null) {
            val b2 = ic.getTextBeforeCursor(2, 0)
            val preKarBefore = b2 != null && b2.length == 2 && (b2[0] == '\u09BF' || b2[0] == '\u09C7' || b2[0] == '\u09C8')
            if (prev == '\u09CD' && !(layouts.isNotEmpty() && layouts[current].name.startsWith("Bijoy") && preKarBefore)) {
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
        sd.addState(intArrayOf(android.R.attr.state_pressed), shape(th(0xFF90A4AE.toInt())))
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
