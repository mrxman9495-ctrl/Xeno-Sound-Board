package com.xeno.soundboard

import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process-wide real-time terminal log (v4.1).
 *
 * v4.0 kept the log inside MainActivity: lines appended while the game
 * was in front (or after the Gaming page view was rebuilt) never became
 * visible, and the fixed-height TextView had no scrolling, so the newest
 * lines were always below the fold. This bus keeps the buffer outside
 * the Activity, timestamps every line, and pushes updates to listeners
 * on the main thread the moment they happen.
 */
object TerminalLog {
    private val main = Handler(Looper.getMainLooper())
    private val buffer = StringBuilder()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun snapshot(): String = buffer.toString()

    fun add(line: String) {
        val stamped = synchronized(this) {
            if (buffer.isNotEmpty()) buffer.append('\n')
            buffer.append('[').append(timeFmt.format(Date())).append("] > ").append(line)
            if (buffer.length > 12000) {
                val cut = buffer.indexOf("\n", buffer.length - 12000)
                if (cut > 0) buffer.delete(0, cut + 1)
            }
            buffer.toString()
        }
        // Always deliver on the main thread, immediately.
        main.post { listeners.forEach { runCatching { it(stamped) } } }
    }

    fun addListener(l: (String) -> Unit) {
        listeners.add(l)
        val snap = snapshot()
        main.post { runCatching { l(snap) } }
    }

    fun removeListener(l: (String) -> Unit) {
        listeners.remove(l)
    }
}
