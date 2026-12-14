package com.pacificsystems.universe3d.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * MUSIC: holographic instruments you play with your fingers (multi-touch) or in the air
 * (fingertip over a key / pad / string + pinch).
 *  PIANO  : 2 octaves + octave shift
 *  DRUMS  : 8 pads (kick, snare, hats, clap, toms, crash)
 *  GUITAR : 6 strings, swipe across to strum, tap one to pluck; chord buttons
 */
@SuppressLint("ViewConstructor")
class MusicView(context: Context, private val synth: SynthBank, private val onClose: () -> Unit) : View(context) {

    private var tab = 0                  // 0 piano, 1 drums, 2 guitar
    private var octave = 0               // -1..1
    private var chord = 0
    private val lit = HashMap<String, Long>()
    private val tabs = listOf("PIANO", "DRUMS", "GUITAR", "✕")
    private val chords = listOf(
        "Em" to intArrayOf(40, 47, 52, 55, 59, 64), "G" to intArrayOf(43, 47, 50, 55, 59, 67),
        "C" to intArrayOf(40, 48, 52, 55, 60, 64), "D" to intArrayOf(45, 50, 57, 62, 66, 69 - 0).let { it },
        "Am" to intArrayOf(40, 45, 52, 57, 60, 64))

    private val cyan = Color.rgb(80, 225, 255); private val violet = Color.rgb(160, 110, 255)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = cyan }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 14f; color = cyan; maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true; setShadowLayer(10f, 0f, 0f, cyan) }
    private val bg = Paint().apply { color = Color.argb(110, 2, 8, 20) }
    private val string = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null); synth.warmUp() }

    // ------------------------------------------------------------- layout
    private fun tabRect(i: Int): RectF { val w = width / 4f; return RectF(i * w + 8, height * 0.40f, (i + 1) * w - 8, height * 0.40f + height * 0.06f) }
    private val area get() = RectF(16f, height * 0.48f, width - 16f, height * 0.97f)

    private data class Hit(val id: String, val rect: RectF)

    private fun hits(): List<Hit> {
        val a = area; val list = mutableListOf<Hit>()
        when (tab) {
            0 -> { // piano: 14 white keys + black keys on top
                val ww = a.width() / 14f
                val whites = intArrayOf(0, 2, 4, 5, 7, 9, 11)
                val blackTop = a.top; val blackBottom = a.top + a.height() * 0.58f
                for (k in 0 until 14) {
                    val o = k / 7; val n = whites[k % 7]
                    if (n in intArrayOf(0, 2, 5, 7, 9)) list += Hit("k${60 + octave * 12 + o * 12 + n + 1}", RectF(a.left + (k + 0.65f) * ww, blackTop, a.left + (k + 1.35f) * ww, blackBottom))
                }
                for (k in 0 until 14) { val o = k / 7; list += Hit("k${60 + octave * 12 + o * 12 + whites[k % 7]}", RectF(a.left + k * ww, a.top, a.left + (k + 1) * ww, a.bottom)) }
                list += Hit("oct-", RectF(a.left, a.top - height * 0.07f, a.left + 140, a.top - 12)); list += Hit("oct+", RectF(a.right - 140, a.top - height * 0.07f, a.right, a.top - 12))
            }
            1 -> { // drums: 4 x 2 pads
                val names = listOf("crash", "hihat", "openhat", "clap", "tom1", "tom2", "snare", "kick")
                val pw = a.width() / 4f; val ph = a.height() / 2f
                names.forEachIndexed { i, n -> list += Hit("d$n", RectF(a.left + (i % 4) * pw + 10, a.top + (i / 4) * ph + 10, a.left + (i % 4 + 1) * pw - 10, a.top + (i / 4 + 1) * ph - 10)) }
            }
            2 -> { // guitar: chord buttons + 6 strings
                val cw = a.width() / chords.size
                chords.forEachIndexed { i, _ -> list += Hit("c$i", RectF(a.left + i * cw + 8, a.top, a.left + (i + 1) * cw - 8, a.top + a.height() * 0.16f)) }
                val top = a.top + a.height() * 0.24f; val gap = (a.bottom - top) / 6f
                for (s in 0 until 6) list += Hit("s$s", RectF(a.left, top + s * gap, a.right, top + (s + 1) * gap))
            }
        }
        return list
    }

    // ------------------------------------------------------------- playing
    private fun trigger(id: String) {
        lit[id] = SystemClock.uptimeMillis()
        when {
            id.startsWith("k") -> synth.piano(id.drop(1).toInt().coerceIn(48, 83))
            id.startsWith("d") -> synth.drum(id.drop(1))
            id.startsWith("s") -> synth.guitar(chords[chord].second[5 - id.drop(1).toInt()])
            id.startsWith("c") -> { chord = id.drop(1).toInt() }
            id == "oct-" -> octave = (octave - 1).coerceAtLeast(-1)
            id == "oct+" -> octave = (octave + 1).coerceAtMost(1)
        }
        invalidate()
    }

    private fun hitAt(x: Float, y: Float): String? = hits().firstOrNull { it.rect.contains(x, y) }?.id

    private val pointerKey = HashMap<Int, String?>()
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex; val pid = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(i); val y = e.getY(i)
                for (t in tabs.indices) if (tabRect(t).contains(x, y)) { if (t == 3) onClose() else { tab = t; invalidate() }; return true }
                if (y < height * 0.38f) return false                  // above the instrument: let the AR view have it
                val id = hitAt(x, y); pointerKey[pid] = id; id?.let { trigger(it) }
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {          // slide = glissando / strum
                val id = hitAt(e.getX(p), e.getY(p)); val key = e.getPointerId(p)
                if (id != null && id != pointerKey[key] && (id.startsWith("k") || id.startsWith("s"))) trigger(id)
                pointerKey[key] = id
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> pointerKey.remove(pid)
        }
        return true
    }

    // air play: fingertips hover, pinch to hit
    private val airOn = BooleanArray(2)
    fun air(handIdx: Int, tip: PointF, pinched: Boolean) {
        val idx = handIdx.coerceIn(0, 1)
        if (pinched && !airOn[idx]) hitAt(tip.x, tip.y)?.let { trigger(it) }
        airOn[idx] = pinched
        airTips[idx] = tip; invalidate()
    }
    private val airTips = arrayOfNulls<PointF>(2)

    // ------------------------------------------------------------- drawing
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        c.drawRect(0f, height * 0.38f, width.toFloat(), height.toFloat(), bg)
        label.textSize = width * 0.035f
        for (t in tabs.indices) {
            val r = tabRect(t)
            fill.shader = null; fill.color = if (t == tab) Color.argb(200, 40, 120, 200) else Color.argb(150, 8, 30, 60)
            c.drawRoundRect(r, 20f, 20f, fill); c.drawRoundRect(r, 20f, 20f, edge)
            c.drawText(tabs[t], r.centerX(), r.centerY() + label.textSize * 0.35f, label)
        }
        val list = hits()
        for (h in if (tab == 0) list.reversed() else list) {
            val on = (lit[h.id] ?: 0L) > now - 180
            val r = h.rect
            when {
                h.id.startsWith("k") -> {
                    val black = r.height() < area.height() * 0.7f
                    fill.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                        if (on) Color.rgb(120, 240, 255) else if (black) Color.rgb(20, 20, 50) else Color.argb(220, 200, 230, 255),
                        if (on) violet else if (black) Color.rgb(50, 30, 110) else Color.argb(220, 90, 140, 220), Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, 10f, 10f, fill); c.drawRoundRect(r, 10f, 10f, edge)
                    if (on) c.drawRoundRect(r, 10f, 10f, glow)
                }
                h.id.startsWith("d") -> {
                    fill.shader = null; fill.color = if (on) Color.argb(230, 120, 230, 255) else Color.argb(170, 20, 40, 100)
                    c.drawOval(r, fill); c.drawOval(r, edge); if (on) c.drawOval(r, glow)
                    label.textSize = r.height() * 0.16f
                    c.drawText(h.id.drop(1).uppercase(), r.centerX(), r.centerY() + label.textSize * 0.35f, label)
                }
                h.id.startsWith("c") -> {
                    val sel = h.id.drop(1).toInt() == chord
                    fill.shader = null; fill.color = if (sel) Color.argb(220, 160, 110, 255) else Color.argb(160, 20, 30, 70)
                    c.drawRoundRect(r, 16f, 16f, fill); c.drawRoundRect(r, 16f, 16f, edge)
                    label.textSize = r.height() * 0.45f
                    c.drawText(chords[h.id.drop(1).toInt()].first, r.centerX(), r.centerY() + label.textSize * 0.35f, label)
                }
                h.id.startsWith("s") -> {
                    val s = h.id.drop(1).toInt()
                    val age = (now - (lit[h.id] ?: 0L)).coerceAtMost(800L) / 800f
                    val wob = if (age < 1f) (1 - age) * 12f else 0f
                    string.strokeWidth = 3f + s * 1.3f; string.color = if (age < 1f) Color.rgb(160, 240, 255) else Color.rgb(200, 190, 150)
                    val y = r.centerY(); var px = r.left; var py = y
                    for (k in 1..40) { val x = r.left + r.width() * k / 40f; val yy = y + wob * kotlin.math.sin(k / 40f * Math.PI).toFloat() * (if ((now / 30) % 2 == 0L) 1 else -1)
                        c.drawLine(px, py, x, yy, string); px = x; py = yy }
                }
                h.id.startsWith("oct") -> { label.textSize = r.height() * 0.6f; c.drawText(if (h.id == "oct-") "◀ OCT" else "OCT ▶", r.centerX(), r.centerY() + label.textSize * 0.35f, label) }
            }
        }
        for (t in airTips) t?.let { fill.shader = null; fill.color = Color.rgb(255, 210, 90); c.drawCircle(it.x, it.y, 14f, fill) }
        if (lit.values.any { it > now - 800 }) postInvalidateOnAnimation()
    }
}
