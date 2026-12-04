package com.hader.attendance
import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.Gravity

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 48, 32, 48)
            setBackgroundColor(Color.rgb(18, 61, 101))
        }
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, 12, 0, 12)
        }
        root.addView(label("حاضر | HADER", 32f))
        root.addView(label("نظام التحضير الذكي دون إنترنت", 20f))
        root.addView(label("الإصدار التجريبي 0.1.0 — اختبار البناء فقط", 16f))
        setContentView(root)
    }
}
