package com.devsync.client

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject

class InputService : AccessibilityService() {

    companion object {
        var instance: InputService? = null
    }

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun w() = resources.displayMetrics.widthPixels
    private fun h() = resources.displayMetrics.heightPixels

    fun handle(o: JSONObject) {
        when (o.optString("t")) {
            "tap" -> tap((o.optDouble("x") * w()).toFloat(), (o.optDouble("y") * h()).toFloat())
            "swipe" -> swipe(
                (o.optDouble("x1") * w()).toFloat(), (o.optDouble("y1") * h()).toFloat(),
                (o.optDouble("x2") * w()).toFloat(), (o.optDouble("y2") * h()).toFloat(),
                o.optLong("ms", 200)
            )
            "btn" -> button(o.optString("name"))
            "text" -> typeText(o.optString("s"))
            "key" -> key(o.optString("code"))
        }
    }

    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val dur = ms.coerceIn(20L, 2000L)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, dur))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun button(name: String) {
        when (name) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "power" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            "volup" -> vol(AudioManager.ADJUST_RAISE)
            "voldown" -> vol(AudioManager.ADJUST_LOWER)
        }
    }

    private fun vol(dir: Int) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
    }

    private fun typeText(s: String) {
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val existing = node.text?.toString() ?: ""
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, existing + s)
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun key(code: String) {
        if (code != "DEL") return
        val node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val t = node.text?.toString() ?: ""
        if (t.isEmpty()) return
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t.dropLast(1))
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
