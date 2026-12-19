package com.xeno.soundboard

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.ImageView
import android.graphics.Outline
import android.view.ViewOutlineProvider

/**
 * Floating gaming panel: draggable bubble, expandable/minimizable panel,
 * category chips, favorites, landscape-aware width.
 * Overlay shortcut only: no auto-click, macro or game modification.
 */
class OverlayPanel(private val ctx: Context, private val onCloseRequest: () -> Unit = {}) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubble: View? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var selectedCategory: String = Categories.ALL
    private var gridRef: GridLayout? = null

    private val neon = 0xFFFF7A00.toInt()
    private val deepRed = 0xFFB71C1C.toInt()
    private val graphite = 0xF20A0E18.toInt()

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    companion object {
        // Single panel instance guard (v3.4): OverlayService and the
        // Accessibility service each created their own panel, so two
        // panels overlapped in game. Only one may exist at a time.
        @Volatile private var active: OverlayPanel? = null
    }

    fun show() {
        val prev = active
        if (prev != null && prev !== this) prev.hide()
        active = this
        if (bubble != null) return
        // v4.6: NO round ball, NO plain text. Premium XENO logo tab
        // (user's own logo) pinned top-center, out of the middle of the
        // game. Tap only opens the window; never auto-opens.
        val logoShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(0f,0f,0f,0f,dp(12).toFloat(),dp(12).toFloat(),dp(12).toFloat(),dp(12).toFloat())
            setColor(0xF20A0E18.toInt())
            setStroke(dp(1), neon)
        }
        val b = android.widget.FrameLayout(ctx).apply {
            background = logoShape
            elevation = dp(8).toFloat()
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12).toFloat())
                }
            }
            contentDescription = "XENO SOUND PRO - tap to open"
            setOnClickListener { togglePanel() }
            setOnLongClickListener { closeFully(); true }
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.xeno_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT)
            })
        }
        val params = WindowManager.LayoutParams(
            dp(84), dp(32), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0; y = 0
        }
        bubble = b; bubbleParams = params
        try { wm.addView(b, params) } catch (_: Exception) {}
    }

    /** v4.5: game foreground only shows the top XENO tab.
     *  Window opens ONLY when user taps the tab. */
    fun expand() {
        if (bubble == null) show()
    }

    fun minimize() = hidePanel()

    private fun togglePanel() {
        if (panel != null) { hidePanel(); return }
        buildPanel()
    }

    private fun buildPanel() {
        val metrics = ctx.resources.displayMetrics
        val landscape = metrics.widthPixels > metrics.heightPixels
        val compact = PadStore.boolPref(ctx, "panel_compact", true)
        val panelWidth = if (landscape)
            minOf((metrics.widthPixels * if (compact) 0.58f else 0.72f).toInt(), dp(680))
        else
            minOf((metrics.widthPixels * if (compact) 0.92f else 0.98f).toInt(), dp(520))
        val maxGridHeight = (metrics.heightPixels * if (landscape) 0.52f else 0.42f).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            background = ChamferDrawable(ctx.resources.displayMetrics.density,
                0xF81C0B06.toInt(), 0xF8080303.toInt(), neon, 20f)
            elevation = dp(16).toFloat()
            alpha = PadStore.intPref(ctx, "panel_opacity", 95).coerceIn(30, 100) / 100f
            rotation = -1.2f // portal slanted frame
        }

        // Header: drag handle + title + stop/minimize/close
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { setMargins(0, 0, dp(8), 0) }
        })
        val brand = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        brand.addView(portalTitle(ctx, "XENO", 20f))
        brand.addView(portalLabel(ctx, "SOUND PRO", 8f, neon, bold = true).apply {
            letterSpacing = 0.42f
        })
        header.addView(brand)
        fun headBtn(label: String, action: () -> Unit): Button = Button(ctx).apply {
            text = label; isAllCaps = false; textSize = 13f
            setTextColor(Color.WHITE)
            background = ChamferDrawable(ctx.resources.displayMetrics.density,
                0xE61C0B06.toInt(), 0xE6080303.toInt(), neon, 9f, glow = false)
            setPadding(dp(10), dp(2), dp(10), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)
            ).apply { setMargins(dp(4), 0, 0, 0) }
            setOnClickListener { action() }
        }
        header.addView(TextView(ctx).apply {
            text = when {
                VirtualMicEngine.routeActive -> "MIC: ACTIVE"
                VirtualMicEngine.running -> "MIC: REGISTERED"
                RootManager.injectEnabled(ctx) -> "MIC: NOT ACTIVE"
                RootManager.rootGranted(ctx) && RootManager.lastCompatible(ctx) -> "MIC: READY"
                RootManager.experimentalRouteOn(ctx) -> "MIC: EXP ON"
                RootManager.rootGranted(ctx) -> "MIC: TAP INJECT"
                else -> "MIC: SPEAKER"
            }
            textSize = 10f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (VirtualMicEngine.routeActive) 0xFF2EE66B.toInt() else 0xFFFFC400.toInt())
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat(); setColor(0xCC0A1A33.toInt()); setStroke(dp(1), deepRed)
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), 0, dp(4), 0) }
        })
        header.addView(headBtn("—") { minimize() })
        header.addView(Button(ctx).apply {
            text = "OFF"; isAllCaps = false; textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = SlantButtonDrawable(ctx.resources.displayMetrics.density,
                intArrayOf(0xFF7A0E0E.toInt(), 0xFFB71C1C.toInt(), 0xFF5E0A0A.toInt()))
            setPadding(dp(14), dp(2), dp(14), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)
            ).apply { setMargins(dp(4), 0, 0, 0) }
            setOnClickListener { closeFully() }
        })
        root.addView(header)


        // Category chips like reference (functional filter)
        val chipRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(6))
        }
        val chipCats = listOf(
            "All" to Categories.ALL, "Funny" to "Bangla Funny Clips",
            "Memes" to "Dipjol-Style Viral Meme", "Voice" to "My Clips",
            "Favorites" to Categories.FAVORITES
        )
        for ((short, stored) in chipCats) {
            val selected = selectedCategory == stored
            chipRow.addView(Button(ctx).apply {
                text = short; isAllCaps = false; textSize = 10f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
                setTextColor(Color.WHITE)
                background = if (selected) SlantButtonDrawable(ctx.resources.displayMetrics.density)
                    else ChamferDrawable(ctx.resources.displayMetrics.density,
                        0xE61C0B06.toInt(), 0xE6080303.toInt(), 0xFF8B3A1D.toInt(), 8f, glow = false)
                layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f)
                    .apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener {
                    selectedCategory = stored
                    hidePanel(); buildPanel()
                }
            })
        }
        root.addView(chipRow)
        val grid = GridLayout(ctx).apply { columnCount = 3 }
        gridRef = grid
        val scroll = ScrollView(ctx).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxGridHeight
            )
        }
        root.addView(scroll)
        refreshGrid()

        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        footer.addView(TextView(ctx).apply {
            text = "VOL"; setTextColor(neon); textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        })
        footer.addView(SeekBar(ctx).apply {
            max = 100; progress = (PadStore.volume(ctx) * 100).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(neon)
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setVolume(ctx, p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        footer.addView(Button(ctx).apply {
            text = if (RootManager.injectEnabled(ctx) || VirtualMicEngine.running) "INJECT ON" else "INJECT OFF"
            isAllCaps = false; textSize = 11f
            typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            background = ChamferDrawable(ctx.resources.displayMetrics.density,
                0xE61C0B06.toInt(), 0xE6080303.toInt(), neon, 8f, glow = false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)
            ).apply { setMargins(dp(4), 0, dp(4), 0) }
            setOnClickListener {
                val enable = !(RootManager.injectEnabled(ctx) || VirtualMicEngine.running)
                isEnabled = false
                text = if (enable) "STARTING..." else "STOPPING..."
                Thread {
                    val result = RootManager.inject(ctx, enable) { line -> android.util.Log.i("XENO_INJECT", line) }
                    post {
                        isEnabled = true
                        text = if (VirtualMicEngine.running || RootManager.injectEnabled(ctx)) "INJECT ON" else "INJECT OFF"
                        android.widget.Toast.makeText(ctx, result, android.widget.Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        })
        footer.addView(Button(ctx).apply {
            text = "STOP ALL"; isAllCaps = false; textSize = 12f
            typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            background = SlantButtonDrawable(ctx.resources.displayMetrics.density,
                intArrayOf(0xFF7A0E0E.toInt(), 0xFFD81F1F.toInt(), 0xFF5E0A0A.toInt()))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)
            ).apply { setMargins(dp(6), 0, dp(6), 0) }
            setOnClickListener { SoundEngine.stop(); refreshGrid() }
        })
        footer.addView(CheckBox(ctx).apply {
            text = "Pin"; setTextColor(Color.WHITE); textSize = 11f
            buttonTintList = android.content.res.ColorStateList.valueOf(neon)
            isChecked = PadStore.boolPref(ctx, "pin_panel", false)
            setOnCheckedChangeListener { _, checked ->
                PadStore.setBoolPref(ctx, "pin_panel", checked)
            }
        })
        root.addView(footer)
        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(30)
            // Keep panel on screen
            if (x + panelWidth > metrics.widthPixels) x = maxOf(0, metrics.widthPixels - panelWidth)
            if (y > metrics.heightPixels - dp(220)) y = maxOf(0, metrics.heightPixels - dp(320))
        }
        panelParams = params

        // Drag panel by header
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    try { wm.updateViewLayout(root, params) } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }

        panel = root
        SoundEngine.onStatusChanged = { refreshGrid() }
        try { wm.addView(root, params) } catch (_: Exception) { panel = null }
    }

    private fun cleanName(name: String): String =
        name.replace(Regex("(?i)[-_ ]*made[-_ ]*with[-_ ]*voicemod.*$"), "")
            .replace('_', ' ').replace('-', ' ').trim()
            .ifEmpty { name }

    private fun refreshGrid() {
        val grid = gridRef ?: return
        val ctxLocal = ctx
        grid.post {
            grid.removeAllViews()
            val pads = PadStore.load(ctxLocal)
            val vol = PadStore.volume(ctxLocal)
            val shown = when (selectedCategory) {
                Categories.ALL -> pads
                Categories.FAVORITES -> pads.filter { it.favorite }
                else -> pads.filter { it.category == selectedCategory }
            } // only user voice packs
            val landscape = ctxLocal.resources.displayMetrics.widthPixels >
                ctxLocal.resources.displayMetrics.heightPixels
            grid.columnCount = 3
            val cellW = dp(if (landscape) 150 else 118)
            if (shown.isEmpty()) {
                grid.addView(TextView(ctxLocal).apply {
                    text = if (pads.isEmpty()) "Library empty - import clips in the app" else "No clips in this category"
                    setTextColor(0xFFD8B4A0.toInt()); textSize = 13f
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                })
            }
            for (pad in shown) {
                val playing = SoundEngine.isPlaying(pad.id)
                val accent = PadStore.accents[pad.color % PadStore.accents.size]
                val btn = Button(ctxLocal).apply {
                    text = cleanName(pad.name) + if (pad.favorite) " (Fav)" else ""
                    setCompoundDrawablesWithIntrinsicBounds(
                        if (playing) R.drawable.ic_stop else R.drawable.ic_play, 0, 0, 0)
                    compoundDrawablePadding = dp(4)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                    setTextColor(if (playing) 0xFF1F0D04.toInt() else Color.WHITE)
                    textSize = 11f; isAllCaps = false
                    gravity = Gravity.CENTER
                    background = ChamferDrawable(ctxLocal.resources.displayMetrics.density,
                        if (playing) 0xF24A2408.toInt() else 0xF21C0B06.toInt(),
                        0xF2080303.toInt(), if (playing) Color.WHITE else accent, 12f)
                    setOnClickListener {
                        SoundEngine.play(ctxLocal, pad, vol)
                        refreshGrid()
                    }
                }
                val lp = GridLayout.LayoutParams().apply {
                    width = cellW
                    height = dp(64)
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                grid.addView(btn, lp)
            }
        }
    }

    private fun hidePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
        gridRef = null
        panelParams = null
    }

    /** Full OFF: remove bubble+panel, stop sound, tell owner to stop service. */
    fun closeFully() {
        SoundEngine.stop()
        hide()
        try { onCloseRequest() } catch (_: Exception) {}
    }

    fun hide() {
        hidePanel()
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
        bubbleParams = null
        if (active === this) active = null
    }

    val isPanelOpen: Boolean get() = panel != null
}
