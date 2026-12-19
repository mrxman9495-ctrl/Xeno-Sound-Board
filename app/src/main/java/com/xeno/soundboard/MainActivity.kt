package com.xeno.soundboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File
import java.util.zip.ZipInputStream

/**
 * XENO SOUND PRO v3.7 - English-only premium gaming soundboard.
 * Home / Favorites / Gaming / Library / Settings, orange/red/black portal
 * glass UI matching the user's reference designs. Empty library: no
 * preset sounds, the user imports custom clips only.
 */
class MainActivity : Activity() {

    private lateinit var pads: MutableList<Pad>
    private lateinit var contentBox: LinearLayout
    private lateinit var navBox: LinearLayout
    private var gridBox: GridLayout? = null
    private var statusView: TextView? = null
    private var terminalView: TextView? = null
    private var terminalScroll: ScrollView? = null
    // v4.1 real-time log: TerminalLog bus pushes every line to this
    // listener on the main thread; ScrollView auto-scrolls to newest.
    private val terminalListener: (String) -> Unit = { text ->
        terminalView?.text = text.ifEmpty { "XENO terminal ready. Tap START GAMING MODE." }
        terminalScroll?.post { terminalScroll?.fullScroll(ScrollView.FOCUS_DOWN) }
    }
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var tab = "home"
    private var selectedCategory: String = Categories.ALL
    private var searchQuery: String = ""
    private var pendingThumbPad: Pad? = null
    private var pendingExportZip: File? = null
    private var lastRootStatus: RootStatus? = null
    private val durationCache = mutableMapOf<String, String>()

    private val neon = 0xFFFF7A00.toInt()
    private val blue = 0xFFE53935.toInt()
    private val deepRed = 0xFFB71C1C.toInt()
    private val graphite = 0xCC0D1424.toInt()
    private val muted = 0xFFD8B4A0.toInt()
    private val green = 0xFF2EE66B.toInt()
    private val red = 0xFFFF5252.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TerminalLog.addListener(terminalListener)
        pads = mutableListOf()
        // v4.7: PIN lock first. Wrong PIN = no library, no settings.
        if (Vault.unlocked) { pads = PadStore.load(this); showPortalSplash() }
        else showPinLock()
    }

    /** PIN entry screen (owner PIN, hash-checked in Vault). */
    private fun showPinLock() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = PortalBackgroundDrawable(resources.displayMetrics.density)
            setPadding(dp(40), dp(20), dp(40), dp(20))
        }
        root.addView(ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
                .apply { gravity = Gravity.CENTER_HORIZONTAL }
        })
        root.addView(label("XENO SOUND PRO", 20f, neon, bold = true).apply {
            gravity = Gravity.CENTER })
        root.addView(label("Enter PIN to unlock", 13f, muted).apply {
            gravity = Gravity.CENTER })
        val pinInput = EditText(this).apply {
            hint = "PIN"; gravity = Gravity.CENTER; textSize = 20f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextColor(Color.WHITE); setHintTextColor(muted)
            background = glass(14)
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(56))
                .apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(10), 0, dp(6)) }
        }
        val error = label("", 12f, red).apply { gravity = Gravity.CENTER }
        root.addView(pinInput); root.addView(error)
        root.addView(actionButton("UNLOCK", primary = true) {
            val pin = pinInput.text.toString()
            pinInput.setText("")
            error.text = "Checking..."
            Thread {
                val ok = Vault.unlock(this, pin)
                runOnUiThread {
                    if (ok) {
                        pads = PadStore.load(this)
                        TerminalLog.add("Vault unlocked - clips/settings decrypted in memory only")
                        showPortalSplash()
                    } else {
                        error.text = "Wrong PIN - access denied"
                        TerminalLog.add("Vault: wrong PIN attempt blocked")
                    }
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(52))
                .apply { gravity = Gravity.CENTER_HORIZONTAL }
        })
        root.addView(label(
            "Clips and settings are AES encrypted. " +
            "A root user can still extract data from an unlocked phone.",
            10f, muted).apply { gravity = Gravity.CENTER })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (!Vault.unlocked) return
        SoundEngine.onStatusChanged = { runOnUiThread { refreshGrid() } }
        // Refresh every permission status when returning from Settings:
        // overlay / usage access / accessibility / mic / root are re-read
        // live while rebuilding the current tab.
        if (::contentBox.isInitialized) {
            pads = PadStore.load(this)
            val keepStatus = statusView?.text?.toString()
            showTab(tab)
            if (!keepStatus.isNullOrBlank() && tab == "gaming") statusView?.text = keepStatus
        }
    }

    private fun accessibilityEnabled(): Boolean {
        if (XenoAccessibilityService.instance != null) return true
        return try {
            val enabled = Settings.Secure.getString(
                contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            enabled.split(':').any { it.contains(packageName) }
        } catch (_: Exception) { false }
    }

    /** Portal opening: glowing ring, logo emerges, then Home. Tap to skip. */
    private fun showPortalSplash() {
        val frame = FrameLayout(this).apply {
            background = PortalBackgroundDrawable(resources.displayMetrics.density)
        }
        val ring = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x22FF7A00)
                setStroke(dp(4), neon)
            }
            layoutParams = FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER)
            scaleX = 0.2f; scaleY = 0.2f; alpha = 0f; rotation = -24f
        }
        val ring2 = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x00000000)
                setStroke(dp(2), deepRed)
            }
            layoutParams = FrameLayout.LayoutParams(dp(290), dp(290), Gravity.CENTER)
            scaleX = 0.2f; scaleY = 0.2f; alpha = 0f; rotation = 0f
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(dp(170), dp(170), Gravity.CENTER)
            scaleX = 0.1f; scaleY = 0.1f; alpha = 0f; rotation = -18f
        }
        val title = label("XENO SOUND PRO", 22f, neon, bold = true).apply {
            gravity = Gravity.CENTER; alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER).apply { topMargin = dp(330) }
        }
        frame.addView(ring2); frame.addView(ring); frame.addView(logo); frame.addView(title)
        setContentView(frame)
        var done = false
        fun finish() {
            if (done) return; done = true
            buildShell(); showTab("home")
        }
        frame.setOnClickListener { finish() }
        // Portal opens tilted/slanted, then settles straight.
        frame.rotation = -6f
        frame.animate().rotation(0f).setDuration(1200).start()
        ring.animate().scaleX(1f).scaleY(1f).alpha(1f).rotation(0f).setDuration(900).start()
        ring2.animate().scaleX(1f).scaleY(1f).alpha(0.9f).rotation(180f).setDuration(1100).start()
        logo.animate().scaleX(1f).scaleY(1f).alpha(1f).rotation(0f).setStartDelay(250).setDuration(900).start()
        title.animate().alpha(1f).setStartDelay(600).setDuration(500).start()
        frame.postDelayed({ finish() }, 1600)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Portal slanted (parallelogram) frame like the reference design. */
    inner class SlantedDrawable(private val fill: Int, private val stroke: Int, private val slant: Int = dp(18)) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill; style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke; style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        override fun draw(canvas: Canvas) {
            val b = bounds
            val path = Path().apply {
                moveTo((b.left + slant).toFloat(), b.top.toFloat())
                lineTo(b.right.toFloat(), b.top.toFloat())
                lineTo((b.right - slant).toFloat(), b.bottom.toFloat())
                lineTo(b.left.toFloat(), b.bottom.toFloat())
                close()
            }
            canvas.drawPath(path, fillPaint); canvas.drawPath(path, strokePaint)
        }
        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }
    private fun slanted(fill: Int = 0xD90A0E18.toInt(), stroke: Int = neon): Drawable = SlantedDrawable(fill, stroke)

    private fun glass(radius: Int = 20, fill: Int = graphite, stroke: Int = neon): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat(); setColor(fill); setStroke(dp(1), stroke)
        }

    private fun grad(radius: Int = 18, colors: IntArray = intArrayOf(neon, blue, deepRed)): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            cornerRadius = dp(radius).toFloat()
        }

    private fun label(text: String, size: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(3))
        }

    private fun actionButton(text: String, iconRes: Int = 0, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 14f
            setTextColor(if (primary) Color.WHITE else Color.WHITE)
            if (primary || danger) typeface = Typeface.DEFAULT_BOLD
            background = when {
                danger -> SlantButtonDrawable(resources.displayMetrics.density,
                    intArrayOf(0xFF7A0E0E.toInt(), 0xFFB71C1C.toInt(), 0xFF5E0A0A.toInt()))
                primary -> SlantButtonDrawable(resources.displayMetrics.density)
                else -> ChamferDrawable(resources.displayMetrics.density,
                    0xE61C0B06.toInt(), 0xE6080303.toInt(), neon, 10f)
            }
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
            letterSpacing = 0.04f
            if (iconRes != 0) {
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(8)
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { setMargins(0, dp(5), 0, dp(5)) }
        }

    private fun cardBox(stroke: Int = neon): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = ChamferDrawable(resources.displayMetrics.density,
            0xF21C0B06.toInt(), 0xF2080303.toInt(), stroke, 14f)
        elevation = dp(8).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(6), 0, dp(6)) }
    }


    private fun density() = resources.displayMetrics.density
    private fun chamfer(stroke: Int = neon, cut: Float = 14f): Drawable =
        ChamferDrawable(density(), 0xF21C0B06.toInt(), 0xF2080303.toInt(), stroke, cut)
    private fun slantBtn(): Drawable = SlantButtonDrawable(density())

    /** Reference top bar: XENO logo left, ACTIVE pill + icons right. */
    private fun topBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(4))
        }
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(0, 0, dp(6), 0) }
        })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(portalTitle(this, "XENO", 22f).apply { setPadding(0, 0, 0, 0) })
        brand.addView(portalLabel(this, "SOUND PRO", 9f, neon, bold = true).apply { letterSpacing = 0.42f })
        bar.addView(brand)
        bar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        val active = VirtualMicEngine.routeActive
        bar.addView(portalLabel(this, if (active) "\u25CF ACTIVE" else if (VirtualMicEngine.running) "\u25CF REGISTERED" else "\u25CF READY", 10f,
            if (active) green else amber(), bold = true).apply {
            background = chamfer(if (active) green else neon, 8f)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        })
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_settings); setColorFilter(neon)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(dp(10), 0, 0, 0) }
            setOnClickListener { showTab("settings") }
        })
        return bar
    }
    private fun amber(): Int = 0xFFFFB300.toInt()

    private fun panelHeader(title: String, pill: String?, pillOk: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        row.addView(portalTitle(this, title, 14f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            letterSpacing = 0.08f
        })
        if (pill != null) row.addView(portalLabel(this, pill, 9f,
            if (pillOk) green else amber(), bold = true).apply {
            background = chamfer(if (pillOk) green else neon, 7f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        return row
    }

    private fun batteryPercent(): Int = try {
        val bm = getSystemService(BATTERY_SERVICE) as android.os.BatteryManager
        bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
    } catch (_: Exception) { -1 }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = PortalBackgroundDrawable(resources.displayMetrics.density)
        }
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(10))
        }
        root.addView(ScrollView(this).apply {
            addView(contentBox)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        navBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(4), dp(10), dp(5))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF22A0E05.toInt(), 0xF2050202.toInt())
            ).apply { setStroke(dp(1), 0xFF8B3A1D.toInt()) }
        }
        root.addView(navBox)
        setContentView(root)
        refreshNav()
    }

    private fun refreshNav() {
        navBox.removeAllViews()
        val items = listOf(
            Triple("home", "Home", R.drawable.ic_home),
            Triple("favorites", "Favorites", R.drawable.ic_star),
            Triple("gaming", "Gaming", R.drawable.ic_game),
            Triple("library", "Library", R.drawable.ic_library),
            Triple("settings", "Settings", R.drawable.ic_settings)
        )
        for ((key, text, icon) in items) {
            val selected = tab == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(4), dp(5), dp(4), dp(3))
                background = if (selected) SlantButtonDrawable(resources.displayMetrics.density,
                    intArrayOf(0xFF8E1414.toInt(), 0xFFE53935.toInt(), 0xFF5E0A0A.toInt())) else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showTab(key) }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon); alpha = if (selected) 1f else 0.6f
                setColorFilter(if (selected) Color.WHITE else neon)
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            })
            item.addView(TextView(this).apply {
                this.text = text; textSize = 11f
                setTextColor(if (selected) Color.WHITE else muted); gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
            })
            navBox.addView(item)
        }
    }

    private fun showTab(key: String) {
        tab = key
        // Whole app is landscape portal layout like the reference.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (key == "favorites") selectedCategory = Categories.FAVORITES
        if (key == "home") { selectedCategory = Categories.ALL; searchQuery = "" }
        refreshNav()
        contentBox.removeAllViews()
        gridBox = null; statusView = null
        when (key) {
            "home" -> buildHome()
            "favorites" -> buildLibrary(favoritesOnly = true)
            "library" -> buildLibrary(favoritesOnly = false)
            "gaming" -> buildGaming()
            else -> buildSettings()
        }
    }

    /** Short chip label -> stored category name. */
    private fun chipCategories(): List<Pair<String, String>> = listOf(
        "All" to Categories.ALL,
        "Bangla Funny" to "Bangla Funny Clips",
        "Dipjol Memes" to "Dipjol-Style Viral Meme",
        "Movie Memes" to "Bangla Movie Funny Dialogues",
        "Troll Sounds" to "Troll Sounds",
        "Reactions" to "Reactions",
        "Laughing" to "Laughing",
        "Gaming" to "Gaming Reactions",
        "Booyah" to "Booyah Sounds",
        "My Clips" to "My Clips"
    )

    private fun durationOf(pad: Pad): String {
        durationCache[pad.path]?.let { return it }
        var out = "0:00"
        try {
            val r = MediaMetadataRetriever()
            val playFile = Vault.playableFile(this, pad.path)
            r.setDataSource(playFile?.absolutePath ?: pad.path)
            if (playFile != null && playFile.absolutePath != pad.path) playFile.delete()
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            r.release()
            val s = (ms / 1000).toInt()
            out = "%d:%02d".format(s / 60, s % 60)
        } catch (_: Exception) {}
        durationCache[pad.path] = out
        return out
    }

    private fun playVolume(): Float {
        val v = PadStore.volume(this)
        return if (PadStore.boolPref(this, "boost", false)) minOf(1f, v * 1.4f) else v
    }

    private fun homeHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF331105.toInt(), 0xFF1A0A05.toInt(), 0xFF2A0A05.toInt())
            ).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(1), neon) }
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(98), dp(98)).apply { setMargins(0, 0, dp(12), 0) }
        })
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label("XENO", 29f, neon, bold = true).apply { letterSpacing = 0.08f })
        texts.addView(label("SOUND PRO", 29f, deepRed, bold = true).apply { letterSpacing = 0.08f })
        texts.addView(label("Premium Gaming Soundboard", 12f, Color.WHITE, bold = true))
        texts.addView(label("Play - Laugh - Dominate", 12f, muted))
        texts.addView(label("~ ~ ~ ~ ~ ~ ~ ~", 12f, neon))
        header.addView(texts)
        header.addView(label("PRO", 13f, 0xFFFFC400.toInt(), bold = true).apply {
            background = glass(12, 0xCC2A1E05.toInt(), 0xFFFFC400.toInt())
            setPadding(dp(10), dp(6), dp(10), dp(6))
        })
        header.alpha = 0f; header.translationY = dp(20).toFloat()
        header.animate().alpha(1f).translationY(0f).setDuration(450).start()
        return header
    }

    private fun searchBar() {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val search = EditText(this).apply {
            hint = "Search gaming sound clips..."
            setHintTextColor(muted); setTextColor(Color.WHITE); textSize = 15f
            setSingleLine(true); setPadding(dp(16), dp(12), dp(16), dp(12))
            background = glass(28, 0xCC081426.toInt(), neon)
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(8), dp(10)) }
            if (searchQuery.isNotEmpty()) setText(searchQuery)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""; refreshGrid()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        row.addView(search)
        row.addView(Button(this).apply {
            text = "Import"; isAllCaps = false; textSize = 13f
            typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            background = grad(28)
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(52)).apply { setMargins(0, 0, 0, dp(10)) }
            setOnClickListener { pickAudio() }
        })
        contentBox.addView(row)
    }

    private fun categoryChips(onPick: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((short, stored) in chipCategories()) {
            val count = if (stored == Categories.ALL) pads.size else pads.count { it.category == stored }
            val selected = selectedCategory == stored
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = if (selected) slantBtn() else chamfer(0xFF8B3A1D.toInt(), 10f)
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(74))
                    .apply { setMargins(0, 0, dp(8), dp(10)) }
                elevation = dp(6).toFloat()
                setOnClickListener { selectedCategory = stored; onPick() }
            }
            card.addView(TextView(this).apply {
                text = short; textSize = 12f; gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); maxLines = 2
            })
            card.addView(TextView(this).apply {
                text = "$count clips"; textSize = 11f; gravity = Gravity.CENTER
                setTextColor(if (selected) Color.WHITE else neon)
            })
            row.addView(card)
        }
        contentBox.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(row)
        })
    }

    private fun sectionTitle(title: String, seeAllTab: String? = null) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(label(title, 18f, Color.WHITE, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (seeAllTab != null) {
            row.addView(Button(this).apply {
                text = "See All >"; isAllCaps = false; textSize = 12f
                setTextColor(neon); background = glass(20, 0xCC0A1A33.toInt(), blue)
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(38))
                setOnClickListener { showTab(seeAllTab) }
            })
        }
        contentBox.addView(row)
    }

    private fun buildHome() {
        // Reference Home: top bar, centered welcome, big chamfer panel
        // with glowing ring, one slanted + Import, voice pack grid.
        pads = PadStore.load(this)
        contentBox.addView(topBar())
        contentBox.addView(portalLabel(this, "WELCOME TO", 10f, muted, bold = true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.5f; setPadding(0, dp(2), 0, 0)
        })
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        }
        titleRow.addView(portalTitle(this, "Your Sound ", 30f))
        titleRow.addView(portalTitle(this, "Library", 30f, neon))
        contentBox.addView(titleRow)
        contentBox.addView(portalLabel(this,
            "Import your own sounds and play them in any game.", 11f, muted).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(8))
        })
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(12), dp(22), dp(14))
            background = chamfer(neon, 18f)
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        if (pads.isEmpty()) {
            frame.addView(RingSpeakerView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(104), dp(104))
            })
            frame.addView(portalTitle(this, "No sounds yet", 17f).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
            })
            frame.addView(portalLabel(this,
                "Your imported sounds will appear here.", 11f, muted).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(4))
            })
        }
        gridBox = GridLayout(this).apply { columnCount = 4 }
        frame.addView(gridBox)
        contentBox.addView(frame)
        refreshGrid()
        val importBtn = actionButton("+  Import", primary = true) { pickAudio() }.apply {
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(dp(280), dp(48)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(10), 0, dp(4))
            }
        }
        contentBox.addView(importBtn)
    }

    private fun wideCard(pad: Pad): View {
        val playing = SoundEngine.isPlaying(pad.id)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xCC2A0E05.toInt(), 0xCC120503.toInt())
            ).apply { cornerRadius = dp(20).toFloat(); setStroke(dp(1), if (playing) neon else deepRed) }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            setOnClickListener {
                SoundEngine.play(this@MainActivity, pad, playVolume()); refreshGrid()
                showTab(tab)
            }
            setOnLongClickListener { padOptions(pad); true }
        }
        if (pad.thumb.isNotEmpty() && File(pad.thumb).exists()) {
            row.addView(ImageView(this).apply {
                try {
                    val bytes = Vault.decryptBytes(File(pad.thumb))
                    if (bytes != null) setImageBitmap(
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    else setImageBitmap(BitmapFactory.decodeFile(pad.thumb))
                } catch (_: Exception) {}
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(0, 0, dp(12), 0) }
            })
        } else {
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.xeno_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(0, 0, dp(12), 0) }
            })
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(pad.name, 14f, Color.WHITE, bold = true))
        texts.addView(label("||||||||||||  ${durationOf(pad)}", 11f, neon))
        row.addView(texts)
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_star)
            alpha = if (pad.favorite) 1f else 0.3f
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(0, 0, dp(8), 0) }
            setOnClickListener {
                pad.favorite = !pad.favorite; PadStore.save(this@MainActivity, pads); showTab(tab)
            }
        })
        row.addView(ImageView(this).apply {
            setImageResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        })
        return row
    }

    private fun buildLibrary(favoritesOnly: Boolean) {
        contentBox.addView(topBar())
        contentBox.addView(portalTitle(this, if (favoritesOnly) "FAVORITES" else "LIBRARY", 24f))
        searchBar()
        if (!favoritesOnly) categoryChips { showTab("library") }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun halfBtn(text: String, icon: Int, primary: Boolean, action: () -> Unit): Button =
            actionButton(text, icon, primary, onClick = action).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            }
        actions.addView(halfBtn("Import Audio", R.drawable.ic_plus, true) { pickAudio() })
        actions.addView(halfBtn("Record", R.drawable.ic_mic, false) { toggleRecord() })
        actions.addView(halfBtn("Stop All", R.drawable.ic_stop, false) {
            SoundEngine.stop(); refreshGrid()
        })
        contentBox.addView(actions)
        contentBox.addView(actionButton("Folder Import - all clips at once", R.drawable.ic_folder, primary = true) { pickFolder() })
        contentBox.addView(actionButton("Sound Pack Import (zip)", R.drawable.ic_folder) { pickPack() })
        contentBox.addView(label(
            "Tap = play/stop - Star = favorite - Long press = rename / category / thumbnail / delete. " +
                "Clips import into the selected category.",
            12f, muted
        ))
        gridBox = GridLayout(this).apply { columnCount = 4 }
        contentBox.addView(gridBox)
        refreshGrid()
    }

    private fun filteredPads(): List<Pad> {
        var list: List<Pad> = when {
            tab == "home" -> pads
            tab == "favorites" -> pads.filter { it.favorite }
            selectedCategory == Categories.ALL -> pads
            selectedCategory == Categories.FAVORITES -> pads.filter { it.favorite }
            else -> pads.filter { it.category == selectedCategory }
        }
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.lowercase()
            list = list.filter {
                it.name.lowercase().contains(q) || it.category.lowercase().contains(q) ||
                    it.path.lowercase().contains(q)
            }
        }
        // Trending = favorites first, then newest.
        return if (tab == "home")
            list.sortedWith(compareByDescending<Pad> { it.favorite }.thenByDescending { it.id })
        else list
    }

    private fun refreshGrid() {
        val grid = gridBox ?: return
        grid.removeAllViews()
        val shown = filteredPads()
        if (shown.isEmpty()) {
            grid.addView(label(
                if (pads.isEmpty())
                    "Library is empty - no preset sounds.\nUse Import Audio / Folder Import to add your clips."
                else if (tab == "home") "No voice packs yet. Tap + Import to add your clips."
                else "No clips found here. Import clips or pick another category.",
                15f, neon
            ))
            return
        }
        val screenW = resources.displayMetrics.widthPixels
        val cellW = (screenW - dp(72)) / 4
        for (pad in shown) grid.addView(padCard(pad, cellW))
    }

    private fun padCard(pad: Pad, cellW: Int): View {
        val playing = SoundEngine.isPlaying(pad.id)
        val accent = PadStore.accents[pad.color % PadStore.accents.size]
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ChamferDrawable(density(),
                if (playing) 0xF24A2408.toInt() else 0xF21C0B06.toInt(),
                0xF2080303.toInt(), if (playing) neon else accent, 12f)
            elevation = dp(6).toFloat()
            layoutParams = GridLayout.LayoutParams().apply {
                width = cellW; height = dp(104); setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            setOnClickListener {
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(80)
                    .withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(130).start() }.start()
                SoundEngine.play(this@MainActivity, pad, playVolume())
                refreshGrid()
            }
            setOnLongClickListener { padOptions(pad); true }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        if (pad.thumb.isNotEmpty() && File(pad.thumb).exists()) {
            top.addView(ImageView(this).apply {
                try {
                    val bytes = Vault.decryptBytes(File(pad.thumb))
                    if (bytes != null) setImageBitmap(
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    else setImageBitmap(BitmapFactory.decodeFile(pad.thumb))
                } catch (_: Exception) {}
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            })
        } else {
            top.addView(ImageView(this).apply {
                setImageResource(R.drawable.xeno_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            })
        }
        top.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        top.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_star)
            alpha = if (pad.favorite) 1f else 0.3f
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            setOnClickListener {
                pad.favorite = !pad.favorite
                PadStore.save(this@MainActivity, pads); refreshGrid()
            }
        })
        card.addView(top)
        card.addView(TextView(this).apply {
            text = pad.name; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); maxLines = 2; setPadding(0, dp(6), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = if (playing) "Playing..." else "${durationOf(pad)}  ||||||||"
            textSize = 10f; setTextColor(if (playing) neon else muted); maxLines = 1
        })
        card.addView(ImageView(this).apply {
            setImageResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { setMargins(0, dp(4), 0, 0) }
        })
        return card
    }

    private fun statusRow(title: String, value: String, ok: Boolean, action: (() -> Unit)? = null): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = ChamferDrawable(density(), 0xCC1C0B06.toInt(), 0xCC080303.toInt(),
                0xFF8B3A1D.toInt(), 8f, glow = false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(2)) }
            if (action != null) setOnClickListener { action() }
        }
        row.addView(portalLabel(this, if (ok) "\u2713" else "!", 12f,
            if (ok) green else amber(), bold = true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(0xFF2A0E05.toInt())
                setStroke(dp(1), if (ok) green else neon)
            }
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(0, 0, dp(8), 0) }
        })
        row.addView(portalLabel(this, title, 12f, Color.WHITE, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        row.addView(portalLabel(this, value, 10f, if (ok) green else amber(), bold = true).apply {
            letterSpacing = 0.05f
        })
        return row
    }

    private fun toggleRow(title: String, key: String, default: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        row.addView(label(title, 14f, Color.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Switch(this).apply {
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            trackTintList = android.content.res.ColorStateList.valueOf(0xFF5E2A12.toInt())
            isChecked = PadStore.boolPref(this@MainActivity, key, default)
            setOnCheckedChangeListener { _, checked -> PadStore.setBoolPref(this@MainActivity, key, checked) }
        })
        return row
    }

    private fun buildGaming() {
        // Reference Gaming layout: top bar, hero left + game status right,
        // permissions panel left + audio injection panel right, tools below.
        val installed = GameDetect.installedGames(this)
        val usage = GameDetect.hasUsageAccess(this)
        val overlayOk = Settings.canDrawOverlays(this)
        val ffMax = installed.contains("com.dts.freefiremax")
        val granted = RootManager.rootGranted(this)
        val compatible = RootManager.lastCompatible(this)
        val injectOn = RootManager.injectEnabled(this)
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val batteryOk = try {
            (getSystemService(POWER_SERVICE) as android.os.PowerManager)
                .isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) { false }
        val allGranted = overlayOk && usage && accessibilityEnabled() && micOk && batteryOk

        contentBox.addView(topBar())

        // Hero row
        val hero = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val heroLeft = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f)
                .apply { setMargins(0, 0, dp(12), 0) }
        }
        heroLeft.addView(portalTitle(this, "FREE FIRE", 36f))
        heroLeft.addView(portalTitle(this, "GAMING MODE", 20f, neon).apply { letterSpacing = 0.34f })
        heroLeft.addView(portalLabel(this,
            "Optimize performance. Inject mic audio. Play without limits.", 11f, muted).apply {
            setPadding(0, dp(3), 0, dp(8))
        })
        heroLeft.addView(actionButton("\\u25B6  START GAMING MODE", primary = true) { boostGaming() }.apply {
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply { setMargins(0, 0, 0, dp(4)) }
        })
        heroLeft.addView(portalLabel(this,
            "MODE \\u2022 BOOST ON \\u2022 AUDIO \\u2022 VIRTUAL ON \\u2022 NOTIFICATIONS \\u2022 DND ON",
            8f, muted, bold = true).apply { letterSpacing = 0.08f })
        hero.addView(heroLeft)

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = chamfer(neon, 16f)
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { boostGaming() }
        }
        val statusTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        statusTop.addView(ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(0, 0, dp(10), 0) }
        })
        val statusTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusTexts.addView(portalLabel(this, "GAME STATUS", 9f, muted, bold = true).apply {
            letterSpacing = 0.24f
        })
        statusTexts.addView(portalTitle(this,
            if (installed.isEmpty()) "Not Installed" else if (ffMax) "Free Fire MAX" else "Free Fire", 20f))
        statusTexts.addView(portalLabel(this,
            if (installed.isEmpty()) "\\u25CF Not detected" else "\\u25CF Installed & Active",
            11f, if (installed.isEmpty()) amber() else green, bold = true))
        statusTop.addView(statusTexts)
        val stats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val batt = batteryPercent()
        stats.addView(portalLabel(this, "BATTERY", 8f, muted, bold = true))
        stats.addView(portalTitle(this, if (batt >= 0) "$batt%" else "--", 16f, neon))
        stats.addView(portalLabel(this,
            when { VirtualMicEngine.routeActive -> "MIC ACTIVE"; VirtualMicEngine.running -> "MIC REGISTERED"; injectOn -> "MIC NOT ACTIVE"; else -> "MIC READY" }, 8f,
            if (injectOn) green else muted, bold = true))
        statusTop.addView(stats)
        statusCard.addView(statusTop)
        statusCard.addView(portalLabel(this,
            if (installed.isEmpty()) "FF NOT DETECTED" else "READY TO PLAY - tap to launch with overlay",
            10f, green, bold = true).apply { setPadding(0, dp(6), 0, 0) })
        hero.addView(statusCard)
        contentBox.addView(hero)

        // Panels row
        val panels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }
        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = chamfer(neon, 16f)
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(10), 0) }
        }
        permCard.addView(panelHeader("PERMISSIONS",
            if (allGranted) "ALL GRANTED" else "CHECK", allGranted))
        permCard.addView(statusRow("Overlay Permission", if (overlayOk) "GRANTED" else "NOT GRANTED", overlayOk) { requestOverlay() })
        permCard.addView(statusRow("Usage Access (auto detect)", if (usage) "GRANTED" else "NOT GRANTED", usage) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                toast("Find XENO SOUND PRO and turn Usage Access ON")
            } catch (_: Exception) { toast("Could not open Settings") }
        })
        permCard.addView(statusRow("Accessibility (Mic + Panel)",
            if (accessibilityEnabled()) "GRANTED" else "TAP TO OPEN", accessibilityEnabled()) {
            showAccessibilityPermissionFlow()
        })
        permCard.addView(statusRow("Microphone Permission",
            if (micOk) "GRANTED" else "TAP TO ALLOW", micOk) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201)
        })
        permCard.addView(statusRow("Root Audio Injection",
            if (granted) "GRANTED" else "OPTIONAL", granted) { runRootCheck() })
        permCard.addView(statusRow("Battery: Never Sleep",
            if (batteryOk) "GRANTED" else "TAP TO ALLOW", batteryOk) {
            AlertDialog.Builder(this)
                .setTitle("Keep XENO SOUND PRO awake in game")
                .setMessage(
                    "1. Tap Allow next and choose Allow / Unrestricted.\n" +
                    "2. Samsung: Settings > Battery > Background usage limits > " +
                    "Never sleeping apps > add XENO SOUND PRO.\n" +
                    "3. Also set App battery usage to Unrestricted.\n" +
                    "This uses official Android exemptions only."
                )
                .setPositiveButton("Allow") { _, _ ->
                    try {
                        startActivity(Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName")))
                    } catch (_: Exception) {
                        try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                        catch (_: Exception) { toast("Could not open Settings") }
                    }
                }
                .setNegativeButton("Later", null).show()
        })
        panels.addView(permCard)

        val mic = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = chamfer(neon, 16f)
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.08f)
        }
        mic.addView(panelHeader("AUDIO INJECTION",
            if (injectOn) "ENABLED" else "STANDBY", injectOn))
        mic.addView(WaveformView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { setMargins(0, 0, 0, dp(4)) }
        })
        mic.addView(portalTitle(this, "XENO SOUND PRO", 15f, neon))
        mic.addView(portalLabel(this,
            when {
                injectOn -> "Mic Inject ON - voice + clips mix into mic feed."
                granted && compatible -> "Root granted. One tap Inject, no repeated permission."
                granted -> "Root granted. Inject route will verify on tap."
                else -> "Enable Root Mode once; Inject option appears after permission."
            }, 11f, muted).apply { setPadding(0, dp(2), 0, dp(6)) })
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (preset in listOf("BASS", "BALANCED", "FOOTSTEPS")) {
            val selected = PadStore.stringPref(this, "audio_preset", "BALANCED") == preset
            presetRow.addView(Button(this).apply {
                text = preset; isAllCaps = false; textSize = 10f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
                setTextColor(Color.WHITE)
                background = if (selected) slantBtn() else chamfer(0xFF8B3A1D.toInt(), 8f)
                layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f)
                    .apply { setMargins(dp(2), 0, dp(2), dp(4)) }
                setOnClickListener {
                    PadStore.setStringPref(this@MainActivity, "audio_preset", preset)
                    PadStore.setBoolPref(this@MainActivity, "boost", preset == "BASS")
                    showTab("gaming")
                }
            })
        }
        mic.addView(presetRow)
        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        volRow.addView(portalLabel(this, "VOLUME", 9f, muted, bold = true))
        volRow.addView(SeekBar(this).apply {
            max = 100; progress = (PadStore.volume(this@MainActivity) * 100).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(neon)
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setVolume(this@MainActivity, p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { showTab("gaming") }
            })
        })
        volRow.addView(portalLabel(this, "${(PadStore.volume(this) * 100).toInt()}%", 11f, neon, bold = true))
        mic.addView(volRow)
        mic.addView(actionButton(
            if (injectOn) "MIC INJECT: ON (tap OFF)" else "MIC INJECT (ONE CLICK)",
            R.drawable.ic_mic, primary = true
        ) {
            if (!PadStore.boolPref(this, "root_mode", false) && !RootManager.rootGranted(this)) {
                toast("Turn Root Mode ON first and allow Superuser once")
                return@actionButton
            }
            val turningOn = !RootManager.injectEnabled(this)
            fun doInject() {
                statusView?.text = "Working... watch TERMINAL / LOG below (live)"
                appendLog("INJECT manual: " + if (turningOn) "turning ON..." else "turning OFF...")
                Thread {
                    val msg = RootManager.inject(this, turningOn) { line -> appendLog(line) }
                    appendLog("MIC STATUS: " + VirtualMicEngine.routeState() + if (VirtualMicEngine.running && !VirtualMicEngine.routeActive) " - waiting game capture" else "")
                    runOnUiThread { statusView?.text = msg; showTab("gaming") }
                }.start()
            }
            if (turningOn && !RootManager.lastCompatible(this)) {
                AlertDialog.Builder(this)
                    .setTitle("Turn on virtual mic?")
                    .setMessage(
                        "Inject uses the open-source AudioPolicy injector route " +
                        "(Android 13+, no snd-aloop, no reboot, no flash). Your real " +
                        "voice and clips mix into the mic feed. Turn Inject OFF to " +
                        "restore the normal mic. Only a real voice-chat test proves " +
                        "teammates hear it."
                    )
                    .setPositiveButton("Try Inject") { _, _ -> doInject() }
                    .setNegativeButton("Cancel", null).show()
            } else doInject()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { setMargins(0, dp(4), 0, dp(4)) }
        })
        val stopLaunch = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stopLaunch.addView(actionButton("\\u25A0 STOP", danger = true) { stopGaming() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(0, 0, dp(6), 0) }
        })
        stopLaunch.addView(actionButton("\\u25B6 LAUNCH FREE FIRE", primary = true) {
            startGaming(); launchFreeFire()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1.4f)
        })
        mic.addView(stopLaunch)
        panels.addView(mic)
        contentBox.addView(panels)

        // Tools below the reference viewport
        val tools = cardBox(neon)
        val panelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        panelRow.addView(portalTitle(this, "FLOATING GAMING PANEL", 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        panelRow.addView(Switch(this).apply {
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            trackTintList = android.content.res.ColorStateList.valueOf(0xFF5E2A12.toInt())
            isChecked = PanelState.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                if (checked) startGaming() else stopGaming()
            }
        })
        tools.addView(panelRow)
        tools.addView(portalLabel(this,
            "Tap the logo bubble in game to open the panel. Panel OFF: red OFF button, " +
                "bubble long-press, or notification. Accessibility is only for panel " +
                "and game detection - no auto-click, macro or cheat.", 11f, muted))
        val rootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        rootRow.addView(portalTitle(this, "ROOT MODE", 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rootRow.addView(Switch(this).apply {
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            trackTintList = android.content.res.ColorStateList.valueOf(0xFF5E2A12.toInt())
            isChecked = granted || PadStore.boolPref(this@MainActivity, "root_mode", false)
            setOnCheckedChangeListener { _, checked ->
                PadStore.setBoolPref(this@MainActivity, "root_mode", checked)
                if (checked) runRootCheck() else {
                    RootManager.setInjectEnabled(this@MainActivity, false)
                    statusView?.text = "Root Mode OFF"
                }
            }
        })
        tools.addView(rootRow)
        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun toolBtn(text: String, action: () -> Unit): Button =
            actionButton(text, onClick = action).apply {
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                    .apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            }
        toolRow.addView(toolBtn("Check Device") { runRootCheck() })
        toolRow.addView(toolBtn("Test Injection") { testInjection() })
        toolRow.addView(toolBtn("Diagnostic Log") {
            statusView?.text = "Building diagnostic log..."
            Thread {
                val log = RootManager.diagnosticLog(this)
                runOnUiThread {
                    statusView?.text = log.take(4000)
                    try {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "XENO mic diagnostic")
                            putExtra(Intent.EXTRA_TEXT, log.take(30000))
                        }
                        startActivity(Intent.createChooser(send, "Share diagnostic log"))
                    } catch (_: Exception) {}
                }
            }.start()
        })
        tools.addView(toolRow)
        val patchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        patchRow.addView(toolBtn("Export Patch ZIP") { exportPatch() })
        patchRow.addView(toolBtn("Apply Patch") { confirmApply() })
        patchRow.addView(toolBtn("Verify") {
            statusView?.text = "Verifying..."
            Thread {
                val msg = RootManager.verify(this)
                runOnUiThread { statusView?.text = msg }
            }.start()
        })
        patchRow.addView(toolBtn("Rollback") {
            AlertDialog.Builder(this)
                .setTitle("Rollback mic patch?")
                .setMessage("This removes the XENO Mic module and turns Inject OFF. Original audio policy files were never overwritten.")
                .setPositiveButton("Rollback") { _, _ ->
                    Thread {
                        val msg = RootManager.rollback(this)
                        runOnUiThread { statusView?.text = msg }
                    }.start()
                }
                .setNegativeButton("Cancel", null).show()
        })
        tools.addView(patchRow)
        tools.addView(portalTitle(this, "TERMINAL / LOG", 15f, neon).apply {
            setPadding(0, dp(6), 0, dp(4))
        })
        terminalView = TextView(this).apply {
            text = TerminalLog.snapshot().ifEmpty { "XENO terminal ready. Tap START GAMING MODE." }
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF7CFFB2.toInt())
            setTextIsSelectable(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        terminalScroll = ScrollView(this).apply {
            setBackgroundColor(0xFF050505.toInt())
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(180))
            addView(terminalView)
            post { fullScroll(ScrollView.FOCUS_DOWN) }
        }
        tools.addView(terminalScroll)
        // Real terminal (v4.4): type a command, RUN it, live output above.
        val termPrefs = getSharedPreferences("xeno_terminal", MODE_PRIVATE)
        val termHistory = (Vault.decryptString(termPrefs.getString("history", "")) ?: "")
            .split("\n").filter { it.isNotBlank() }.toMutableList()
        var histIndex = termHistory.size
        val cmdInput = EditText(this).apply {
            hint = "Type command, e.g. id  or  su -c 'cat /data/local/tmp/xeno_vmic.log'"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF7CFFB2.toInt())
            setHintTextColor(0xFF5A7A66.toInt())
            setBackgroundColor(0xFF0A0A0A.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setSingleLine(false)
        }
        fun runTerminalCommand() {
            val cmd = cmdInput.text.toString().trim()
            if (cmd.isEmpty()) return
            termHistory.add(cmd)
            while (termHistory.size > 50) termHistory.removeAt(0)
            histIndex = termHistory.size
            termPrefs.edit().putString("history",
                Vault.encryptString(termHistory.joinToString("\n"))).apply()
            cmdInput.setText("")
            TerminalLog.add("$ " + cmd)
            if (cmd.startsWith("su") || cmd.contains(" su ")) {
                TerminalLog.add("WARNING: root command - runs with full root power on your phone")
            }
            Thread {
                try {
                    val proc = ProcessBuilder("sh", "-c", cmd)
                        .redirectErrorStream(true).start()
                    val reader = proc.inputStream.bufferedReader()
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        TerminalLog.add(line ?: "")
                    }
                    val code = proc.waitFor()
                    TerminalLog.add("[exit " + code + "]")
                } catch (e: Exception) {
                    TerminalLog.add("ERROR: " + (e.message ?: e.toString()))
                }
            }.start()
        }
        val cmdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cmdRow.addView(cmdInput)
        cmdRow.addView(actionButton("RUN", primary = true) { runTerminalCommand() }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(48))
                .apply { setMargins(dp(4), 0, 0, 0) }
        })
        cmdRow.addView(actionButton("HIST") {
            if (termHistory.isNotEmpty()) {
                histIndex = if (histIndex > 0) histIndex - 1 else termHistory.size - 1
                cmdInput.setText(termHistory[histIndex])
                cmdInput.setSelection(cmdInput.text.length)
            } else toast("No command history yet")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(48))
                .apply { setMargins(dp(4), 0, 0, 0) }
        })
        tools.addView(cmdRow)
        tools.addView(portalLabel(this,
            "Real terminal: commands run on your phone. su = root, be careful.",
            11f, muted))
        tools.addView(toggleRow("Auto-hide when typing", "auto_hide_typing", true))
        tools.addView(toggleRow("Pin floating panel", "pin_panel", false))
        tools.addView(toggleRow("Stop all sounds on game exit", "stop_on_exit", true))
        contentBox.addView(tools)

        statusView = label("", 12f, muted)
        contentBox.addView(statusView)
        contentBox.addView(portalLabel(this,
            "Warning: temporary (per-boot) root is lost on restart/power-off. " +
                "Do not restart to flash a module or you will lose root. " +
                "Misusing root in game can risk an account ban. This app does not " +
                "modify game memory or bypass anti-cheat.",
            11f, 0xFFFF9E9E.toInt()))
    }

    private fun runRootCheck() {
        PadStore.setBoolPref(this, "root_mode", true)
        statusView?.text = "Checking device... allow Superuser if asked (only once)."
        Thread {
            val s = RootManager.checkRoot(this)
            lastRootStatus = s
            runOnUiThread {
                statusView?.text = s.detail
                if (s.uid0) toast("Root granted - Inject option is ready")
            }
        }.start()
    }

    private fun exportPatch() {
        statusView?.text = "Checking compatibility before generating any patch..."
        Thread {
            val s = RootManager.checkRoot(this)
            lastRootStatus = s
            val zip = RootManager.buildPatchZip(this, s)
            runOnUiThread {
                if (zip == null) {
                    statusView?.text = "No patch ZIP generated: this device is not " +
                        "compatible, so a ZIP could not work and would be unsafe to flash.\n\n" + s.detail
                } else {
                    pendingExportZip = zip
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, zip.name)
                    }
                    try { startActivityForResult(intent, 104) }
                    catch (_: Exception) { toast("Could not open file save") }
                }
            }
        }.start()
    }

    private fun confirmApply() {
        AlertDialog.Builder(this)
            .setTitle("Apply mic patch?")
            .setMessage(
                "The app will re-check compatibility first and refuse if this device " +
                    "is not compatible. A backup is saved before any change. " +
                    "Temporary root is lost on restart - do not restart to flash."
            )
            .setPositiveButton("Apply") { _, _ ->
                statusView?.text = "Applying..."
                Thread {
                    val s = RootManager.checkRoot(this)
                    lastRootStatus = s
                    val msg = RootManager.applyPatch(this, s)
                    runOnUiThread { statusView?.text = msg }
                }.start()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun testInjection() {
        val first = pads.firstOrNull()
        if (first == null) {
            toast("Import a clip first, then test")
            return
        }
        SoundEngine.play(this, first, playVolume())
        statusView?.text = "Playing test clip: ${first.name}\n" +
            "Routed output device: ${SoundEngine.lastRoutedDevice}\n" +
            "If Inject is ON this should say remote_submix. Then ask a teammate " +
            "in voice chat whether they heard it - only that test proves it."
    }

    private fun launchFreeFire() {
        val pkg = when {
            GameDetect.installedGames(this).contains("com.dts.freefiremax") -> "com.dts.freefiremax"
            GameDetect.installedGames(this).contains("com.dts.freefireth") -> "com.dts.freefireth"
            else -> null
        }
        if (pkg == null) { toast("Free Fire / MAX is not installed"); return }
        try {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) startActivity(intent) else toast("Could not launch game")
        } catch (_: Exception) { toast("Could not launch game") }
    }

    private fun stopGaming() {
        PanelState.setEnabled(this, false)
        SoundEngine.stop()
        OverlayService.instance?.stopPanelAndSelf()
        XenoAccessibilityService.instance?.hidePanel()
        stopService(Intent(this, OverlayService::class.java))
        toast("Gaming panel fully OFF")
        if (tab == "gaming") showTab("gaming")
    }

    private fun settingsSection(title: String): LinearLayout {
        val box = cardBox(deepRed)
        box.addView(portalTitle(this, title, 16f, neon).apply {
            setPadding(dp(2), dp(2), dp(2), dp(8))
        })
        contentBox.addView(box)
        return box
    }

    private fun buildSettings() {
        // Reference Settings: top bar, SETTINGS title, four chamfer columns
        // VOLUME | OVERLAY | ROOT | BATTERY, extra tools below.
        contentBox.addView(topBar())
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(portalTitle(this, "/ SETTINGS", 26f))
        titleRow.addView(portalLabel(this,
            "  Tune sound, overlay, root access and battery in one place.", 11f, muted))
        contentBox.addView(titleRow)

        fun column(title: String, pill: String, pillOk: Boolean): LinearLayout {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = chamfer(neon, 16f)
                elevation = dp(10).toFloat()
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(4), dp(6), dp(4), dp(4)) }
            }
            col.addView(panelHeader(title, pill, pillOk))
            return col
        }
        fun sliderRow(col: LinearLayout, name: String, prefKey: String, defaultPct: Int,
                      onChange: ((Int) -> Unit)? = null) {
            val pct = PadStore.intPref(this, prefKey, defaultPct)
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            head.addView(portalLabel(this, name, 11f, Color.WHITE, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            head.addView(portalLabel(this, "$pct%", 11f, neon, bold = true))
            col.addView(head)
            col.addView(SeekBar(this).apply {
                max = 100; progress = pct
                progressTintList = android.content.res.ColorStateList.valueOf(neon)
                thumbTintList = android.content.res.ColorStateList.valueOf(neon)
                setPadding(0, 0, 0, dp(6))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        PadStore.setIntPref(this@MainActivity, prefKey, p)
                        onChange?.invoke(p)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) { showTab("settings") }
                })
            })
        }

        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // VOLUME
        val vol = column("VOLUME", "ON", true)
        vol.addView(portalTitle(this, "${(PadStore.volume(this) * 100).toInt()}%", 30f, neon))
        vol.addView(portalLabel(this, "MASTER VOLUME", 8f, muted, bold = true).apply {
            letterSpacing = 0.24f
        })
        sliderRow(vol, "Master", "master_pct", (PadStore.volume(this) * 100).toInt()) { p ->
            PadStore.setVolume(this, p / 100f)
        }
        sliderRow(vol, "Game Audio", "game_audio_pct", 85)
        sliderRow(vol, "Media Audio", "media_audio_pct", 80)
        sliderRow(vol, "Voice Chat", "voice_chat_pct", 70)
        vol.addView(portalLabel(this, "SOUND PRESET", 8f, muted, bold = true).apply {
            letterSpacing = 0.2f; setPadding(0, dp(4), 0, dp(4))
        })
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (preset in listOf("BASS", "BALANCED", "FOOTSTEPS")) {
            val selected = PadStore.stringPref(this, "audio_preset", "BALANCED") == preset
            presetRow.addView(Button(this).apply {
                text = preset; isAllCaps = false; textSize = 9f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
                setTextColor(Color.WHITE)
                background = if (selected) slantBtn() else chamfer(0xFF8B3A1D.toInt(), 8f)
                layoutParams = LinearLayout.LayoutParams(0, dp(30), 1f)
                    .apply { setMargins(dp(2), 0, dp(2), 0) }
                setOnClickListener {
                    PadStore.setStringPref(this@MainActivity, "audio_preset", preset)
                    PadStore.setBoolPref(this@MainActivity, "boost", preset == "BASS")
                    showTab("settings")
                }
            })
        }
        vol.addView(presetRow)
        vol.addView(portalLabel(this,
            "Output: ${if (RootManager.injectEnabled(this)) "Mic Injection" else "Speaker + Headset"}",
            10f, muted).apply { setPadding(0, dp(8), 0, 0) })
        vol.addView(toggleRow("Boost Audio", "boost", false))
        vol.addView(toggleRow("Fade-Out", "fade_out", true))
        cols.addView(vol)

        // OVERLAY
        val overlay = column("OVERLAY", "ON", true)
        overlay.addView(toggleRow("Floating Panel", "panel_overlay_pref", true))
        overlay.addView(portalLabel(this, "Show quick controls in game", 10f, muted))
        overlay.addView(toggleRow("Compact Panel", "panel_compact", true))
        overlay.addView(portalLabel(this, "Smaller floating window", 10f, muted))
        overlay.addView(toggleRow("Auto-hide Typing", "auto_hide_typing", true))
        overlay.addView(portalLabel(this, "Hide panel while keyboard is open", 10f, muted))
        sliderRow(overlay, "Overlay Opacity", "panel_opacity", 95)
        overlay.addView(statusRow("Overlay Permission",
            if (Settings.canDrawOverlays(this)) "GRANTED" else "NOT GRANTED",
            Settings.canDrawOverlays(this)) { requestOverlay() })
        overlay.addView(statusRow("Accessibility",
            if (accessibilityEnabled()) "GRANTED" else "TAP TO OPEN",
            accessibilityEnabled()) { showAccessibilityPermissionFlow() })
        cols.addView(overlay)

        // ROOT
        val rootGranted = RootManager.rootGranted(this)
        val root = column("ROOT", if (rootGranted) "GRANTED" else "CHECK", rootGranted)
        root.addView(portalTitle(this,
            if (rootGranted) "Root Access Active" else "Root Not Granted", 16f,
            if (rootGranted) green else amber()))
        root.addView(portalLabel(this,
            "Root permission is asked once. After that, Mic Inject is one click in Gaming.",
            10f, muted).apply { setPadding(0, dp(2), 0, dp(6)) })
        root.addView(toggleRow("Root Audio Mode", "root_mode", false))
        root.addView(toggleRow("Apply On Launch", "root_apply_launch", false))
        root.addView(toggleRow("Safe Mode", "root_safe_mode", false))
        root.addView(actionButton("CHECK ROOT STATUS", R.drawable.ic_shield) {
            PadStore.setBoolPref(this, "root_mode", true)
            showTab("gaming"); runRootCheck()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { setMargins(0, dp(8), 0, 0) }
        })
        cols.addView(root)

        // BATTERY
        val batt = batteryPercent()
        val batteryOk = try {
            (getSystemService(POWER_SERVICE) as android.os.PowerManager)
                .isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) { false }
        val battery = column("BATTERY", "ON", true)
        battery.addView(portalTitle(this, if (batt >= 0) "$batt%" else "--", 30f, neon))
        battery.addView(portalLabel(this, "REMAINING", 8f, muted, bold = true).apply {
            letterSpacing = 0.24f
        })
        battery.addView(SeekBar(this).apply {
            max = 100; progress = maxOf(0, batt); isEnabled = false
            progressTintList = android.content.res.ColorStateList.valueOf(neon)
            thumbTintList = android.content.res.ColorStateList.valueOf(neon)
            setPadding(0, dp(4), 0, dp(8))
        })
        battery.addView(statusRow("Never Sleeping",
            if (batteryOk) "GRANTED" else "TAP TO ALLOW", batteryOk) {
            try {
                startActivity(Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                catch (_: Exception) { toast("Could not open Settings") }
            }
        })
        battery.addView(toggleRow("Keep Background Active", "keep_background", true))
        battery.addView(portalLabel(this, "Prevent system from closing XENO in game", 10f, muted))
        battery.addView(toggleRow("Stop Sounds on Exit", "stop_on_exit", true))
        battery.addView(portalLabel(this,
            "Optimized for long gaming sessions.", 10f, muted).apply {
            setPadding(0, dp(8), 0, 0)
        })
        cols.addView(battery)
        contentBox.addView(cols)

        // Extra tools below reference viewport
        val imp = settingsSection("IMPORT & SOUND PACKS")
        imp.addView(actionButton("Custom Clip Import Manager", R.drawable.ic_plus, primary = true) { showTab("library") })
        imp.addView(label("Import Folder Location\n${PadStore.soundsDir(this).absolutePath}", 12f, muted))
        imp.addView(toggleRow("ZIP Sound Pack Auto-Extract", "zip_auto_extract", true))
        imp.addView(label("Allowed Formats: MP3, WAV, OGG, M4A, AAC, FLAC", 13f, muted))
        val impRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        impRow.addView(actionButton("Folder Import", R.drawable.ic_folder) { pickFolder() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
        })
        impRow.addView(actionButton("Sound Pack Import (zip)", R.drawable.ic_folder) { pickPack() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
        })
        imp.addView(impRow)
        imp.addView(actionButton("Stop All Sounds", R.drawable.ic_stop) { SoundEngine.stop() })

        val cats = settingsSection("CATEGORIES & CACHE")
        cats.addView(label(
            "Manage Sound Categories: ${PadStore.allCategories(this).size} categories, ${pads.size} clips",
            14f, Color.WHITE
        ))
        cats.addView(actionButton("New Category", R.drawable.ic_folder) { createCategory() })
        val cacheMb = (cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024.0 / 1024.0)
        cats.addView(label("Clear Sound Cache: %.1f MB used".format(cacheMb), 13f, muted))
        cats.addView(actionButton("Clear Cache") {
            cacheDir.deleteRecursively(); cacheDir.mkdirs(); toast("Cache cleared"); showTab("settings")
        })
        cats.addView(actionButton("Lock Vault Now (PIN)", danger = true) {
            SoundEngine.stop(); Vault.wipePlayCache(this); Vault.lock()
            pads = mutableListOf(); showPinLock()
        })
        cats.addView(actionButton("Reset All Settings to Default", danger = true) {
            AlertDialog.Builder(this)
                .setTitle("Reset all settings?")
                .setMessage("Volume, overlay and toggles return to defaults. Your imported clips stay.")
                .setPositiveButton("Reset") { _, _ ->
                    PadStore.resetSettings(this); toast("Settings reset"); showTab("settings")
                }
                .setNegativeButton("Cancel", null).show()
        })

        val about = cardBox(neon)
        about.addView(ImageView(this).apply {
            setImageResource(R.drawable.xeno_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        about.addView(portalTitle(this, "XENO SOUND PRO v4.7", 18f).apply { gravity = Gravity.CENTER })
        about.addView(label("Built for Free Fire & Free Fire MAX\nEmpty library - import your own clips.\nAndroid 10+ - Debug-signed build", 13f, muted).apply {
            gravity = Gravity.CENTER
        })
        contentBox.addView(about)
    }

    private fun createCategory() {
        val input = EditText(this).apply { hint = "Category name" }
        AlertDialog.Builder(this)
            .setTitle("New Category").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) {
                    PadStore.addCustomCategory(this, name)
                    selectedCategory = name
                    toast("Category created: $name")
                    showTab("library")
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun padOptions(pad: Pad) {
        val favLabel = if (pad.favorite) "Remove from Favorites" else "Add to Favorites"
        AlertDialog.Builder(this)
            .setTitle(pad.name)
            .setItems(arrayOf("Rename", favLabel, "Change Category", "Set Thumbnail", "Delete")) { _, which ->
                when (which) {
                    0 -> {
                        val input = EditText(this).apply { setText(pad.name) }
                        AlertDialog.Builder(this)
                            .setTitle("New name").setView(input)
                            .setPositiveButton("Save") { _, _ ->
                                pad.name = input.text.toString().ifBlank { pad.name }
                                PadStore.save(this, pads); refreshGrid()
                            }
                            .setNegativeButton("Cancel", null).show()
                    }
                    1 -> {
                        pad.favorite = !pad.favorite
                        PadStore.save(this, pads); refreshGrid()
                    }
                    2 -> {
                        val cats = PadStore.allCategories(this).toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Choose Category")
                            .setItems(cats) { _, i ->
                                pad.category = cats[i]
                                PadStore.save(this, pads); refreshGrid()
                                toast("Category: ${cats[i]}")
                            }.show()
                    }
                    3 -> {
                        pendingThumbPad = pad
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                        }
                        startActivityForResult(intent, 103)
                    }
                    4 -> {
                        pads.remove(pad)
                        if (pad.kind == "file") try { File(pad.path).delete() } catch (_: Exception) {}
                        if (pad.thumb.isNotEmpty()) try { File(pad.thumb).delete() } catch (_: Exception) {}
                        PadStore.save(this, pads); refreshGrid()
                        toast("Deleted")
                    }
                }
            }.show()
    }

    private fun pickFolder() {
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 106) }
        catch (_: Exception) { toast("Could not open folder picker") }
    }

    private fun importFolder(treeUri: Uri): Int {
        var added = 0
        val cat = if (selectedCategory in listOf(Categories.ALL, Categories.FAVORITES))
            "My Clips" else selectedCategory
        fun walk(docId: String) {
            val childrenUri = android.provider.DocumentsContract
                .buildChildDocumentsUriUsingTree(treeUri, docId)
            contentResolver.query(
                childrenUri,
                arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                ), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val childId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(childId)
                    } else {
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext in listOf("mp3", "wav", "ogg", "m4a", "aac", "flac")) {
                            val fileUri = android.provider.DocumentsContract
                                .buildDocumentUriUsingTree(treeUri, childId)
                            try {
                                val dest = File(PadStore.soundsDir(this),
                                    "pad_${System.currentTimeMillis()}_${(0..99999).random()}.$ext.xenc")
                                contentResolver.openInputStream(fileUri)?.use { input ->
                                    Vault.encryptStream(input, dest)
                                }
                                if (dest.length() > 0) {
                                    pads.add(Pad(
                                        System.currentTimeMillis() + (0..99999).random(),
                                        name.substringBeforeLast('.'), "file", dest.absolutePath,
                                        color = pads.size % PadStore.colors.size, category = cat
                                    ))
                                    added++
                                } else dest.delete()
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        }
        try { walk(android.provider.DocumentsContract.getTreeDocumentId(treeUri)) }
        catch (_: Exception) {}
        return added
    }

    private fun pickPack() {
        if (!PadStore.boolPref(this, "zip_auto_extract", true)) {
            toast("ZIP auto-extract is OFF in Settings")
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
        }
        try { startActivityForResult(intent, 105) }
        catch (_: Exception) { toast("Could not open zip picker") }
    }

    private fun importPack(uri: Uri): Int {
        var added = 0
        val packName = (queryName(uri) ?: "Sound Pack").substringBeforeLast('.')
            .ifBlank { "Sound Pack" }
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val entryName = entry.name.substringAfterLast('/')
                        val ext = entryName.substringAfterLast('.', "").lowercase()
                        if (!entry.isDirectory && ext in listOf("mp3", "wav", "ogg", "m4a", "aac", "flac")) {
                            val dest = File(PadStore.soundsDir(this),
                                "pack_${System.currentTimeMillis()}_${(0..99999).random()}.$ext.xenc")
                            Vault.encryptStream(zip, dest)
                            if (dest.length() > 0) {
                                pads.add(Pad(
                                    System.currentTimeMillis() + (0..99999).random(),
                                    entryName.substringBeforeLast('.'), "file", dest.absolutePath,
                                    color = pads.size % PadStore.colors.size, category = packName
                                ))
                                added++
                            } else dest.delete()
                        }
                        zip.closeEntry(); entry = zip.nextEntry
                    }
                }
            }
        } catch (_: Exception) {}
        if (added > 0) PadStore.addCustomCategory(this, packName)
        return added
    }

    private fun pickAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/ogg", "audio/mp4", "audio/*"))
        }
        startActivityForResult(intent, 101)
    }

    private fun importAudio(uri: Uri): Boolean {
        return try {
            val name = queryName(uri) ?: "My Sound"
            var ext = name.substringAfterLast('.', "mp3").lowercase()
            // Picker already filters audio/*; unknown extension still imports.
            if (ext !in listOf("mp3", "wav", "ogg", "m4a", "aac", "flac")) ext = "mp3"
            val dest = File(PadStore.soundsDir(this),
                "pad_${System.currentTimeMillis()}_${(0..9999).random()}.$ext.xenc")
            contentResolver.openInputStream(uri)?.use { input ->
                Vault.encryptStream(input, dest)
            } ?: return false
            if (dest.length() == 0L) { dest.delete(); return false }
            val cat = if (selectedCategory in listOf(Categories.ALL, Categories.FAVORITES))
                "My Clips" else selectedCategory
            pads.add(Pad(
                System.currentTimeMillis() + (0..999).random(),
                name.substringBeforeLast('.'), "file", dest.absolutePath,
                color = pads.size % PadStore.colors.size, category = cat
            ))
            true
        } catch (_: Exception) { false }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        when (requestCode) {
            101 -> {
                var added = 0
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        if (importAudio(clip.getItemAt(i).uri)) added++
                    }
                } else data.data?.let { if (importAudio(it)) added++ }
                if (added > 0) {
                    PadStore.save(this, pads)
                    toast("$added clip(s) added")
                    selectedCategory = Categories.ALL; searchQuery = ""
                    showTab("home")
                } else toast("Could not add audio (use MP3/WAV/OGG/M4A)")
            }
            103 -> {
                val uri = data.data ?: return
                val pad = pendingThumbPad ?: return
                try {
                    val dest = File(PadStore.thumbsDir(this), "thumb_${pad.id}.jpg.xenc")
                    contentResolver.openInputStream(uri)?.use { input ->
                        Vault.encryptStream(input, dest)
                    }
                    pad.thumb = dest.absolutePath
                    PadStore.save(this, pads); refreshGrid()
                    toast("Thumbnail set")
                } catch (_: Exception) { toast("Could not set thumbnail") }
                pendingThumbPad = null
            }
            106 -> {
                val uri = data.data ?: return
                toast("Importing clips from folder...")
                Thread {
                    val added = importFolder(uri)
                    runOnUiThread {
                        if (added > 0) {
                            PadStore.save(this, pads)
                            toast("Folder import done: $added clip(s)")
                            selectedCategory = Categories.ALL; showTab("home")
                        } else toast("No audio found in that folder")
                    }
                }.start()
            }
            105 -> {
                val uri = data.data ?: return
                Thread {
                    val added = importPack(uri)
                    runOnUiThread {
                        if (added > 0) {
                            PadStore.save(this, pads)
                            toast("Pack import done: $added clip(s)")
                            selectedCategory = Categories.ALL; showTab("home")
                        } else toast("No audio found in that pack")
                    }
                }.start()
            }
            104 -> {
                val uri = data.data ?: return
                val zip = pendingExportZip
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        if (zip != null && zip.exists()) zip.inputStream().use { it.copyTo(out) }
                        else throw IllegalStateException("No compatible patch ZIP")
                    }
                    toast("Patch ZIP saved")
                } catch (e: Exception) { toast("Could not save ZIP: ${e.message}") }
                pendingExportZip = null
            }
        }
    }

    private fun queryName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return null
    }

    private fun toggleRecord() {
        if (recorder != null) {
            try { recorder?.stop() } catch (_: Exception) {}
            recorder?.release(); recorder = null
            val rawRec = recordFile
            val f = if (rawRec != null && rawRec.exists() && rawRec.length() > 0) {
                val enc = File(PadStore.soundsDir(this),
                    "voice_${System.currentTimeMillis()}.m4a.xenc")
                val ok = Vault.encryptStream(rawRec.inputStream(), enc)
                rawRec.delete()
                if (ok) enc else null
            } else null
            if (f != null && f.exists() && f.length() > 0) {
                val cat = if (selectedCategory in listOf(Categories.ALL, Categories.FAVORITES))
                    "My Clips" else selectedCategory
                pads.add(Pad(
                    System.currentTimeMillis(),
                    "Voice ${pads.count { it.name.startsWith("Voice") } + 1}",
                    "file", f.absolutePath,
                    color = pads.size % PadStore.colors.size, category = cat
                ))
                PadStore.save(this, pads); refreshGrid()
                toast("Recording saved - tap the pad to play")
            }
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201)
            toast("Allow microphone permission, then tap Record again")
            return
        }
        val f = File(cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        recordFile = f
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        rec.setOutputFile(f.absolutePath)
        rec.prepare(); rec.start()
        recorder = rec
        toast("Recording... tap Record again to stop")
    }

    private fun requestOverlay() {
        toast("Turn ON \"Display over other apps\" for XENO SOUND PRO")
        try {
            startActivity(Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ))
        } catch (_: Exception) {}
    }

    /** Glip-style accessibility permission flow: explain first, then
     *  send the user to Settings with exact steps. Mic is used only
     *  during a gaming session; screen content is never read. */
    private fun showAccessibilityPermissionFlow() {
        if (accessibilityEnabled()) {
            toast("Accessibility already ON - mic gate ready")
            appendLog("Accessibility: GRANTED (mic gate ready)")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Give accessibility permission")
            .setMessage(
                "Your voice will be heard by teammates in game voice chat.\n\n" +
                "1. Tap Give permission below.\n" +
                "2. Scroll down and find Installed services / Downloaded apps.\n" +
                "3. Tap XENO SOUND PRO and turn it ON.\n\n" +
                "XENO uses this only to detect Free Fire in the foreground " +
                "and use your microphone during a gaming session, so clips " +
                "mix with your real voice. It does not read screen content, " +
                "auto-click, or record your mic outside gaming."
            )
            .setPositiveButton("Give permission") { _, _ ->
                appendLog("Accessibility: opening Settings (Installed services > XENO SOUND PRO > ON)")
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                catch (_: Exception) { toast("Could not open Settings") }
            }
            .setNegativeButton("Deny permission") { _, _ ->
                appendLog("Accessibility: denied by user - mic gate uses panel state only")
            }
            .show()
    }

    private fun appendLog(line: String) = TerminalLog.add(line)

    // START GAMING MODE boost: permissions -> root -> virtual mic inject ->
    // floating panel (over game only) -> launch Free Fire. Safe routes only:
    // open-source AudioPolicy injector, no driver loader, no game hook.
    @Volatile private var boosting = false
    private fun boostGaming() {
        if (boosting) { appendLog("BOOST already running - wait for READY/FAILED line"); return }
        if (!Settings.canDrawOverlays(this)) {
            appendLog("Overlay permission missing - opening settings")
            requestOverlay(); return
        }
        boosting = true
        appendLog("BOOST start")
        appendLog("Overlay: GRANTED")
        appendLog("Accessibility: " + if (accessibilityEnabled()) "GRANTED" else "not enabled (panel still works via overlay)")
        appendLog("Microphone: " + if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) "GRANTED" else "missing - tap Microphone row")
        Thread {
            // Safe booster: own cache trim + GC only. Never kill system/game.
            try {
                val freed = cacheDir.walkBottomUp().sumOf { if (it.isFile) it.length() else 0L }
                cacheDir.deleteRecursively(); cacheDir.mkdirs()
                System.gc()
                appendLog("Boost: cache cleared (" + (freed / 1024) + " KB), RAM trimmed")
            } catch (_: Exception) { appendLog("Boost: cache trim skipped") }
            val nm = getSystemService(android.app.NotificationManager::class.java)
            appendLog("Do Not Disturb: " +
                if (nm != null && nm.currentInterruptionFilter !=
                    android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
                    "ON" else "OFF - turn ON in quick settings for no disturbance")
            val st = RootManager.checkRoot(this)
            appendLog("Root: " + if (st.uid0) "OK (uid=0)" else "not granted")
            if (st.uid0 && !RootManager.injectEnabled(this)) {
                appendLog("Virtual mic inject: starting open-source injector route...")
                val injectResult = RootManager.inject(this, true) { line -> appendLog(line) }
                injectResult.lineSequence().filter { it.isNotBlank() }.forEach { appendLog(it) }
                appendLog("MIC STATUS: " + VirtualMicEngine.routeState())
            } else if (RootManager.injectEnabled(this)) {
                appendLog("Virtual mic inject: already ON")
            } else {
                appendLog("Virtual mic: root needed once, panel will still open")
            }
            boosting = false
            runOnUiThread {
                startGaming()
                appendLog("Floating panel ON (over game)")
                appendLog("Launching Free Fire...")
                launchFreeFire()
            }
        }.start()
    }

    private fun startGaming() {
        if (!Settings.canDrawOverlays(this)) { requestOverlay(); return }
        PanelState.setEnabled(this, true)
        val intent = Intent(this, OverlayService::class.java).putExtra("gaming", true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (_: Exception) { startService(intent) }
        toast("Gaming panel ON - open Free Fire and play sounds from the panel")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        TerminalLog.removeListener(terminalListener)
        try { recorder?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
