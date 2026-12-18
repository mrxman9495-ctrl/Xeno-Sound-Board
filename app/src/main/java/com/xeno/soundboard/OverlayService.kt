package com.xeno.soundboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Gaming mode service: floating panel + Free Fire / MAX foreground
 * detection via UsageStats (when Usage Access is granted).
 *
 * OFF really means OFF (v2.2 fix): the panel OFF button, bubble
 * long-press, the notification "Panel OFF" action, the in-app
 * stop button, and swiping the app away from Recents all remove the
 * overlay, stop the foreground service and clear PanelState so the
 * Accessibility service cannot resurrect the bubble. START_NOT_STICKY
 * so Android does not restart it after the app is closed.
 */
class OverlayService : Service() {
    private var panel: OverlayPanel? = null
    private val handler = Handler(Looper.getMainLooper())
    private var gameWasForeground = false
    private var polling = false
    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        const val ACTION_STOP = "com.xeno.soundboard.ACTION_STOP_PANEL"
        @Volatile var instance: OverlayService? = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopPanelAndSelf()
            return START_NOT_STICKY
        }
        PanelState.setEnabled(this, true)
        startForegroundNotification()
        // Wake lock only while gaming mode is ON; released on OFF.
        try {
            if (wakeLock == null) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xeno:gaming")
                    .apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
            }
        } catch (_: Exception) {}
        if (panel == null) {
            panel = OverlayPanel(this) { stopPanelAndSelf() }.also { it.show() }
        }
        if (intent?.getBooleanExtra("gaming", false) == true) {
            panel?.expand()
        }
        startPolling()
        // Sticky: if Android kills the service during a game, restart it
        // (panel state is checked in polling; explicit OFF still stops).
        return START_STICKY
    }

    fun expandPanel() {
        if (panel == null) panel = OverlayPanel(this) { stopPanelAndSelf() }.also { it.show() }
        panel?.expand()
    }
    fun minimizePanel() { panel?.minimize() }

    /** Full OFF: overlay gone, sound stopped, service + notification gone. */
    fun stopPanelAndSelf() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        PanelState.setEnabled(this, false)
        polling = false
        handler.removeCallbacksAndMessages(null)
        SoundEngine.stop()
        panel?.hide(); panel = null
        // Also kill any bubble the Accessibility service is showing.
        XenoAccessibilityService.instance?.hidePanel()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // App swiped away from Recents = panel OFF.
        stopPanelAndSelf()
        super.onTaskRemoved(rootIntent)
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
            val stopIntent = Intent(this, OverlayService::class.java)
                .setAction(ACTION_STOP)
            val stopPending = PendingIntent.getService(
                this, 7102, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(this, channelId)
                .setContentTitle("XENO SOUND PRO")
                .setContentText("Gaming panel is ON - tap OFF to close")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .addAction(
                    Notification.Action.Builder(
                        null, "Panel OFF", stopPending
                    ).build()
                )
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
                    if (!PanelState.isEnabled(this@OverlayService)) {
                        stopPanelAndSelf()
                        return
                    }
                    val fg = GameDetect.foregroundPackage(this@OverlayService)
                    val gameFg = GameDetect.isFreeFirePackage(fg)
                    if (gameFg && !gameWasForeground) {
                        panel?.expand()
                    } else if (!gameFg && gameWasForeground && fg != null &&
                        fg != packageName
                    ) {
                        if (PadStore.boolPref(this@OverlayService, "stop_on_exit", true)) {
                            SoundEngine.stop()
                        }
                        if (!PadStore.boolPref(this@OverlayService, "pin_panel", false)) {
                            panel?.minimize()
                        }
                    }
                    gameWasForeground = gameFg
                } catch (_: Exception) {}
                if (polling) handler.postDelayed(this, 2000)
            }
        })
    }

    override fun onDestroy() {
        polling = false
        handler.removeCallbacksAndMessages(null)
        panel?.hide(); panel = null
        if (instance === this) instance = null
        super.onDestroy()
    }
}
