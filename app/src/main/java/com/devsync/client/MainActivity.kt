package com.devsync.client

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var code: String = ""
    private val reqCapture = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        code = buildString { repeat(6) { append(chars[kotlin.random.Random.nextInt(chars.length)]) } }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        val title = TextView(this).apply { text = "Device Sync"; textSize = 22f }
        val codeView = TextView(this).apply { text = "Code: $code"; textSize = 20f; setPadding(0, 32, 0, 32) }
        status = TextView(this).apply { text = "Idle" }
        val start = Button(this).apply { text = "Start" }
        start.setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) {
                try { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2) } catch (_: Exception) {}
            }
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), reqCapture)
        }
        root.addView(title)
        root.addView(codeView)
        root.addView(start)
        root.addView(status)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        SyncStatus.listener = { s -> runOnUiThread { status.text = s } }
        status.text = SyncStatus.text
    }

    override fun onPause() {
        super.onPause()
        SyncStatus.listener = null
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqCapture && resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, CaptureService::class.java)
                .putExtra("resultCode", resultCode)
                .putExtra("data", data)
                .putExtra("code", code)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
            SyncStatus.set("Running. Enter code $code on the console.")
        } else {
            SyncStatus.set("Screen capture permission denied.")
        }
    }
}
