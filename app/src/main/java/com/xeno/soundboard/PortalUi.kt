package com.xeno.soundboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView
import kotlin.math.min

/** v3.7 portal visual system: drawn shapes only, no copied game art. */
object Portal {
    val orange = 0xFFFF7A00.toInt()
    val orangeHot = 0xFFFF4D00.toInt()
    val red = 0xFFE53935.toInt()
    val deepRed = 0xFF8E1414.toInt()
    val amber = 0xFFFFB300.toInt()
    val green = 0xFF2EE66B.toInt()
    val ink = 0xFF070303.toInt()
    val panel = 0xE6120705.toInt()
    val muted = 0xFFC9A58F.toInt()
}

fun Context.pdp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Dark smoky backdrop with diagonal portal light streaks and corner glow. */
class PortalBackgroundDrawable(private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        paint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            intArrayOf(0xFF120503.toInt(), 0xFF050202.toInt(), 0xFF1D0703.toInt(), 0xFF070202.toInt()),
            floatArrayOf(0f, 0.38f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, paint)
        // corner glows
        fun glow(cx: Float, cy: Float, r: Float, color: Int) {
            paint.shader = RadialGradient(cx, cy, r, color, 0x00000000, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, paint)
        }
        glow(b.left.toFloat(), b.bottom.toFloat(), b.width() * 0.55f, 0x55FF4D00)
        glow(b.right.toFloat(), b.top.toFloat(), b.width() * 0.42f, 0x44FF2A00)
        glow(b.right.toFloat(), b.bottom.toFloat(), b.width() * 0.5f, 0x33FF7A00)
        glow(b.centerX().toFloat(), b.top.toFloat(), b.width() * 0.35f, 0x22FF7A00)
        paint.shader = null
        // diagonal light streaks
        val streaks = listOf(
            Triple(0.08f, 0.0f, 0.55f), Triple(0.30f, 0.0f, 0.78f),
            Triple(0.62f, 0.0f, 1.05f), Triple(-0.15f, 0.55f, 0.35f),
            Triple(0.45f, 1.0f, 0.95f)
        )
        for ((sx, sy, ex) in streaks) {
            paint.color = 0x33FF6A00; paint.strokeWidth = 1.4f * density
            canvas.drawLine(b.width() * sx, b.height() * sy, b.width() * ex, b.height() * (sy + 0.42f), paint)
            paint.color = 0x18FFB300; paint.strokeWidth = 4f * density
            canvas.drawLine(b.width() * sx, b.height() * sy + 3f * density, b.width() * ex, b.height() * (sy + 0.42f) + 3f * density, paint)
        }
        // faint floor line
        paint.color = 0x66FF4D00; paint.strokeWidth = 1.2f * density
        canvas.drawLine(b.left.toFloat(), b.bottom - 2f * density, b.right.toFloat(), b.bottom - 2f * density, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
}

/**
 * Chamfered portal panel: cut corners, dark gradient fill, glowing
 * orange double border and a bright top edge, like the reference frames.
 */
class ChamferDrawable(
    private val density: Float,
    private val fillTop: Int = 0xF21C0B06.toInt(),
    private val fillBottom: Int = 0xF2080303.toInt(),
    private val stroke: Int = Portal.orange,
    private val cutDp: Float = 14f,
    private val glow: Boolean = true
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private fun path(b: Rect, inset: Float): Path {
        val c = min(cutDp * density, min(b.width(), b.height()) / 3f)
        val l = b.left + inset; val t = b.top + inset
        val r = b.right - inset; val bo = b.bottom - inset
        return Path().apply {
            moveTo(l + c, t); lineTo(r - c * 0.4f, t); lineTo(r, t + c * 0.7f)
            lineTo(r, bo - c); lineTo(r - c, bo); lineTo(l + c * 0.4f, bo)
            lineTo(l, bo - c * 0.7f); lineTo(l, t + c); close()
        }
    }
    override fun draw(canvas: Canvas) {
        val b = bounds
        val p = path(b, 1.5f * density)
        fillPaint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.left.toFloat(), b.bottom.toFloat(),
            fillTop, fillBottom, Shader.TileMode.CLAMP
        )
        canvas.drawPath(p, fillPaint)
        if (glow) {
            strokePaint.color = 0x55FF4D00; strokePaint.strokeWidth = 5f * density
            canvas.drawPath(p, strokePaint)
        }
        strokePaint.color = stroke; strokePaint.strokeWidth = 1.4f * density
        canvas.drawPath(p, strokePaint)
        strokePaint.color = 0x88FFB300.toInt(); strokePaint.strokeWidth = 0.8f * density
        canvas.drawPath(path(b, 4f * density), strokePaint)
        // bright top edge segment
        strokePaint.color = 0xFFFFC46B.toInt(); strokePaint.strokeWidth = 2f * density
        val c = cutDp * density
        canvas.drawLine(b.left + c + 6f * density, b.top + 1.5f * density,
            b.left + b.width() * 0.42f, b.top + 1.5f * density, strokePaint)
    }
    override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillPaint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/** Slanted gradient action button (parallelogram) like START / LAUNCH. */
class SlantButtonDrawable(
    private val density: Float,
    private val colors: IntArray = intArrayOf(0xFFFF8A00.toInt(), 0xFFFF4D00.toInt(), 0xFFD81F1F.toInt())
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = min(16f * density, b.height() * 0.45f)
        val p = Path().apply {
            moveTo(b.left + s, b.top.toFloat()); lineTo(b.right.toFloat(), b.top.toFloat())
            lineTo(b.right - s, b.bottom.toFloat()); lineTo(b.left.toFloat(), b.bottom.toFloat()); close()
        }
        fillPaint.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            colors, null, Shader.TileMode.CLAMP
        )
        canvas.drawPath(p, fillPaint)
        strokePaint.color = 0x66FF4D00; strokePaint.strokeWidth = 5f * density
        canvas.drawPath(p, strokePaint)
        strokePaint.color = 0xFFFFC46B.toInt(); strokePaint.strokeWidth = 1.2f * density
        canvas.drawPath(p, strokePaint)
        // top highlight
        strokePaint.color = 0xAAFFFFFF.toInt(); strokePaint.strokeWidth = 1.4f * density
        canvas.drawLine(b.left + s + 4f * density, b.top + 2f * density,
            b.right - 8f * density, b.top + 2f * density, strokePaint)
    }
    override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha; strokePaint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { fillPaint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/** Audio waveform bars (orange/red) for the injection panel. */
class WaveformView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heights = floatArrayOf(
        .25f,.45f,.7f,.4f,.85f,.55f,1f,.6f,.35f,.75f,.95f,.5f,.3f,.65f,.9f,.45f,
        .8f,.55f,.35f,.7f,1f,.6f,.4f,.85f,.5f,.3f,.65f,.45f,.75f,.4f,.55f,.3f
    )
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = heights.size
        val step = width.toFloat() / n
        val bw = step * 0.52f
        for (i in 0 until n) {
            val h = heights[i] * height * 0.92f
            val x = i * step + (step - bw) / 2f
            val y = (height - h) / 2f
            paint.shader = LinearGradient(x, y, x, y + h,
                intArrayOf(0xFFFFB300.toInt(), 0xFFFF4D00.toInt(), 0xFFD81F1F.toInt()),
                null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(x, y, x + bw, y + h, bw / 2f, bw / 2f, paint)
        }
        paint.shader = null
    }
}

/** Glowing ring with speaker glyph drawn in code for Home empty state. */
class RingSpeakerView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f - 4f
        paint.style = Paint.Style.STROKE
        paint.color = 0x44FF4D00; paint.strokeWidth = r * 0.16f
        canvas.drawCircle(cx, cy, r * 0.86f, paint)
        paint.color = Portal.orange; paint.strokeWidth = r * 0.045f
        canvas.drawCircle(cx, cy, r * 0.92f, paint)
        paint.color = 0x88FFB300.toInt(); paint.strokeWidth = r * 0.02f
        canvas.drawCircle(cx, cy, r * 0.78f, paint)
        // speaker body
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        val s = r * 0.42f
        val body = Path().apply {
            moveTo(cx - s * 0.9f, cy - s * 0.28f); lineTo(cx - s * 0.35f, cy - s * 0.28f)
            lineTo(cx + s * 0.25f, cy - s * 0.85f); lineTo(cx + s * 0.25f, cy + s * 0.85f)
            lineTo(cx - s * 0.35f, cy + s * 0.28f); lineTo(cx - s * 0.9f, cy + s * 0.28f); close()
        }
        canvas.drawPath(body, paint)
        // sound arcs
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.color = Portal.orange; paint.strokeWidth = r * 0.07f
        for (i in 0..2) {
            val ar = s * (0.55f + i * 0.42f)
            canvas.drawArc(cx + s * 0.1f - ar, cy - ar, cx + s * 0.1f + ar, cy + ar, -52f, 104f, false, paint)
        }
        // equalizer ticks under speaker
        paint.color = Portal.amber; paint.strokeWidth = r * 0.05f
        val tickH = floatArrayOf(.18f,.3f,.42f,.3f,.18f)
        for (i in tickH.indices) {
            val x = cx + (i - 2) * r * 0.14f
            canvas.drawLine(x, cy + r * 0.52f, x, cy + r * (0.52f - tickH[i] * 0.5f), paint)
        }
    }
}

fun portalTitle(ctx: Context, text: String, size: Float, color: Int = Color.WHITE): TextView =
    TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color)
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
        letterSpacing = 0.02f
        setShadowLayer(6f, 0f, 0f, 0x88FF4D00.toInt())
        includeFontPadding = false
    }

fun portalLabel(ctx: Context, text: String, size: Float = 12f, color: Int = Portal.muted, bold: Boolean = false): TextView =
    TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        includeFontPadding = false
    }
