package com.xeno.soundboard

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Floating button + pad panel. Overlay shortcut only: no auto-click/macro. */
class OverlayPanel(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubble: TextView? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    fun show() {
        if (bubble != null) return
        val b = TextView(ctx).apply {
            text = "♪"
            textSize = 24f
            setTextColor(0xFF0A0F1E.toInt())
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFC94D.toInt())
                setStroke(3, 0xFF22D3EE.toInt())
            }
        }
        val size = (56 * ctx.resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24; y = 320
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt(); val dy = (e.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 12) moved = true
                    params.x = startX + dx; params.y = startY + dy
                    try { wm.updateViewLayout(b, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) togglePanel()
                    true
                }
                else -> false
            }
        }
        bubble = b; bubbleParams = params
        try { wm.addView(b, params) } catch (_: Exception) {}
    }

    private fun togglePanel() {
        if (panel != null) { hidePanel(); return }
        val pads = PadStore.load(ctx)
        val vol = PadStore.volume(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                cornerRadius = 36f
                setColor(0xF20B1226.toInt())
                setStroke(2, 0xFF22D3EE.toInt())
            }
        }
        root.addView(TextView(ctx).apply {
            text = "XENO Sound Board"
            setTextColor(0xFFFFC94D.toInt()); textSize = 17f
            setPadding(0, 0, 0, 14)
        })
        val grid = GridLayout(ctx).apply { columnCount = 3 }
        for (pad in pads) {
            val btn = Button(ctx).apply {
                text = pad.name
                setTextColor(Color.WHITE); textSize = 12f
                isAllCaps = false
                background = GradientDrawable().apply {
                    cornerRadius = 24f
                    setColor(PadStore.colors[pad.color % PadStore.colors.size])
                    setStroke(2, 0xFF22D3EE.toInt())
                }
                setOnClickListener { SoundEngine.play(ctx, pad, vol) }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = (104 * ctx.resources.displayMetrics.density).toInt()
                height = (64 * ctx.resources.displayMetrics.density).toInt()
                setMargins(6, 6, 6, 6)
            }
            grid.addView(btn, lp)
        }
        root.addView(ScrollView(ctx).apply { addView(grid) })
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(ctx).apply {
            text = "⏹ Stop"; isAllCaps = false
            setOnClickListener { SoundEngine.stop() }
        })
        row.addView(Button(ctx).apply {
            text = "✕ বন্ধ Close"; isAllCaps = false
            setOnClickListener { hidePanel() }
        })
        root.addView(row)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleParams?.x ?: 24
            y = (bubbleParams?.y ?: 320) + 140
        }
        panel = root
        try { wm.addView(root, params) } catch (_: Exception) {}
    }

    private fun hidePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
    }

    fun hide() {
        hidePanel()
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
    }
}
