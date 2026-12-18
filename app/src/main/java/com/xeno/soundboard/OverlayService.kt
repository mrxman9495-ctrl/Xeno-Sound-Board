package com.xeno.soundboard

import android.app.Service
import android.content.Intent
import android.os.IBinder

class OverlayService : Service() {
    private var panel: OverlayPanel? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (panel == null) panel = OverlayPanel(this).also { it.show() }
        return START_STICKY
    }
    override fun onDestroy() {
        panel?.hide(); panel = null
        super.onDestroy()
    }
}
