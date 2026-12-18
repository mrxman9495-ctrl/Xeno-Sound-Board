package com.xeno.soundboard

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility is used ONLY to show the floating sound-pad overlay over
 * games. It does not read screen content, auto-click, or run macros.
 */
class XenoAccessibilityService : AccessibilityService() {
    private var panel: OverlayPanel? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (panel == null) panel = OverlayPanel(this).also { it.show() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally ignored: overlay shortcut only.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        panel?.hide(); panel = null
        super.onDestroy()
    }
}
