package com.xeno.soundboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Gaming mode service: floating panel + Free Fire / MAX foreground
 * detection via UsageStats (when Usage Access is granted). When the
 * game comes to foreground the panel auto-expands once; when the user
 * leaves the game it minimizes back to the bubble.
 */
class OverlayService : Service() {
    private var panel: OverlayPanel? = null
    private val handler = Handler(Looper.getMainLooper())
    private var gameWasForeground = false
    private var polling = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (panel == null) panel = OverlayPanel(this).also { it.show() }
        if (intent?.getBooleanExtra("gaming", false) == true) {
            panel?.expand()
        }
        startPolling()
        return START_STICKY
    }

    private fun startForegroundNotification() {
        try {
            val channelId = "xeno_sound_pro_gaming"
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        channelId, "XENO SOUND PRO Gaming",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
            val notification = Notification.Builder(this, channelId)
                .setContentTitle("XENO SOUND PRO")
                .setContentText("Gaming panel চালু আছে")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(7101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(7101, notification)
            }
        } catch (_: Exception) {
            // Foreground promotion can fail on some OEM builds; panel still works.
        }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.post(object : Runnable {
            override fun run() {
                if (!polling) return
                try {
                    val fg = GameDetect.foregroundPackage(this@OverlayService)
                    val gameFg = GameDetect.isFreeFirePackage(fg)
                    if (gameFg && !gameWasForeground) {
                        panel?.expand()
                    } else if (!gameFg && gameWasForeground && fg != null &&
                        fg != packageName
                    ) {
                        panel?.minimize()
                    }
                    gameWasForeground = gameFg
                } catch (_: Exception) {}
                handler.postDelayed(this, 2000)
            }
        })
    }

    override fun onDestroy() {
        polling = false
        handler.removeCallbacksAndMessages(null)
        panel?.hide(); panel = null
        super.onDestroy()
    }
}
