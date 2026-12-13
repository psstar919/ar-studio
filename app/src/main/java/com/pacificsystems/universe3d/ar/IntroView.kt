package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** "Entering the new world": a 3D grid room rushing towards you, light streaks, title, then it opens onto the camera. */
class IntroView(context: Context, private val onDone: () -> Unit) : View(context) {
    private val start = SystemClock.uptimeMillis()
    private val total = 3200f
    private val cyan = Color.rgb(90, 225, 255)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; strokeWidth = 2.5f; style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; strokeWidth = 8f; maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL) }
    private val star = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeCap = Paint.Cap.ROUND }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true; letterSpacing = 0.25f; setShadowLayer(30f, 0f, 0f, cyan) }
    private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER; letterSpacing = 0.3f }
    private val bg = Paint().apply { color = Color.rgb(2, 6, 12) }
    private val stars = List(160) { floatArrayOf(Random.nextFloat() * 2 - 1, Random.nextFloat() * 2 - 1, Random.nextFloat()) }
    private var finished = false

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    override fun onDraw(c: Canvas) {
        val t = ((SystemClock.uptimeMillis() - start) / total).coerceIn(0f, 1f)
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h / 2
        // fade out in the last 25 %
        val alpha = if (t < 0.75f) 255 else (255 * (1f - (t - 0.75f) / 0.25f)).toInt()
        bg.alpha = alpha; c.drawRect(0f, 0f, w, h, bg)

        // ---- grid tunnel (room walls rushing past)
        val speed = t * 6f
        line.alpha = (alpha * 0.8f).toInt(); glow.alpha = (alpha * 0.35f).toInt()
        for (k in 0 until 14) {
            val z = (k + 1 - (speed * 2f) % 1f) / 14f
            val s = 1f / max(0.05f, z) * 0.12f       // perspective scale
            val hw = w * s; val hh = h * s
            if (hw > w * 3) continue
            line.alpha = (alpha * min(1f, s)).toInt().coerceIn(0, 255)
            c.drawRect(cx - hw, cy - hh, cx + hw, cy + hh, line)
        }
        // long lines to the vanishing point
        for (i in 0 until 16) {
            val a = i / 16f * Math.PI * 2
            val ex = cx + cos(a).toFloat() * w; val ey = cy + sin(a).toFloat() * h
            line.alpha = (alpha * 0.35f).toInt()
            c.drawLine(cx, cy, ex, ey, line)
        }
        // ---- light streaks (stars flying past)
        for (st in stars) {
            val z = (st[2] - speed * 0.35f).mod(1f).coerceAtLeast(0.02f)
            val x = cx + st[0] / z * w * 0.08f; val y = cy + st[1] / z * h * 0.08f
            val x2 = cx + st[0] / (z + 0.04f) * w * 0.08f; val y2 = cy + st[1] / (z + 0.04f) * h * 0.08f
            star.strokeWidth = (1f - z) * 6f; star.alpha = alpha
            c.drawLine(x2, y2, x, y, star)
        }
        // ---- portal ring opening
        val ring = min(w, h) * (0.1f + t * 1.4f)
        glow.alpha = (alpha * 0.6f).toInt(); c.drawCircle(cx, cy, ring, glow)
        // ---- title
        val ta = when { t < 0.15f -> t / 0.15f; t < 0.7f -> 1f; else -> max(0f, 1f - (t - 0.7f) / 0.2f) }
        title.textSize = w * 0.085f; title.alpha = (255 * ta).toInt()
        c.drawText("3D UNIVERSE", cx, cy, title)
        sub.textSize = w * 0.032f; sub.alpha = (255 * ta).toInt()
        c.drawText("ENTERING YOUR NEW WORLD", cx, cy + w * 0.07f, sub)

        if (t >= 1f) { if (!finished) { finished = true; onDone() } } else postInvalidateOnAnimation()
    }
}
