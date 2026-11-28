package com.devsync.client

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        val title = TextView(this).apply {
            text = "Device Sync"
            textSize = 22f
        }
        val code = TextView(this).apply {
            text = "Code: ------"
            textSize = 18f
            setPadding(0, 32, 0, 32)
        }
        val status = TextView(this).apply { text = "Idle" }
        val start = Button(this).apply { text = "Start" }
        start.setOnClickListener {
            status.text = "Pipeline not wired yet (build check)"
        }
        root.addView(title)
        root.addView(code)
        root.addView(start)
        root.addView(status)
        setContentView(root)
    }
}
