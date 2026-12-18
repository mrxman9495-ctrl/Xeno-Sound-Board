package com.xeno.soundboard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility is used ONLY to detect when Free Fire / Free Fire MAX
 * comes to the foreground so the panel can auto-expand. It does not
 * read screen content, auto-click, or run macros.
 *
 * v2.2 fix: it no longer shows the bubble just because the service is
 * connected (that made the X impossible to turn off). It only shows
 * the panel while PanelState is enabled (user turned Gaming Panel ON
 * in the app) and the game is in the foreground. Panel OFF clears
 * PanelState, so nothing resurrects the bubble until the user turns
 * it on again inside the app.
 */
class XenoAccessibilityService : AccessibilityService() {
    private var panel: OverlayPanel? = null
    private var gameWasForeground = false
    private val gateHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingClose: Runnable? = null

    companion object {
        @Volatile var instance: XenoAccessibilityService? = null
        // Glip-style mic gate: real mic is captured only while a gaming
        // session is active (Free Fire foreground or panel enabled).
        @Volatile var gameForeground: Boolean = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        TerminalLog.add("Accessibility: CONNECTED (mic gate ready, game detect ON)")
        // Do NOT auto-show the bubble on connect.
    }

    fun hidePanel() {
        panel?.hide(); panel = null
    }

    private fun closeEverything() {
        PanelState.setEnabled(this, false)
        hidePanel()
        SoundEngine.stop()
        OverlayService.instance?.stopPanelAndSelf()
        try { stopService(Intent(this, OverlayService::class.java)) } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val gameFg = GameDetect.isFreeFirePackage(pkg)
        if (!PanelState.isEnabled(this)) {
            // Panel is OFF: make sure no bubble of ours is left behind.
            if (panel != null) hidePanel()
            gameWasForeground = gameFg
            return
        }
        if (gameFg && !gameWasForeground) {
            // Single panel: if OverlayService is running it owns the panel;
            // never create a second one here (v3.4 duplicate panel fix).
            val svc = OverlayService.instance
            if (svc != null) {
                hidePanel()
                svc.expandPanel()
            } else {
                if (panel == null) {
                    panel = OverlayPanel(this) { closeEverything() }.also { it.show() }
                }
                panel?.expand()
            }
        } else if (!gameFg && gameWasForeground && pkg != packageName &&
            pkg != "com.android.systemui"
        ) {
            if (PadStore.boolPref(this, "stop_on_exit", true)) SoundEngine.stop()
            if (!PadStore.boolPref(this, "pin_panel", false)) {
                panel?.minimize()
                OverlayService.instance?.minimizePanel()
            }
        }
        // v4.5 gate anti-flap: overlay/systemui/keyboard/own windows must
        // not flip the gate; OPEN instantly on game, CLOSE only after
        // 3s stable non-game foreground.
        if (pkg == "com.android.systemui" || pkg == packageName ||
            pkg.contains("inputmethod") || pkg.contains("keyboard")) return
        if (gameFg) {
            pendingClose?.let { gateHandler.removeCallbacks(it) }; pendingClose = null
            if (!gameWasForeground) TerminalLog.add(
                "Accessibility: Free Fire foreground - mic gate OPEN (voice + clips)")
            gameWasForeground = true; gameForeground = true
        } else if (gameWasForeground && pendingClose == null) {
            val r = Runnable {
                pendingClose = null
                gameWasForeground = false; gameForeground = false
                TerminalLog.add("Accessibility: game left foreground - mic gate CLOSED")
            }
            pendingClose = r
            gateHandler.postDelayed(r, 3000)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        gameForeground = false
        TerminalLog.add("Accessibility: disconnected - mic gate CLOSED")
        hidePanel()
        if (instance === this) instance = null
        super.onDestroy()
    }
}
