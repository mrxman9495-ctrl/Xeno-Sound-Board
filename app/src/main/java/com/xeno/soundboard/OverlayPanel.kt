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
import android.widget.ScrollView
import android.widget.TextView

/**
 * Floating gaming panel: draggable bubble, expandable/minimizable panel,
 * category chips, favorites, landscape-aware width.
 * Overlay shortcut only: no auto-click, macro or game modification.
 */
class OverlayPanel(private val ctx: Context, private val onCloseRequest: () -> Unit = {}) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubble: TextView? = null
    private var panel: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var selectedCategory: String = Categories.ALL
    private var gridRef: GridLayout? = null

    private val neon = 0xFF00C8FF.toInt()
    private val graphite = 0xF20A0E18.toInt()

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun show() {
        if (bubble != null) return
        val b = TextView(ctx).apply {
            text = "X"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(neon)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xE6050A14.toInt())
                setStroke(dp(2), neon)
            }
            elevation = dp(8).toFloat()
        }
        val size = dp(54)
        val params = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(10); y = dp(160)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        var longPressed = false
        val longPressRunnable = Runnable {
            if (!moved) { longPressed = true; closeFully() }
        }
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y; moved = false; longPressed = false
                    b.postDelayed(longPressRunnable, 600)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt(); val dy = (e.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(8)) {
                        moved = true; b.removeCallbacks(longPressRunnable)
                    }
                    params.x = startX + dx; params.y = startY + dy
                    try { wm.updateViewLayout(b, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    b.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressed && e.action == MotionEvent.ACTION_UP) togglePanel()
                    true
                }
                else -> false
            }
        }
        bubble = b; bubbleParams = params
        try { wm.addView(b, params) } catch (_: Exception) {}
    }

    fun expand() {
        if (bubble == null) show()
        if (panel == null) togglePanel()
    }

    fun minimize() = hidePanel()

    private fun togglePanel() {
        if (panel != null) { hidePanel(); return }
        buildPanel()
    }

    private fun buildPanel() {
        val metrics = ctx.resources.displayMetrics
        val landscape = metrics.widthPixels > metrics.heightPixels
        val panelWidth = if (landscape)
            minOf((metrics.widthPixels * 0.58f).toInt(), dp(620))
        else
            minOf((metrics.widthPixels * 0.92f).toInt(), dp(460))
        val maxGridHeight = (metrics.heightPixels * if (landscape) 0.52f else 0.42f).toInt()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(graphite)
                setStroke(dp(1), neon)
            }
            elevation = dp(14).toFloat()
        }

        // Header: drag handle + title + stop/minimize/close
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(ctx).apply {
            text = "XENO SOUND PRO"
            setTextColor(neon); textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        fun headBtn(label: String, action: () -> Unit): Button = Button(ctx).apply {
            text = label; isAllCaps = false; textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xCC12233F.toInt())
                setStroke(dp(1), neon)
            }
            setPadding(dp(10), dp(2), dp(10), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)
            ).apply { setMargins(dp(4), 0, 0, 0) }
            setOnClickListener { action() }
        }
        header.addView(headBtn("Stop") { SoundEngine.stop(); refreshGrid() })
        header.addView(headBtn("—") { minimize() })
        header.addView(Button(ctx).apply {
            text = "OFF ✕"; isAllCaps = false; textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xFFB71C1C.toInt())
                setStroke(dp(1), 0xFFFF5252.toInt())
            }
            setPadding(dp(12), dp(2), dp(12), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)
            ).apply { setMargins(dp(4), 0, 0, 0) }
            setOnClickListener { closeFully() }
        })
        root.addView(header)

        // Category chips
        val padsAll = PadStore.load(ctx)
        val cats = listOf(Categories.ALL, Categories.FAVORITES) +
            PadStore.allCategories(ctx).filter { c -> padsAll.any { it.category == c } }
        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for (cat in cats) {
            val selected = cat == selectedCategory
            chipRow.addView(Button(ctx).apply {
                text = cat; isAllCaps = false; textSize = 11f
                setTextColor(if (selected) 0xFF04121F.toInt() else Color.WHITE)
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (selected) neon else 0xCC12233F.toInt())
                    setStroke(dp(1), neon)
                }
                setPadding(dp(12), dp(2), dp(12), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
                ).apply { setMargins(0, dp(8), dp(6), dp(8)) }
                setOnClickListener {
                    selectedCategory = cat
                    hidePanel(); buildPanel()
                }
            })
        }
        root.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        val grid = GridLayout(ctx).apply { columnCount = if (landscape) 4 else 3 }
        gridRef = grid
        val scroll = ScrollView(ctx).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, maxGridHeight
            )
        }
        root.addView(scroll)
        refreshGrid()

        root.addView(TextView(ctx).apply {
            text = "Tap = play/stop  •  Bubble long-press = panel OFF  •  OFF ✕ = পুরা বন্ধ"
            setTextColor(0xFF8FA8C8.toInt()); textSize = 11f
            setPadding(0, dp(8), 0, 0)
        })

        val params = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = bubbleParams?.x ?: dp(10)
            y = (bubbleParams?.y ?: dp(160)) + dp(64)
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
            }
            val landscape = ctxLocal.resources.displayMetrics.widthPixels >
                ctxLocal.resources.displayMetrics.heightPixels
            val cols = if (landscape) 4 else 3
            grid.columnCount = cols
            val cellW = dp(if (landscape) 118 else 104)
            if (shown.isEmpty()) {
                grid.addView(TextView(ctxLocal).apply {
                    text = if (pads.isEmpty()) "Library খালি — app থেকে clip import করো" else "এই category-তে clip নাই"
                    setTextColor(0xFF8FA8C8.toInt()); textSize = 13f
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                })
            }
            for (pad in shown) {
                val playing = SoundEngine.isPlaying(pad.id)
                val accent = PadStore.accents[pad.color % PadStore.accents.size]
                val btn = Button(ctxLocal).apply {
                    text = (if (playing) "■ " else "▶ ") + pad.name +
                        if (pad.favorite) " ★" else ""
                    setTextColor(if (playing) 0xFF04121F.toInt() else Color.WHITE)
                    textSize = 12f; isAllCaps = false
                    gravity = Gravity.CENTER
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(
                            if (playing) neon else PadStore.colors[pad.color % PadStore.colors.size],
                            0xCC050A14.toInt()
                        )
                    ).apply {
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(if (playing) 2 else 1), if (playing) Color.WHITE else accent)
                    }
                    setOnClickListener {
                        SoundEngine.play(ctxLocal, pad, vol)
                        refreshGrid()
                    }
                }
                val lp = GridLayout.LayoutParams().apply {
                    width = cellW
                    height = dp(58)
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
    }

    val isPanelOpen: Boolean get() = panel != null
}
