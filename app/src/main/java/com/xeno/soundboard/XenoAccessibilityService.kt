package com.xeno.soundboard

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility is used ONLY to show the floating sound panel and to
 * detect when Free Fire / Free Fire MAX comes to the foreground so the
 * panel can auto-expand. It does not read screen content, auto-click,
 * or run macros.
 */
class XenoAccessibilityService : AccessibilityService() {
    private var panel: OverlayPanel? = null
    private var gameWasForeground = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (panel == null) panel = OverlayPanel(this).also { it.show() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val gameFg = GameDetect.isFreeFirePackage(pkg)
        if (gameFg && !gameWasForeground) {
            if (panel == null) panel = OverlayPanel(this).also { it.show() }
            panel?.expand()
        } else if (!gameFg && gameWasForeground && pkg != packageName &&
            pkg != "com.android.systemui"
        ) {
            panel?.minimize()
        }
        if (pkg != "com.android.systemui") gameWasForeground = gameFg
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        panel?.hide(); panel = null
        super.onDestroy()
    }
}
