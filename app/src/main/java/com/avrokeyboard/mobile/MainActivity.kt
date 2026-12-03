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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad, pad, pad)

        val info = TextView(this)
        info.text = "Avro Mobile\n\n১. প্রথম বাটন চেপে কিবোর্ডটি চালু করুন।\n২. দ্বিতীয় বাটন চেপে এই কিবোর্ড বেছে নিন।\n৩. নিচের ঘরে টাইপ করে দেখুন।\n\nফিজিক্যাল কিবোর্ডে:\nLeft Alt + Space = বাংলা/ইংরেজি পরিবর্তন\nLeft Alt + L = লেআউট পরিবর্তন\n"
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
        box.addView(test, lp)
        setContentView(box)
    }
}
