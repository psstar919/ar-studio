package com.pacificsystems.universe3d.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Sci-fi circular palm menu.
 *  Open palm -> opens on the palm, follows it.   Thumb+middle -> next.   Thumb+ring -> previous.
 *  Thumb+index -> choose.   Thumb+little or fist -> back / close.   Also works by touch (✋ button).
 */
@SuppressLint("ViewConstructor")
class RadialMenuView(context: Context, private val onAction: (String) -> Unit) : View(context) {

    private data class Entry(val label: String, val glyph: String, val action: () -> Unit)

    private val main: List<Entry>
    private val jewellery: List<Entry>
    private val universe: List<Entry>
    private val more: List<Entry>
    private var current: List<Entry>
    private var title = "3D UNIVERSE"

    var isOpen = false; private set
    private var highlight = 0
    private var center = PointF()
    private var anim = 0f
    private var spin = 0f
    var handStatus = ""

    private val cyan = Color.rgb(90, 225, 255)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = cyan; strokeWidth = 6f }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = cyan; strokeWidth = 3f; pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = cyan; strokeWidth = 26f; maskFilter = BlurMaskFilter(30f, BlurMaskFilter.Blur.NORMAL) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 22, 32) }
    private val fillHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 20, 140, 180) }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 15, 22) }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    private val palmButton = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        jewellery = Catalog.jewellery.map { Entry(it.label, it.glyph) { pick(it.id) } } + Entry("Back", "‹") { show(mainList(), "3D UNIVERSE") }
        universe = Catalog.universe.map { Entry(it.label, it.glyph) { pick(it.id) } } + Entry("Back", "‹") { show(mainList(), "3D UNIVERSE") }
        more = listOf(
            Entry("Play/Pause", "⏯") { onAction("play") },
            Entry("Clear all", "⌫") { onAction("clear"); close() },
            Entry("Grid", "#") { onAction("grid") },
            Entry("Hand depth", "◐") { onAction("occlusion") },
            Entry("Back", "‹") { show(mainList(), "3D UNIVERSE") },
        )
        main = listOf(
            Entry("Jewellery", "◆") { show(jewellery, "JEWELLERY") },
            Entry("Universe", "✦") { show(universe, "UNIVERSE") },
            Entry("Video", "▶") { pick(Catalog.VIDEO) },
            Entry("Place", "+") { onAction("place"); close() },
            Entry("Bigger", "⤢") { onAction("bigger") },
            Entry("Smaller", "⤡") { onAction("smaller") },
            Entry("Rotate", "↻") { onAction("rotate") },
            Entry("Delete", "✕") { onAction("delete") },
            Entry("Phone", "📱") { onAction("phone"); close() },
            Entry("More", "…") { show(more, "MORE") },
        )
        current = main
        postOnAnimation(::tick)
    }

    private fun mainList() = main
    private fun pick(id: String) { onAction("item:$id"); close() }
    private fun show(list: List<Entry>, t: String) { current = list; title = t; highlight = 0; invalidate() }

    fun open(at: PointF) { isOpen = true; center = PointF(at.x, at.y); show(main, "3D UNIVERSE") }
    fun close() { isOpen = false; invalidate() }
    fun followPalm(p: PointF) { center.x += (p.x - center.x) * 0.25f; center.y += (p.y - center.y) * 0.25f }

    fun onGesture(g: HandGesture) {
        when (g) {
            HandGesture.PINCH_MIDDLE -> highlight = (highlight + 1) % current.size
            HandGesture.PINCH_RING -> highlight = (highlight - 1 + current.size) % current.size
            HandGesture.PINCH_INDEX -> current[highlight].action()
            HandGesture.PINCH_LITTLE, HandGesture.FIST -> if (current !== main) show(main, "3D UNIVERSE") else close()
            else -> {}
        }
        invalidate()
    }

    private fun tick() {
        val target = if (isOpen) 1f else 0f
        anim += (target - anim) * 0.2f
        spin = (spin + 0.6f) % 360f
        invalidate()
        postOnAnimation(::tick)
    }

    private fun radius() = min(width, height) * 0.34f

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        // ✋ button
        val b = s * 0.17f
        palmButton.set(width - b - 30f, height * 0.78f, width - 30f, height * 0.78f + b)
        c.drawCircle(palmButton.centerX(), palmButton.centerY(), b / 2, fill)
        c.drawCircle(palmButton.centerX(), palmButton.centerY(), b / 2, ringPaint)
        glyphPaint.textSize = b * 0.45f
        c.drawText("✋", palmButton.centerX(), palmButton.centerY() + b * 0.16f, glyphPaint)

        labelPaint.textSize = s * 0.032f
        c.drawText(handStatus, width / 2f, height * 0.95f, labelPaint)

        if (anim < 0.02f) return
        val r = radius() * (0.6f + 0.4f * anim)
        val alpha = (255 * anim).toInt()
        listOf(ringPaint, dashPaint, glowPaint, fill, fillHi, glyphPaint, labelPaint, titlePaint, pillPaint).forEach { it.alpha = alpha }
        glowPaint.alpha = (alpha * 0.5f).toInt()

        c.drawCircle(center.x, center.y, r, glowPaint)
        c.save(); c.rotate(spin, center.x, center.y)
        c.drawCircle(center.x, center.y, r * 1.18f, dashPaint)
        c.drawArc(RectF(center.x - r * 1.28f, center.y - r * 1.28f, center.x + r * 1.28f, center.y + r * 1.28f), 0f, 70f, false, ringPaint)
        c.drawArc(RectF(center.x - r * 1.28f, center.y - r * 1.28f, center.x + r * 1.28f, center.y + r * 1.28f), 180f, 70f, false, ringPaint)
        c.restore()
        c.save(); c.rotate(-spin * 1.7f, center.x, center.y)
        c.drawCircle(center.x, center.y, r * 0.42f, dashPaint)
        c.restore()

        c.drawCircle(center.x, center.y, r * 0.36f, fill)
        titlePaint.textSize = s * 0.034f
        c.drawText(title, center.x, center.y - s * 0.005f, titlePaint)
        labelPaint.textSize = s * 0.03f
        c.drawText(current[highlight].label, center.x, center.y + s * 0.04f, labelPaint)

        val n = current.size
        val bubble = r * 0.21f
        glyphPaint.textSize = bubble * 0.8f
        labelPaint.textSize = s * 0.034f
        for (i in 0 until n) {
            val a = Math.toRadians((-90.0 + i * 360.0 / n))
            val x = center.x + (cos(a) * r).toFloat(); val y = center.y + (sin(a) * r).toFloat()
            val hi = i == highlight
            val br = if (hi) bubble * 1.2f else bubble
            c.drawCircle(x, y, br, if (hi) fillHi else fill)
            c.drawCircle(x, y, br, ringPaint)
            c.drawText(current[i].glyph, x, y + glyphPaint.textSize * 0.35f, glyphPaint)
            // label on the outside of the circle, on a dark pill so it is readable on any background
            val lx = center.x + (cos(a) * (r + br + labelPaint.textSize * 1.6f)).toFloat()
            val ly = center.y + (sin(a) * (r + br + labelPaint.textSize * 1.1f)).toFloat() + labelPaint.textSize * 0.35f
            val tw = labelPaint.measureText(current[i].label) / 2 + 12f
            c.drawRoundRect(lx - tw, ly - labelPaint.textSize, lx + tw, ly + labelPaint.textSize * 0.35f, 18f, 18f, pillPaint)
            c.drawText(current[i].label, lx, ly, labelPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action != MotionEvent.ACTION_DOWN && e.action != MotionEvent.ACTION_UP) return isOpen
        val onButton = palmButton.contains(e.x, e.y)
        if (e.action == MotionEvent.ACTION_DOWN) return onButton || isOpen   // let AR view get other touches
        if (onButton) { if (isOpen) close() else open(PointF(width / 2f, height * 0.45f)); return true }
        if (!isOpen) return false
        val r = radius(); val n = current.size
        for (i in 0 until n) {
            val a = Math.toRadians((-90.0 + i * 360.0 / n))
            val x = center.x + (cos(a) * r).toFloat(); val y = center.y + (sin(a) * r).toFloat()
            if (hypot(e.x - x, e.y - y) < r * 0.3f) { highlight = i; current[i].action(); invalidate(); return true }
        }
        if (hypot(e.x - center.x, e.y - center.y) > r * 1.5f) close()
        return true
    }
}
