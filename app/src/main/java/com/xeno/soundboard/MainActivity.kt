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
 * XENO SOUND PRO v3.3 - English-only premium gaming soundboard.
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
        pads = PadStore.load(this)
        showPortalSplash()
    }

    override fun onResume() {
        super.onResume()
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
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0A0302.toInt(), 0xFF2A0E05.toInt(), 0xFF1A0505.toInt()))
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
                danger -> glass(16, 0xCC3A0D14.toInt(), red)
                primary -> grad(16)
                else -> glass(16, 0xCC0D1626.toInt(), neon)
            }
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
        setPadding(dp(26), dp(12), dp(26), dp(12))
        background = slanted(0xD90A0E18.toInt(), stroke)
        elevation = dp(8).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(6), 0, dp(6)) }
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0A0302.toInt(), 0xFF2A0E05.toInt(), 0xFF1A0505.toInt())
            )
        }
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        root.addView(ScrollView(this).apply {
            addView(contentBox)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        navBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF2050816.toInt()); setStroke(dp(1), 0xFF6B2D1D.toInt())
            }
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
                setPadding(dp(4), dp(6), dp(4), dp(4))
                background = if (selected) glass(14, 0xCC0D2438.toInt(), neon) else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showTab(key) }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon); alpha = if (selected) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            })
            item.addView(TextView(this).apply {
                this.text = text; textSize = 11f
                setTextColor(if (selected) neon else muted); gravity = Gravity.CENTER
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
            r.setDataSource(pad.path)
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
                background = if (selected) grad(18) else glass(18, 0xCC0A1428.toInt(), 0xFF8B3A1D.toInt())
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
        // Clear Home in portal slanted frame: only title, one + Import,
        // and ALL imported voice packs (no category filter on Home).
        pads = PadStore.load(this)
        val frame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(16), dp(28), dp(16))
            background = slanted(0xCC140705.toInt(), neon)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        frame.addView(label("XENO SOUND PRO", 18f, neon, bold = true).apply {
            letterSpacing = 0.06f
        })
        frame.addView(label("WELCOME TO", 11f, muted, bold = true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.3f
        })
        frame.addView(label("Your Sound Library", 28f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
        })
        frame.addView(label("Import your own sounds and play them in any game.", 12f, muted).apply {
            gravity = Gravity.CENTER
        })
        frame.addView(actionButton("+ Import", R.drawable.ic_plus, primary = true) { pickAudio() })
        gridBox = GridLayout(this).apply { columnCount = 3 }
        frame.addView(gridBox)
        contentBox.addView(frame)
        refreshGrid()
        if (pads.isEmpty()) frame.addView(label(
            "No sounds yet - your imported sounds will appear here.", 13f, muted))
    }

    private fun wideCard(pad: Pad): View {
        val playing = SoundEngine.isPlaying(pad.id)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xCC0A2A44.toInt(), 0xCC1B0B3A.toInt())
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
                try { setImageBitmap(BitmapFactory.decodeFile(pad.thumb)) } catch (_: Exception) {}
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
        contentBox.addView(label(if (favoritesOnly) "Favorites" else "Library", 22f, neon, bold = true))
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
        gridBox = GridLayout(this).apply { columnCount = 3 }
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
        val cellW = (screenW - dp(32) - dp(24)) / 3
        for (pad in shown) grid.addView(padCard(pad, cellW))
    }

    private fun padCard(pad: Pad, cellW: Int): View {
        val playing = SoundEngine.isPlaying(pad.id)
        val accent = PadStore.accents[pad.color % PadStore.accents.size]
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    if (playing) 0xFF4A2408.toInt() else PadStore.colors[pad.color % PadStore.colors.size],
                    0xCC120A2E.toInt()
                )
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(if (playing) 2 else 1), if (playing) neon else accent)
            }
            elevation = dp(6).toFloat()
            layoutParams = GridLayout.LayoutParams().apply {
                width = cellW; height = dp(138); setMargins(dp(4), dp(4), dp(4), dp(4))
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
                try { setImageBitmap(BitmapFactory.decodeFile(pad.thumb)) } catch (_: Exception) {}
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
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = glass(16, 0xCC0A1428.toInt(), 0xFF8B3A1D.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            if (action != null) setOnClickListener { action() }
        }
        row.addView(label(title, 13f, Color.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(label(value, 12f, if (ok) green else 0xFFFFC400.toInt(), bold = true))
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
            isChecked = PadStore.boolPref(this@MainActivity, key, default)
            setOnCheckedChangeListener { _, checked -> PadStore.setBoolPref(this@MainActivity, key, checked) }
        })
        return row
    }

    private fun buildGaming() {
        // Landscape portal layout like the reference: left = title/status/
        // start, right = permissions + audio injection.
        val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = slanted(0xCC140705.toInt(), neon)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f)
                .apply { setMargins(0, 0, dp(8), 0) }
        }
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        columns.addView(leftCol); columns.addView(rightCol)
        contentBox.addView(columns)
        leftCol.addView(label("XENO SOUND PRO", 13f, neon, bold = true))
        leftCol.addView(label("FREE FIRE\nGAMING MODE", 30f, Color.WHITE, bold = true))
        leftCol.addView(label("Optimize performance. Inject mic audio. Play without limits.", 12f, muted))
        val installed = GameDetect.installedGames(this)
        val usage = GameDetect.hasUsageAccess(this)
        val overlayOk = Settings.canDrawOverlays(this)
        val ffMax = installed.contains("com.dts.freefiremax")
        leftCol.addView(label(
            if (installed.isEmpty()) "FF NOT DETECTED" else "FF DETECTED - ${if (ffMax) "FREE FIRE MAX" else "FREE FIRE"}",
            12f, green, bold = true
        ).apply {
            background = glass(12, 0xCC06240F.toInt(), green)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        })

        val status = cardBox(green)
        status.addView(label(
            "GAME STATUS: ${if (installed.isEmpty()) "NOT INSTALLED" else "READY TO PLAY"}",
            16f, green, bold = true
        ))
        status.addView(label(
            "Detects Free Fire (Installed & Active)\nFree Fire MAX (Installed & Active)",
            13f, muted
        ))
        status.addView(actionButton("Launch Free Fire & Overlay", R.drawable.ic_game, primary = true) {
            startGaming(); launchFreeFire()
        })
        leftCol.addView(status)

        val panelCard = cardBox(neon)
        val panelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        panelRow.addView(label("FLOATING GAMING PANEL OVERLAY", 15f, Color.WHITE, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        panelRow.addView(Switch(this).apply {
            isChecked = PanelState.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                if (checked) startGaming() else stopGaming()
            }
        })
        panelCard.addView(panelRow)
        panelCard.addView(label(
            "Active in-game overlay over Free Fire & Free Fire MAX. " +
                "Tap the floating icon during a match to play sounds instantly. " +
                "Panel OFF: red OFF button, bubble long-press, or notification.",
            13f, muted
        ))
        panelCard.addView(Button(this).apply {
            text = "START\nGAMING\nMODE"; isAllCaps = false; textSize = 16f
            typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(neon, blue, deepRed)
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(90).toFloat()
                setStroke(dp(2), neon)
            }
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(10), 0, dp(10))
            }
            setOnClickListener { startGaming() }
        })
        leftCol.addView(panelCard)

        val permCard = cardBox(blue)
        permCard.addView(statusRow(
            "Display Over Other Apps (Overlay)",
            if (overlayOk) "GRANTED" else "NOT GRANTED", overlayOk
        ) { requestOverlay() })
        permCard.addView(statusRow(
            "Usage Access (auto game detect)",
            if (usage) "GRANTED" else "NOT GRANTED", usage
        ) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                toast("Find XENO SOUND PRO and turn Usage Access ON")
            } catch (_: Exception) { toast("Could not open Settings") }
        })
        permCard.addView(statusRow(
            "Accessibility Service (Mic panel)",
            if (accessibilityEnabled()) "GRANTED" else "TAP TO OPEN",
            accessibilityEnabled()
        ) {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: Exception) { toast("Could not open Settings") }
        })
        permCard.addView(statusRow(
            "Microphone Permission",
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED) "GRANTED" else "TAP TO ALLOW",
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        ) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201) })
        permCard.addView(statusRow(
            "Root Audio Injection Mode",
            if (RootManager.rootGranted(this)) "GRANTED" else "OPTIONAL / NOT REQUIRED",
            RootManager.rootGranted(this)
        ) { runRootCheck() })
        val batteryOk = try {
            (getSystemService(POWER_SERVICE) as android.os.PowerManager)
                .isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) { false }
        permCard.addView(statusRow(
            "Battery: Never Sleep (anti auto-off)",
            if (batteryOk) "GRANTED" else "TAP TO ALLOW",
            batteryOk
        ) {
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
        rightCol.addView(permCard)
        rightCol.addView(label(
            "Accessibility is only for the panel and game detection - no auto-click, macro or cheat.",
            12f, muted
        ))

        // Virtual mic / root auto patch
        val mic = cardBox(deepRed)
        mic.addView(label("AUDIO INJECTION", 17f, Color.WHITE, bold = true))
        val granted = RootManager.rootGranted(this)
        val compatible = RootManager.lastCompatible(this)
        val injectOn = RootManager.injectEnabled(this)
        mic.addView(label(
            when {
                injectOn -> "Mic Inject: ON - test in a real voice chat to confirm."
                granted && compatible -> "Root granted. Mic Inject is ready - one tap, no repeated permission."
                granted -> "Root granted, but this device was not compatible at last check (see report below)."
                else -> "Root not granted yet. Enable Root Mode once; after permission, the one-click Inject option appears."
            },
            13f, muted
        ))
        val rootRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        rootRow.addView(label("Root Mode", 15f, Color.WHITE, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        rootRow.addView(Switch(this).apply {
            isChecked = granted || PadStore.boolPref(this@MainActivity, "root_mode", false)
            setOnCheckedChangeListener { _, checked ->
                PadStore.setBoolPref(this@MainActivity, "root_mode", checked)
                if (checked) runRootCheck() else {
                    RootManager.setInjectEnabled(this@MainActivity, false)
                    statusView?.text = "Root Mode OFF"
                }
            }
        })
        mic.addView(rootRow)

        // One-click inject: visible after root permission is granted.
        mic.addView(actionButton(
            if (injectOn) "Mic Inject: ON (tap to turn OFF)" else "Mic Inject (one click)",
            R.drawable.ic_mic, primary = true
        ) {
            if (!PadStore.boolPref(this, "root_mode", false) && !RootManager.rootGranted(this)) {
                toast("Turn Root Mode ON first and allow Superuser once")
                return@actionButton
            }
            val turningOn = !RootManager.injectEnabled(this)
            fun doInject() {
                statusView?.text = "Working..."
                Thread {
                    val msg = RootManager.inject(this, turningOn)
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
        })
        mic.addView(actionButton("Check Device / Compatibility", R.drawable.ic_shield) { runRootCheck() })
        mic.addView(actionButton("Test Audio Injection", R.drawable.ic_mic) { testInjection() })
        mic.addView(actionButton("Export Diagnostic Log", R.drawable.ic_shield) {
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

        val patchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun patchBtn(text: String, action: () -> Unit): Button =
            actionButton(text, onClick = action).apply {
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            }
        patchRow.addView(patchBtn("Export Patch ZIP") { exportPatch() })
        patchRow.addView(patchBtn("Apply Patch") { confirmApply() })
        mic.addView(patchRow)
        val patchRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        patchRow2.addView(patchBtn("Verify Installation") {
            statusView?.text = "Verifying..."
            Thread {
                val msg = RootManager.verify(this)
                runOnUiThread { statusView?.text = msg }
            }.start()
        })
        patchRow2.addView(patchBtn("Rollback") {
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
        mic.addView(patchRow2)
        rightCol.addView(mic)

        statusView = label("", 13f, muted)
        rightCol.addView(statusView)
        rightCol.addView(label(
            "Warning: temporary (per-boot) root is lost on restart/power-off. " +
                "Do not restart to flash a module or you will lose root. " +
                "Misusing root in game can risk an account ban. This app does not " +
                "modify game memory or bypass anti-cheat.",
            12f, 0xFFFF9E9E.toInt()
        ))

        val opts = cardBox(blue)
        opts.addView(toggleRow("Auto-hide when typing", "auto_hide_typing", true))
        opts.addView(toggleRow("Pin floating panel", "pin_panel", false))
        opts.addView(toggleRow("Stop all sounds on game exit", "stop_on_exit", true))
        opts.addView(label("Floating panel size: ${if (PadStore.boolPref(this, "panel_compact", true)) "Compact" else "Normal"} (change in Settings)", 13f, muted))
        rightCol.addView(opts)

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(actionButton("STOP GAMING MODE", danger = true) { stopGaming() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) }
        })
        bottom.addView(actionButton("LAUNCH FREE FIRE", primary = true) { launchFreeFire() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(3), dp(6), dp(3), dp(6)) }
        })
        rightCol.addView(bottom)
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
        box.addView(label(title, 15f, Color.WHITE, bold = true).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(blue, deepRed)
            ).apply { cornerRadius = dp(12).toFloat() }
            setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        contentBox.addView(box)
        return box
    }

    private fun buildSettings() {
        contentBox.addView(label("SETTINGS", 22f, Color.WHITE, bold = true).apply { background = slanted(0xCC140705.toInt(), neon); setPadding(dp(28), dp(10), dp(28), dp(10)) })
        contentBox.addView(label("App Configuration & Audio Engine", 13f, muted))

        val audio = settingsSection("Audio & Playback Settings")
        audio.addView(label("Master Sound Volume: ${(PadStore.volume(this) * 100).toInt()}%", 14f, Color.WHITE))
        audio.addView(SeekBar(this).apply {
            max = 100; progress = (PadStore.volume(this@MainActivity) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setVolume(this@MainActivity, p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { showTab("settings") }
            })
        })
        audio.addView(toggleRow("Boost Audio (Gaming Mode)", "boost", false))
        audio.addView(toggleRow("Stop All Sounds on Game Exit", "stop_on_exit", true))
        audio.addView(toggleRow("Playback Fade-Out", "fade_out", true))
        audio.addView(label(
            "Audio Routing: ${if (RootManager.injectEnabled(this)) "Mic Injection" else "Speaker (mic not active)"}",
            13f, muted
        ))
        audio.addView(actionButton("Stop All Sounds", R.drawable.ic_stop) { SoundEngine.stop() })

        val imp = settingsSection("Sound Pack & Import Settings")
        imp.addView(actionButton("Custom Clip Import Manager", R.drawable.ic_plus, primary = true) { showTab("library") })
        imp.addView(label("Import Folder Location\n${PadStore.soundsDir(this).absolutePath}", 12f, muted))
        imp.addView(toggleRow("ZIP Sound Pack Auto-Extract", "zip_auto_extract", true))
        imp.addView(label("Allowed Formats: MP3, WAV, OGG, M4A, AAC, FLAC", 13f, muted))
        imp.addView(actionButton("Folder Import", R.drawable.ic_folder) { pickFolder() })
        imp.addView(actionButton("Sound Pack Import (zip)", R.drawable.ic_folder) { pickPack() })

        val overlay = settingsSection("Gaming Overlay & Permissions")
        overlay.addView(toggleRow("Floating Panel Overlay", "panel_overlay_pref", true))
        overlay.addView(label("Floating Panel Opacity: ${PadStore.intPref(this, "panel_opacity", 95)}%", 14f, Color.WHITE))
        overlay.addView(SeekBar(this).apply {
            max = 70; progress = PadStore.intPref(this@MainActivity, "panel_opacity", 95) - 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setIntPref(this@MainActivity, "panel_opacity", p + 30)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { showTab("settings") }
            })
        })
        overlay.addView(toggleRow("Compact Floating Panel Size", "panel_compact", true))
        overlay.addView(statusRow("Overlay Permission Status",
            if (Settings.canDrawOverlays(this)) "GRANTED" else "NOT GRANTED",
            Settings.canDrawOverlays(this)) { requestOverlay() })
        overlay.addView(statusRow("Accessibility Permission",
            if (accessibilityEnabled()) "GRANTED" else "TAP TO OPEN",
            accessibilityEnabled()) {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: Exception) { toast("Could not open Settings") }
        })
        overlay.addView(toggleRow("Root Audio Mode (Optional)", "root_mode", false))
        overlay.addView(label(
            "Root permission is asked once. After that, Mic Inject is one click in Gaming.",
            12f, muted
        ))

        val cats = settingsSection("Category Management & Cache")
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
        about.addView(label("XENO SOUND PRO v3.3", 17f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
        })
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
                                    "pad_${System.currentTimeMillis()}_${(0..99999).random()}.$ext")
                                contentResolver.openInputStream(fileUri)?.use { input ->
                                    dest.outputStream().use { input.copyTo(it) }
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
                                "pack_${System.currentTimeMillis()}_${(0..99999).random()}.$ext")
                            dest.outputStream().use { out -> zip.copyTo(out) }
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
                "pad_${System.currentTimeMillis()}_${(0..9999).random()}.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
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
                    val dest = File(PadStore.thumbsDir(this), "thumb_${pad.id}.jpg")
                    contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { input.copyTo(it) }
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
            val f = recordFile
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
        val f = File(PadStore.soundsDir(this), "voice_${System.currentTimeMillis()}.m4a")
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
        try { recorder?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
