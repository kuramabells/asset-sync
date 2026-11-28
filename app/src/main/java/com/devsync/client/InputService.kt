package com.devsync.client

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Injects taps, swipes and system buttons on behalf of the console.
 * Gesture dispatch is wired in a later step; this registers the service
 * so the toggle is available under Settings > Accessibility.
 */
class InputService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
