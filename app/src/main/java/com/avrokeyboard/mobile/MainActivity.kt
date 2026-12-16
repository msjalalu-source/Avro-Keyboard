package com.avrokeyboard.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val layoutTitles = listOf("\u099C\u09BE\u09A4\u09C0\u09AF\u09BC", "\u09AC\u09BF\u099C\u09AF\u09BC", "\u09AC\u09BF\u099C\u09AF\u09BC \u0995\u09AE", "\u0986\u09B0\u09AC\u09BF")
    private val themeTitles = listOf("\u0997\u09BE\u09A2\u09BC", "\u09B9\u09BE\u09B2\u0995\u09BE", "\u09A8\u09C0\u09B2")
    private val themeBg = intArrayOf(0xFF2C2C2E.toInt(), 0xFFFFFFFF.toInt(), 0xFF1F4E6B.toInt())
    private val themeFg = intArrayOf(0xFFEDEDED.toInt(), 0xFF202124.toInt(), 0xFFFFFFFF.toInt())
    private val layoutBtns = ArrayList<Button>()
    private val themeBtns = ArrayList<Button>()
    private val layoutIdx = IntArray(4)

    private fun sectionLabel(text: String): TextView {
        val v = TextView(this)
        v.text = text
        v.textSize = 18f
        v.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
        return v
    }

    private fun refreshSettings() {
        val sp = getSharedPreferences("avro", MODE_PRIVATE)
        val cur = sp.getInt("layout", 0)
        val th = sp.getInt("theme", 0)
        for (i in 0 until layoutBtns.size) layoutBtns[i].text = (if (cur == layoutIdx[i]) "\u2713 " else "") + layoutTitles[i]
        for (i in 0 until themeBtns.size) themeBtns[i].text = (if (th == i) "\u2713 " else "") + themeTitles[i]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad, pad, pad)

        val info = TextView(this)
        info.text = "Avro Mobile\n\n১. প্রথম বাটন চেপে কিবোর্ডটি চালু করুন।\n২. দ্বিতীয় বাটন চেপে এই কিবোর্ড বেছে নিন।\n৩. নিচের ঘরে টাইপ করে দেখুন।\n\nফিজিক্যাল কিবোর্ডে:\nLeft Alt + Space = মোড বদল (English / লেআউট)\n"
        info.textSize = 16f

        val b1 = Button(this)
        b1.text = "1. Enable keyboard"
        b1.setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }

        val b2 = Button(this)
        b2.text = "2. Choose keyboard"
        b2.setOnClickListener {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }

        val test = EditText(this)
        test.hint = "Type here to test"

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        box.addView(info, lp)
        box.addView(b1, lp)
        box.addView(b2, lp)
        val files = assets.list("layouts")?.filter { it.endsWith(".json") }?.sorted() ?: emptyList()
        layoutIdx[0] = files.indexOfFirst { it.contains("jatiya") }.coerceAtLeast(0)
        layoutIdx[1] = files.indexOfFirst { it == "bijoy.json" }.coerceAtLeast(0)
        layoutIdx[2] = files.indexOfFirst { it == "zbijoy_com.json" }.coerceAtLeast(0)

        layoutIdx[3] = files.indexOfFirst { it == "zz_arabic.json" }.coerceAtLeast(0)

        box.addView(sectionLabel("\u09B2\u09C7\u0986\u0989\u099F"), lp)
        val lrow = LinearLayout(this)
        lrow.orientation = LinearLayout.HORIZONTAL
        for (i in 0 until 4) {
            val bt = Button(this)
            bt.setOnClickListener {
                getSharedPreferences("avro", MODE_PRIVATE).edit().putInt("layout", layoutIdx[i]).apply()
                refreshSettings()
            }
            layoutBtns.add(bt)
            lrow.addView(bt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(lrow, lp)

        box.addView(sectionLabel("\u09A5\u09BF\u09AE"), lp)
        val trow = LinearLayout(this)
        trow.orientation = LinearLayout.HORIZONTAL
        for (i in 0 until 3) {
            val bt = Button(this)
            val g = android.graphics.drawable.GradientDrawable()
            g.setColor(themeBg[i])
            g.setStroke(3, 0xFF888888.toInt())
            g.cornerRadius = 16f
            bt.background = g
            bt.setTextColor(themeFg[i])
            bt.setOnClickListener {
                getSharedPreferences("avro", MODE_PRIVATE).edit().putInt("theme", i).apply()
                refreshSettings()
            }
            themeBtns.add(bt)
            trow.addView(bt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(trow, lp)
        refreshSettings()

        box.addView(test, lp)
        val credit = TextView(this)
        credit.text = "Made by MD JALAL UDDIN"
        credit.textSize = 13f
        credit.gravity = android.view.Gravity.END
        credit.setPadding(0, pad, 0, 0)
        box.addView(credit, lp)
        val sv = android.widget.ScrollView(this)
        sv.addView(box)
        setContentView(sv)
    }
}
