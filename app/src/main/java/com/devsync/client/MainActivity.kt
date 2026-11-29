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
import java.io.PrintWriter
import java.io.StringWriter

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var diag: TextView
    private var code: String = ""
    private val reqCapture = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("devsync", Context.MODE_PRIVATE)
        SyncStatus.persist = { s -> try { prefs.edit().putString("laststatus", s).apply() } catch (_: Exception) {} }
        val defHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                prefs.edit().putString("lastcrash", "at [" + SyncStatus.text + "]\n" + sw.toString().take(1800)).apply()
            } catch (_: Exception) {}
            defHandler?.uncaughtException(t, e)
        }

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
        val update = Button(this).apply { text = "Check for update"; setPadding(0, 24, 0, 0) }
        update.setOnClickListener {
            Updater.checkAndUpdate(this) { s -> runOnUiThread { status.text = s } }
        }
        val version = TextView(this).apply { text = "Build " + Updater.currentCode(this@MainActivity); textSize = 11f; setPadding(0, 8, 0, 0) }
        diag = TextView(this).apply {
            textSize = 11f
            setPadding(0, 48, 0, 0)
            setTextIsSelectable(true)
        }
        root.addView(title)
        root.addView(codeView)
        root.addView(start)
        root.addView(status)
        root.addView(update)
        root.addView(version)
        root.addView(diag)
        setContentView(root)

        val crash = prefs.getString("lastcrash", null)
        val last = prefs.getString("laststatus", null)
        diag.text = when {
            crash != null -> "PREVIOUS CRASH:\n" + crash
            last != null -> "Previous run last reached: " + last
            else -> ""
        }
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
            try { getSharedPreferences("devsync", Context.MODE_PRIVATE).edit().remove("lastcrash").apply() } catch (_: Exception) {}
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
