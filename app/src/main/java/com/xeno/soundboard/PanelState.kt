package com.xeno.soundboard

import android.content.Context

/**
 * Single source of truth for whether the floating panel is allowed.
 * OFF means OFF everywhere: OverlayService and the Accessibility
 * service must not (re)show the bubble until the user turns the
 * gaming panel on again from inside the app.
 */
object PanelState {
    private const val PREFS = "xeno_panel_state"
    private const val KEY_ENABLED = "panel_enabled"

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}
