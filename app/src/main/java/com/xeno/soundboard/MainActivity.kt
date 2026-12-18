package com.xeno.soundboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private lateinit var pads: MutableList<Pad>
    private lateinit var grid: GridLayout
    private lateinit var status: TextView
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var rootMode = false

    private val gold = 0xFFFFC94D.toInt()
    private val cyan = 0xFF22D3EE.toInt()
    private val navy = 0xFF070B18.toInt()
    private val card = 0xFF0E1730.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pads = PadStore.load(this)
        buildUi()
    }

    private fun bg(color: Int, radius: Float = 28f, stroke: Int = cyan): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = radius
            setColor(color)
            setStroke(2, stroke)
        }

    private fun label(text: String, size: Float = 15f, color: Int = Color.WHITE): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            setPadding(0, 10, 0, 6)
        }

    private fun actionButton(text: String, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; isAllCaps = false
            setTextColor(navy); textSize = 14f
            background = bg(gold, 24f, gold)
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 6, 0, 6) }
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 40, 36, 40)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF05070F.toInt(), 0xFF0A1430.toInt(), 0xFF071E2B.toInt())
            )
        }

        // Premium glass header card with separate XENO Sound Board logo
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(30, 26, 30, 26)
            background = GradientDrawable().apply {
                cornerRadius = 40f
                setColor(0xCC101C3D.toInt())
                setStroke(2, gold)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 18) }
        }
        header.addView(android.widget.ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(150, 150).apply { setMargins(0, 0, 26, 0) }
        })
        val headerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerText.addView(label("XENO", 15f, cyan).apply { letterSpacing = 0.35f })
        headerText.addView(label("Sound Board", 28f, gold))
        headerText.addView(label("নিজের sound pad বানাও, game-এর উপরে floating button দিয়ে বাজাও।", 13f, 0xFFB9C6E4.toInt()))
        header.addView(headerText)
        root.addView(header)
        header.alpha = 0f; header.translationY = 40f
        header.animate().alpha(1f).translationY(0f).setDuration(550).start()

        // Volume
        root.addView(label("🔊 Volume / আওয়াজ", 15f, cyan))
        val volBar = SeekBar(this).apply {
            max = 100
            progress = (PadStore.volume(this@MainActivity) * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    PadStore.setVolume(this@MainActivity, p / 100f)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(volBar)

        root.addView(actionButton("⏹ সব বন্ধ Stop All") { SoundEngine.stop() })

        // Pads
        root.addView(label("😂 Bangla Funny Voice + 🎛 Sound Pads", 16f, cyan))
        root.addView(label("Tap = play, long press = rename/delete। নিজের clip যোগ করতে নিচে Add Audio / Record ব্যবহার করো — copyrighted clip bundle করা নাই, preset voice গুলা XENO-র original।", 13f, 0xFFB9C6E4.toInt()))
        grid = GridLayout(this).apply { columnCount = 3 }
        root.addView(grid)
        refreshGrid()

        root.addView(actionButton("➕ Audio file যোগ করো Add Audio") { pickAudio() })
        root.addView(actionButton("🎙 Voice record করো Record Voice") { toggleRecord() })

        // Overlay options
        root.addView(label("🫧 Floating Overlay (game-এর উপরে)", 17f, gold))
        root.addView(actionButton("Floating button চালু করো (Overlay permission)") { startOverlay() })
        root.addView(actionButton("Floating button বন্ধ করো") {
            stopService(Intent(this, OverlayService::class.java))
            toast("Floating button বন্ধ")
        })
        root.addView(label(
            "Accessibility দিয়ে চালু করতে:\n" +
            "১. নিচের button চাপ দাও\n" +
            "২. Settings-এ \"XENO Sound Board Overlay\" খুঁজো\n" +
            "৩. ON করে Allow দাও\n" +
            "তাহলেই game-এর উপরে ♪ button আসবে, tap করলেই pad panel খুলবে।\n" +
            "Accessibility শুধু overlay shortcut-এর জন্য — auto-click/macro/cheat নাই।",
            14f, 0xFFB9C6E4.toInt()
        ))
        root.addView(actionButton("Accessibility Settings খোলো") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                toast("Settings খোলা যায় নাই")
            }
        })

        // Mic honesty note
        root.addView(label("🎤 Mic নিয়ে সৎ কথা", 17f, gold))
        root.addView(label(
            "Normal Android-এ অন্য app/game-এর mic-এর ভেতরে সরাসরি sound ঢুকানো যায় না। " +
            "এই app speaker দিয়ে sound বাজায় — game-এর mic ON থাকলে teammate-রা ওই sound শুনতে পাবে। " +
            "Virtual-mic injection fake করা হয় নাই।",
            14f, 0xFFB9C6E4.toInt()
        ))

        // Root mode
        root.addView(label("🛡 Root Mode", 17f, gold))
        val rootSwitch = Switch(this).apply {
            text = "Root Mode (default OFF)"
            setTextColor(Color.WHITE); textSize = 15f
            isChecked = false
            setOnCheckedChangeListener { _, checked ->
                if (checked) confirmRootMode(this) else {
                    rootMode = false
                    status.text = "Root Mode OFF"
                }
            }
        }
        root.addView(rootSwitch)
        root.addView(actionButton("Root / audio routing check করো") {
            if (!rootMode) {
                toast("আগে Root Mode ON করো")
            } else {
                status.text = "Check হইতেছে… Superuser Allow চাইলে দাও"
                Thread {
                    val s = RootManager.checkRoot()
                    runOnUiThread { status.text = s.detail }
                }.start()
            }
        })
        status = label("", 14f, 0xFFB9C6E4.toInt())
        root.addView(status)

        root.addView(label(
            "⚠ সতর্কতা: Temporary root restart/power-off করলেই চলে যাবে। " +
            "Root ভুলভাবে game-এ ব্যবহার করলে account ban হতে পারে। " +
            "এই app কোনো kernel module/exploit install করে না।",
            13f, 0xFFFF9E9E.toInt()
        ))

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refreshGrid() {
        grid.removeAllViews()
        val density = resources.displayMetrics.density
        for (pad in pads) {
            val btn = Button(this).apply {
                text = "♪\n${pad.name}"
                setTextColor(Color.WHITE); textSize = 13f; isAllCaps = false
                gravity = Gravity.CENTER
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        PadStore.colors[pad.color % PadStore.colors.size],
                        0xCC0B1226.toInt()
                    )
                ).apply {
                    cornerRadius = 30f
                    setStroke(2, if (pad.kind == "raw") gold else cyan)
                }
                elevation = 10f
                setOnClickListener {
                    animate().scaleX(0.92f).scaleY(0.92f).setDuration(90)
                        .withEndAction { animate().scaleX(1f).scaleY(1f).setDuration(140).start() }
                        .start()
                    SoundEngine.play(this@MainActivity, pad, PadStore.volume(this@MainActivity))
                }
                setOnLongClickListener { padOptions(pad); true }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = (108 * density).toInt()
                height = (92 * density).toInt()
                setMargins(7, 7, 7, 7)
            }
            grid.addView(btn, lp)
        }
    }

    private fun padOptions(pad: Pad) {
        AlertDialog.Builder(this)
            .setTitle(pad.name)
            .setItems(arrayOf("✏ নাম বদলাও Rename", "🗑 Delete")) { _, which ->
                if (which == 0) {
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
                } else {
                    pads.remove(pad)
                    if (pad.kind == "file") try { File(pad.path).delete() } catch (_: Exception) {}
                    PadStore.save(this, pads); refreshGrid()
                    toast("Delete হয়ে গেছে")
                }
            }
            .show()
    }

    private fun pickAudio() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        startActivityForResult(intent, 101)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 101 && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            try {
                val name = queryName(uri) ?: "My Sound"
                val ext = name.substringAfterLast('.', "mp3")
                val dest = File(PadStore.soundsDir(this), "pad_${System.currentTimeMillis()}.$ext")
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { input.copyTo(it) }
                }
                pads.add(
                    Pad(
                        System.currentTimeMillis(),
                        name.substringBeforeLast('.'),
                        "file",
                        dest.absolutePath,
                        color = pads.size % PadStore.colors.size
                    )
                )
                PadStore.save(this, pads); refreshGrid()
                toast("Pad যোগ হইছে: $name")
            } catch (e: Exception) {
                toast("Audio যোগ করা যায় নাই: ${e.message}")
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
                pads.add(
                    Pad(
                        System.currentTimeMillis(),
                        "🎙 Voice ${pads.count { it.name.contains("Voice") } + 1}",
                        "file", f.absolutePath,
                        color = pads.size % PadStore.colors.size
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
        toast("🔴 Record হইতেছে… থামাতে আবার Record button চাপ দাও")
    }

    private fun startOverlay() {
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
        startService(Intent(this, OverlayService::class.java))
        toast("♪ Floating button চালু — game খুলে tap করো")
    }

    private fun confirmRootMode(sw: Switch) {
        AlertDialog.Builder(this)
            .setTitle("Root Mode চালু করবা?")
            .setMessage(
                "Root Mode শুধু check করবে: KernelSU/Magisk/APatch আছে কিনা, su uid=0 পাওয়া যায় কিনা, " +
                "আর audio HAL-এ documented virtual-mic routing আছে কিনা।\n\n" +
                "• কোনো kernel module/exploit install হবে না\n" +
                "• Mic injection fake করা হবে না\n" +
                "• Temporary root restart করলেই চলে যাবে\n" +
                "• Game-এ root ভুলভাবে ব্যবহার করলে ban হতে পারে"
            )
            .setPositiveButton("হ্যাঁ, চালু করো") { _, _ ->
                rootMode = true
                status.text = "Root Mode ON — এখন \"check\" button চাপ দাও"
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
        SoundEngine.stop()
        try { recorder?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
