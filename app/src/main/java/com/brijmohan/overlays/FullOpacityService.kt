package com.brijmohan.overlays

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/** Only hosts the overlay window. It reads no events or screen content. */
class FullOpacityService : AccessibilityService() {
    companion object { var instance: FullOpacityService? = null }
    override fun onServiceConnected() { instance = this; OverlayService.current?.sync() }
    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        OverlayService.current?.sync()
        return false
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
