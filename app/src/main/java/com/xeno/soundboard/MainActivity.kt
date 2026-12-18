package com.xeno.soundboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.Toast
import java.io.File
import java.util.zip.ZipInputStream

class MainActivity : Activity() {

    private lateinit var pads: MutableList<Pad>
    private lateinit var contentBox: LinearLayout
    private lateinit var navBox: LinearLayout
    private var gridBox: GridLayout? = null
    private var statusView: TextView? = null
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var rootMode = false
    private var tab = "library"
    private var selectedCategory: String = Categories.ALL
    private var searchQuery: String = ""
    private var pendingThumbPad: Pad? = null

    private val neon = 0xFF00C8FF.toInt()
    private val blue = 0xFF2E7DFF.toInt()
    private val obsidian = 0xFF05070D.toInt()
    private val graphite = 0xCC11161F.toInt()
    private val muted = 0xFF8FA8C8.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pads = PadStore.load(this)
        buildShell()
        showTab("library")
    }

    override fun onResume() {
        super.onResume()
        SoundEngine.onStatusChanged = { runOnUiThread { refreshGrid() } }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun glass(radius: Int = 20, fill: Int = graphite, stroke: Int = neon): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            setStroke(dp(1), stroke)
        }

    private fun label(text: String, size: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(4))
        }

    private fun actionButton(text: String, iconRes: Int = 0, primary: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; isAllCaps = false
            textSize = 14f
            setTextColor(if (primary) 0xFF04121F.toInt() else Color.WHITE)
            if (primary) typeface = Typeface.DEFAULT_BOLD
            background = if (primary) GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(neon, blue)
            ).apply { cornerRadius = dp(16).toFloat() }
            else glass(16, 0xCC0D1626.toInt(), neon)
            if (iconRes != 0) {
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = dp(8)
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { setMargins(0, dp(5), 0, dp(5)) }
        }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF05070D.toInt(), 0xFF0A0F1A.toInt(), 0xFF06121F.toInt())
            )
        }
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        val scroll = ScrollView(this).apply {
            addView(contentBox)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)

        navBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF20A0E18.toInt())
                setStroke(dp(1), 0xFF12314A.toInt())
            }
        }
        root.addView(navBox)
        setContentView(root)
        refreshNav()
    }

    private fun refreshNav() {
        navBox.removeAllViews()
        val items = listOf(
            Triple("library", "Library", R.drawable.ic_library),
            Triple("favorites", "Favorites", R.drawable.ic_star),
            Triple("gaming", "Gaming", R.drawable.ic_game),
            Triple("settings", "Settings", R.drawable.ic_settings)
        )
        for ((key, text, icon) in items) {
            val selected = tab == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(6), dp(6), dp(4))
                background = if (selected) glass(14, 0xCC0D2438.toInt(), neon) else null
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showTab(key) }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                alpha = if (selected) 1f else 0.55f
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            })
            item.addView(TextView(this).apply {
                this.text = text; textSize = 12f
                setTextColor(if (selected) neon else muted)
                gravity = Gravity.CENTER
            })
            navBox.addView(item)
        }
    }

    private fun showTab(key: String) {
        tab = key
        if (key == "favorites") selectedCategory = Categories.FAVORITES
        if (key == "library" && selectedCategory == Categories.FAVORITES) {
            selectedCategory = Categories.ALL
        }
        refreshNav()
        contentBox.removeAllViews()
        gridBox = null
        when (key) {
            "library", "favorites" -> buildLibrary()
            "gaming" -> buildGaming()
            else -> buildSettings()
        }
    }

    private fun headerCard(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = glass(24, 0xCC0B1424.toInt(), neon)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
            elevation = dp(10).toFloat()
        }
        header.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
                .apply { setMargins(0, 0, dp(14), 0) }
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label("XENO", 13f, neon, bold = true).apply { letterSpacing = 0.4f })
        texts.addView(label("SOUND PRO", 26f, Color.WHITE, bold = true))
        texts.addView(label("Custom sound library • Free Fire gaming panel", 12f, muted))
        header.addView(texts)
        header.alpha = 0f; header.translationY = dp(24).toFloat()
        header.animate().alpha(1f).translationY(0f).setDuration(450).start()
        return header
    }

    private fun buildLibrary() {
        contentBox.addView(headerCard())

        // Search
        val search = EditText(this).apply {
            hint = "Search clip / খুঁজো…"
            setHintTextColor(muted)
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = glass(18, 0xCC0D1626.toInt(), 0xFF1D4E6B.toInt())
            setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
            if (searchQuery.isNotEmpty()) setText(searchQuery)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshGrid()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        contentBox.addView(search)

        // Category cards (horizontal)
        val cats = listOf(Categories.ALL, Categories.FAVORITES) + PadStore.allCategories(this)
        val cardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (cat in cats) {
            val count = when (cat) {
                Categories.ALL -> pads.size
                Categories.FAVORITES -> pads.count { it.favorite }
                else -> pads.count { it.category == cat }
            }
            val selected = selectedCategory == cat
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = if (selected) GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, intArrayOf(neon, blue)
                ).apply { cornerRadius = dp(18).toFloat() }
                else glass(18, 0xCC0D1626.toInt(), 0xFF1D4E6B.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(8), dp(10)) }
                elevation = dp(6).toFloat()
                setOnClickListener {
                    selectedCategory = cat
                    if (cat == Categories.FAVORITES) tab = "favorites" else if (tab == "favorites") tab = "library"
                    showTab(tab)
                }
            }
            card.addView(TextView(this).apply {
                text = cat; textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (selected) 0xFF04121F.toInt() else Color.WHITE)
            })
            card.addView(TextView(this).apply {
                text = "$count clips"; textSize = 11f
                setTextColor(if (selected) 0xFF0A2A3F.toInt() else muted)
            })
            cardRow.addView(card)
        }
        contentBox.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(cardRow)
        })

        // Quick actions
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun halfBtn(text: String, icon: Int, primary: Boolean, action: () -> Unit): Button =
            actionButton(text, icon, primary, action).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
            }
        actions.addView(halfBtn("Import Audio", R.drawable.ic_plus, true) { pickAudio() })
        actions.addView(halfBtn("Record Voice", R.drawable.ic_mic, false) { toggleRecord() })
        actions.addView(halfBtn("Stop", R.drawable.ic_stop, false) { SoundEngine.stop(); refreshGrid() })
        contentBox.addView(actions)
        contentBox.addView(actionButton("Folder Import — download করা সব clip একসাথে", R.drawable.ic_folder, true) { pickFolder() })
        contentBox.addView(actionButton("Sound Pack Import (zip) — expandable packs", R.drawable.ic_folder) { pickPack() })

        contentBox.addView(label(
            "Tap = play/stop • Star = favorite • Long press = rename/category/thumbnail/delete\n" +
                "তোমার download করা clip Import/Folder/Pack দিয়ে যোগ করো — category বেছে নিলে ওই category-তেই যাবে।",
            12f, muted
        ))

        gridBox = GridLayout(this).apply { columnCount = 3 }
        contentBox.addView(gridBox)
        refreshGrid()
    }

    private fun filteredPads(): List<Pad> {
        var list: List<Pad> = when (selectedCategory) {
            Categories.ALL -> pads
            Categories.FAVORITES -> pads.filter { it.favorite }
            else -> pads.filter { it.category == selectedCategory }
        }
        if (searchQuery.isNotBlank()) {
            val q = searchQuery.lowercase()
            list = list.filter {
                it.name.lowercase().contains(q) || it.category.lowercase().contains(q) ||
                    it.path.lowercase().contains(q)
            }
        }
        return list
    }

    private fun refreshGrid() {
        val grid = gridBox ?: return
        grid.removeAllViews()
        val shown = filteredPads()
        if (shown.isEmpty()) {
            grid.addView(label(if (pads.isEmpty()) "Library খালি — কোনো preset sound নাই।\nউপরের Import Audio / Folder Import দিয়ে তোমার clip যোগ করো।" else "কোনো clip পাওয়া যায় নাই। Import করে যোগ করো।", 15f, neon))
            return
        }
        val screenW = resources.displayMetrics.widthPixels
        val cellW = (screenW - dp(32) - dp(24)) / 3
        for (pad in shown) {
            grid.addView(padCard(pad, cellW))
        }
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
                    if (playing) 0xFF0B3550.toInt() else PadStore.colors[pad.color % PadStore.colors.size],
                    0xCC050A14.toInt()
                )
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(if (playing) 2 else 1), if (playing) neon else accent)
            }
            elevation = dp(6).toFloat()
            layoutParams = GridLayout.LayoutParams().apply {
                width = cellW
                height = dp(118)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            setOnClickListener {
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(80)
                    .withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(130).start() }
                    .start()
                SoundEngine.play(this@MainActivity, pad, PadStore.volume(this@MainActivity))
                refreshGrid()
            }
            setOnLongClickListener { padOptions(pad); true }
        }
        // Top row: thumbnail / play icon + star
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (pad.thumb.isNotEmpty() && File(pad.thumb).exists()) {
            top.addView(ImageView(this).apply {
                try { setImageBitmap(BitmapFactory.decodeFile(pad.thumb)) } catch (_: Exception) {}
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            })
        } else {
            top.addView(ImageView(this).apply {
                setImageResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            })
        }
        top.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })
        top.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_star)
            alpha = if (pad.favorite) 1f else 0.3f
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
            setOnClickListener {
                pad.favorite = !pad.favorite
                PadStore.save(this@MainActivity, pads)
                refreshGrid()
            }
        })
        card.addView(top)
        card.addView(TextView(this).apply {
            text = pad.name; textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(0, dp(6), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = if (playing) "Playing…" else pad.category
            textSize = 10f
            setTextColor(if (playing) neon else muted)
            maxLines = 1
        })
        return card
    }

    private fun buildGaming() {
        contentBox.addView(headerCard())
        contentBox.addView(label("Free Fire Gaming Mode", 20f, neon, bold = true))

        val installed = GameDetect.installedGames(this)
        val usage = GameDetect.hasUsageAccess(this)
        val overlayOk = Settings.canDrawOverlays(this)
        contentBox.addView(label(
            buildString {
                append("Game detect: ")
                append(
                    if (installed.isEmpty()) "Free Fire / MAX install পাওয়া যায় নাই"
                    else installed.joinToString(", ") { GameDetect.gameLabel(it) } + " install আছে"
                )
                append("\nUsage Access (auto-detect): ${if (usage) "ON" else "OFF"}")
                append("\nOverlay permission: ${if (overlayOk) "ON" else "OFF"}")
                append("\n\nGaming panel চালু থাকলে Free Fire খুললেই panel auto-expand হবে " +
                    "(Usage Access বা Accessibility ON থাকলে)। Panel drag, minimize, " +
                    "category chip, favorite — সব game-এর উপর থেকেই, landscape-এও।\n" +
                    "Panel বন্ধ: panel-এর লাল OFF ✕ button, অথবা X bubble long-press, " +
                    "অথবা notification থেকে \"Panel বন্ধ করো\"। App Recents থেকে " +
                    "সরালেও panel বন্ধ হয়ে যাবে।")
            },
            14f, muted
        ))

        contentBox.addView(actionButton("Gaming Panel চালু করো", R.drawable.ic_game, true) { startGaming() })
        contentBox.addView(actionButton("Gaming Panel বন্ধ করো (OFF)", R.drawable.ic_close) {
            PanelState.setEnabled(this, false)
            SoundEngine.stop()
            OverlayService.instance?.stopPanelAndSelf()
            XenoAccessibilityService.instance?.hidePanel()
            stopService(Intent(this, OverlayService::class.java))
            toast("Gaming panel পুরা বন্ধ — X bubble আর আসবে না")
        })
        contentBox.addView(actionButton("Usage Access দাও (auto game detect)", R.drawable.ic_shield) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                toast("XENO SOUND PRO খুঁজে Usage Access ON করো")
            } catch (_: Exception) { toast("Settings খোলা যায় নাই") }
        })
        contentBox.addView(label(
            "Accessibility দিয়ে auto-detect + panel:\n" +
                "১. নিচের button চাপ দাও\n" +
                "২. Settings-এ \"XENO SOUND PRO Overlay\" খুঁজো\n" +
                "৩. ON করে Allow দাও\n" +
                "Accessibility শুধু panel + game detect-এর জন্য — auto-click/macro/cheat নাই।",
            13f, muted
        ))
        contentBox.addView(actionButton("Accessibility Settings খোলো", R.drawable.ic_settings) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) { toast("Settings খোলা যায় নাই") }
        })

        // Headphone / mic honesty + root virtual mic
        contentBox.addView(label("Headphone + Teammate Mic", 20f, neon, bold = true))
        contentBox.addView(label(
            "Headphone ব্যবহার করলে speaker-এর sound mic-এ যাবে না, teammate শুনবে না। " +
                "Teammate-এর কাছে sound পাঠাতে হলে virtual mic লাগবে, যার জন্য root + " +
                "kernel ALSA loopback (snd-aloop) + audio HAL virtual input দরকার। " +
                "নিচে Root Mode চালু করে check করলেই app ঠিকঠাক বলে দেবে তোমার " +
                "phone-এ কি আছে আর কি missing। Fake success দেখানো হবে না।",
            14f, muted
        ))

        val rootSwitch = Switch(this).apply {
            text = "Root Mode (default OFF)"
            setTextColor(Color.WHITE); textSize = 15f
            isChecked = rootMode
            setOnCheckedChangeListener { _, checked ->
                if (checked) confirmRootMode(this) else {
                    rootMode = false
                    statusView?.text = "Root Mode OFF"
                }
            }
        }
        contentBox.addView(rootSwitch)
        contentBox.addView(actionButton("Root / Virtual Mic check করো", R.drawable.ic_shield) {
            if (!rootMode) {
                toast("আগে Root Mode ON করো")
            } else {
                statusView?.text = "Check হইতেছে… Superuser Allow চাইলে দাও"
                Thread {
                    val s = RootManager.checkRoot(this)
                    runOnUiThread { statusView?.text = s.detail }
                }.start()
            }
        })
        contentBox.addView(actionButton("Virtual Mic Module zip বের করো (KernelSU/Magisk)", R.drawable.ic_folder) {
            exportModuleZip()
        })
        statusView = label("", 13f, muted)
        contentBox.addView(statusView)
        contentBox.addView(label(
            "সতর্কতা: Temporary root restart/power-off করলেই চলে যাবে। " +
                "Module flash-এর আগে backup রাখো। Game-এ root ভুলভাবে ব্যবহার করলে " +
                "account ban হতে পারে। এই app game memory modify করে না, anti-cheat bypass করে না।",
            12f, 0xFFFF9E9E.toInt()
        ))
    }

    private fun buildSettings() {
        contentBox.addView(headerCard())
        contentBox.addView(label("Settings", 20f, neon, bold = true))

        contentBox.addView(label("Volume / আওয়াজ", 15f, neon))
        contentBox.addView(SeekBar(this).apply {
            max = 100
            progress = (PadStore.volume(this@MainActivity) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setVolume(this@MainActivity, p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        contentBox.addView(actionButton("সব বন্ধ Stop All", R.drawable.ic_stop) {
            SoundEngine.stop(); refreshGrid()
        })

        contentBox.addView(label("Custom Clips", 17f, neon, bold = true))
        contentBox.addView(label(
            "তোমার download করা clip নিজে যোগ করো: একসাথে অনেক file, পুরা folder, " +
                "অথবা zip sound pack — সব category অনুযায়ী সাজানো যাবে, restart-এর পরেও থাকবে। " +
                "কোনো preset sound রাখা হয় নাই — library খালি, শুধু তোমার import করা clip থাকবে।",
            13f, muted
        ))
        contentBox.addView(actionButton("Folder Import করো (সব audio একসাথে)", R.drawable.ic_folder, true) { pickFolder() })
        contentBox.addView(actionButton("Sound Pack Import (zip)", R.drawable.ic_folder) { pickPack() })

        contentBox.addView(label("Library", 17f, neon, bold = true))
        contentBox.addView(actionButton("নতুন Category বানাও", R.drawable.ic_folder) { createCategory() })
        contentBox.addView(actionButton("Audio Import করো (MP3/WAV/OGG/M4A)", R.drawable.ic_plus, true) { pickAudio() })

        contentBox.addView(label("About", 17f, neon, bold = true))
        contentBox.addView(label(
            "XENO SOUND PRO v2.1 by XENO Technology\n" +
                "Custom clip library: নিজের download করা clip bulk import করো (file/folder/zip pack), " +
                "category/search/favorite দিয়ে সাজাও, floating panel-এ বাজাও। " +
                "কোনো preset/bundled sound নাই — শুধু তোমার import করা clip।\n" +
                "Android 10+ • Debug-signed build",
            13f, muted
        ))
    }

    private fun createCategory() {
        val input = EditText(this).apply { hint = "Category নাম" }
        AlertDialog.Builder(this)
            .setTitle("নতুন Category")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) {
                    PadStore.addCustomCategory(this, name)
                    selectedCategory = name
                    toast("Category তৈরি: $name")
                    showTab("library")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun padOptions(pad: Pad) {
        val favLabel = if (pad.favorite) "Favorite থেকে সরাও" else "Favorite করো"
        AlertDialog.Builder(this)
            .setTitle(pad.name)
            .setItems(arrayOf("নাম বদলাও Rename", favLabel, "Category বদলাও", "Thumbnail দাও", "Delete")) { _, which ->
                when (which) {
                    0 -> {
                        val input = EditText(this).apply { setText(pad.name) }
                        AlertDialog.Builder(this)
                            .setTitle("নতুন নাম New name")
                            .setView(input)
                            .setPositiveButton("Save") { _, _ ->
                                pad.name = input.text.toString().ifBlank { pad.name }
                                PadStore.save(this, pads); refreshGrid()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    1 -> {
                        pad.favorite = !pad.favorite
                        PadStore.save(this, pads); refreshGrid()
                    }
                    2 -> {
                        val cats = PadStore.allCategories(this).toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Category বেছে নাও")
                            .setItems(cats) { _, i ->
                                pad.category = cats[i]
                                PadStore.save(this, pads); refreshGrid()
                                toast("Category: ${cats[i]}")
                            }
                            .show()
                    }
                    3 -> {
                        pendingThumbPad = pad
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                        startActivityForResult(intent, 103)
                    }
                    4 -> {
                        pads.remove(pad)
                        if (pad.kind == "file") try { File(pad.path).delete() } catch (_: Exception) {}
                        if (pad.thumb.isNotEmpty()) try { File(pad.thumb).delete() } catch (_: Exception) {}
                        PadStore.save(this, pads); refreshGrid()
                        toast("Delete হয়ে গেছে")
                    }
                }
            }
            .show()
    }



    private fun pickFolder() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 106)
        } catch (_: Exception) {
            toast("Folder বেছে নেওয়া যায় নাই")
        }
    }

    /** Bulk import: every audio file inside the chosen folder (recursive). */
    private fun importFolder(treeUri: Uri): Int {
        var added = 0
        val cat = if (selectedCategory in listOf(Categories.ALL, Categories.FAVORITES))
            "My Clips" else selectedCategory
        fun walk(docId: String) {
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            contentResolver.query(
                childrenUri,
                arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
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
                                val dest = File(
                                    PadStore.soundsDir(this),
                                    "pad_${System.currentTimeMillis()}_${(0..99999).random()}.$ext"
                                )
                                contentResolver.openInputStream(fileUri)?.use { input ->
                                    dest.outputStream().use { input.copyTo(it) }
                                }
                                if (dest.length() > 0) {
                                    pads.add(
                                        Pad(
                                            System.currentTimeMillis() + (0..99999).random(),
                                            name.substringBeforeLast('.'),
                                            "file", dest.absolutePath,
                                            color = pads.size % PadStore.colors.size,
                                            category = cat
                                        )
                                    )
                                    added++
                                } else dest.delete()
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        }
        try {
            val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            walk(rootId)
        } catch (_: Exception) {}
        return added
    }

    private fun pickPack() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }
        try {
            startActivityForResult(intent, 105)
        } catch (_: Exception) {
            toast("Zip file বেছে নেওয়া যায় নাই")
        }
    }

    /** Expandable sound pack: a zip of audio files becomes a new category. */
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
                        if (!entry.isDirectory &&
                            ext in listOf("mp3", "wav", "ogg", "m4a", "aac", "flac")
                        ) {
                            val dest = File(
                                PadStore.soundsDir(this),
                                "pack_${System.currentTimeMillis()}_${(0..99999).random()}.$ext"
                            )
                            dest.outputStream().use { out -> zip.copyTo(out) }
                            if (dest.length() > 0) {
                                pads.add(
                                    Pad(
                                        System.currentTimeMillis() + (0..99999).random(),
                                        entryName.substringBeforeLast('.'),
                                        "file", dest.absolutePath,
                                        color = pads.size % PadStore.colors.size,
                                        category = packName
                                    )
                                )
                                added++
                            } else {
                                dest.delete()
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
        } catch (_: Exception) {
            // partial pack import keeps what succeeded
        }
        if (added > 0) PadStore.addCustomCategory(this, packName)
        return added
    }

    private fun pickAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/ogg", "audio/mp4", "audio/*")
            )
        }
        startActivityForResult(intent, 101)
    }

    private fun importAudio(uri: Uri): Boolean {
        return try {
            val name = queryName(uri) ?: "My Sound"
            val ext = name.substringAfterLast('.', "mp3").lowercase()
            if (ext !in listOf("mp3", "wav", "ogg", "m4a", "aac", "flac")) return false
            val dest = File(
                PadStore.soundsDir(this),
                "pad_${System.currentTimeMillis()}_${(0..9999).random()}.$ext"
            )
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            } ?: return false
            val cat = if (selectedCategory in listOf(Categories.ALL, Categories.FAVORITES))
                "My Clips" else selectedCategory
            pads.add(
                Pad(
                    System.currentTimeMillis() + (0..999).random(),
                    name.substringBeforeLast('.'),
                    "file", dest.absolutePath,
                    color = pads.size % PadStore.colors.size,
                    category = cat
                )
            )
            true
        } catch (_: Exception) {
            false
        }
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
                } else {
                    data.data?.let { if (importAudio(it)) added++ }
                }
                if (added > 0) {
                    PadStore.save(this, pads)
                    toast("$added টা clip যোগ হইছে")
                    showTab(if (tab == "settings") "library" else tab)
                } else {
                    toast("Audio যোগ করা যায় নাই (MP3/WAV/OGG/M4A দাও)")
                }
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
                    toast("Thumbnail দেওয়া হইছে")
                } catch (_: Exception) {
                    toast("Thumbnail দেওয়া যায় নাই")
                }
                pendingThumbPad = null
            }
            106 -> {
                val uri = data.data ?: return
                toast("Folder থেকে clip import হইতেছে…")
                Thread {
                    val added = importFolder(uri)
                    runOnUiThread {
                        if (added > 0) {
                            PadStore.save(this, pads)
                            toast("Folder import হইছে: $added টা clip")
                            showTab("library")
                        } else {
                            toast("Folder-এ কোনো audio পাওয়া যায় নাই")
                        }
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
                            toast("Pack import হইছে: $added টা clip")
                            showTab("library")
                        } else {
                            toast("Pack-এ কোনো audio পাওয়া যায় নাই")
                        }
                    }
                }.start()
            }
            104 -> {
                val uri = data.data ?: return
                try {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        assets.open("xeno_virtual_mic_module.zip").use { it.copyTo(out) }
                    }
                    toast("Module zip save হইছে — KernelSU/Magisk-এ flash করো")
                } catch (e: Exception) {
                    toast("Zip save করা যায় নাই: ${e.message}")
                }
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
                pads.add(
                    Pad(
                        System.currentTimeMillis(),
                        "Voice ${pads.count { it.name.startsWith("Voice") } + 1}",
                        "file", f.absolutePath,
                        color = pads.size % PadStore.colors.size,
                        category = cat
                    )
                )
                PadStore.save(this, pads); refreshGrid()
                toast("Record save হইছে, pad-এ tap করে শোনো")
            }
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 201)
            toast("Mic permission দাও, তারপর আবার record চাপ দাও")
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
        toast("Record হইতেছে… থামাতে আবার Record button চাপ দাও")
    }

    private fun startGaming() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Overlay permission দাও: \"Display over other apps\" ON করো")
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {}
            return
        }
        PanelState.setEnabled(this, true)
        val intent = Intent(this, OverlayService::class.java).putExtra("gaming", true)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (_: Exception) {
            startService(intent)
        }
        toast("Gaming panel চালু — Free Fire খুলে panel থেকে sound বাজাও")
    }

    private fun exportModuleZip() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "xeno_virtual_mic_module.zip")
        }
        try {
            startActivityForResult(intent, 104)
        } catch (_: Exception) {
            toast("File save করা যায় নাই")
        }
    }

    private fun confirmRootMode(sw: Switch) {
        AlertDialog.Builder(this)
            .setTitle("Root Mode চালু করবা?")
            .setMessage(
                "Root Mode check করবে: KernelSU/Magisk/APatch, su uid=0, kernel ALSA " +
                    "loopback (snd-aloop), audio policy virtual input, tinymix আর module status।\n\n" +
                    "• Headphone দিয়ে teammate-কে sound পাঠাতে virtual mic লাগবে\n" +
                    "• Kernel/HAL support না করলে app ঠিকঠাক missing জিনিসটা বলবে\n" +
                    "• Fake mic injection দেখানো হবে না\n" +
                    "• Temporary root restart করলেই চলে যাবে\n" +
                    "• Game-এ root ভুলভাবে ব্যবহার করলে ban হতে পারে"
            )
            .setPositiveButton("হ্যাঁ, চালু করো") { _, _ ->
                rootMode = true
                statusView?.text = "Root Mode ON — এখন check button চাপ দাও"
            }
            .setNegativeButton("না") { _, _ ->
                rootMode = false
                sw.isChecked = false
            }
            .setOnCancelListener {
                rootMode = false
                sw.isChecked = false
            }
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        try { recorder?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
