package com.pacificsystems.universe3d.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Holographic arc keyboard (alien-tech redesign of the movie keyboard).
 *  - Keys fan out on curved rows with an opening animation + sounds.
 *  - Type with ONE hand: thumb on the screen, OR in the air: hover your other hand's index finger over a key
 *    and pinch (thumb + index) to press.
 *  - "⇆" moves the fan for left-thumb / right-thumb / both-hands use.
 */
@SuppressLint("ViewConstructor")
class HoloKeyboardView(context: Context, private val onKey: (String) -> Unit) : View(context) {

    private data class Key(val label: String, val value: String, val row: Int, val a0: Float, val a1: Float, val wide: Boolean = false)

    var isOpen = false; private set
    private var openedAt = 0L
    private var layer = 0                  // 0 letters, 1 symbols
    private var shift = false
    private var mode = 1                   // 0 centre, 1 right thumb (default, one hand), 2 left thumb
    private var keys = listOf<Key>()
    private var hover = -1
    private var flash = -1; private var flashAt = 0L
    var preview = ""                       // what you have typed (shown above the keys)
        set(v) { field = v; dirty = true }
    var fanDeg = 72f                       // width of the fan in centre mode
    var dirty = true
    val animating get() = isOpen && SystemClock.uptimeMillis() - openedAt < 700

    private val cyan = Color.rgb(90, 225, 255)
    private val violet = Color.rgb(150, 110, 255)
    private val keyFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f; color = cyan }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 14f; color = cyan; maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; setShadowLayer(10f, 0f, 0f, cyan) }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER }
    private val scan = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = violet }
    private val previewBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 0, 18, 30) }
    private val path = Path()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }   // keys are built once the view has a size

    // ------------------------------------------------------------- layout

    private val lettersRows = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "⌫"),
        listOf("⇧", "z", "x", "c", "v", "b", "n", "m", ",", "."),
    )
    private val symbolRows = listOf(
        listOf("!", "@", "#", "$", "%", "&", "*", "(", ")", "-"),
        listOf("+", "=", "/", "?", ":", ";", "\"", "'", "_", "~"),
        listOf("[", "]", "{", "}", "<", ">", "|", "\\", "^", "⌫"),
        listOf("€", "£", "₹", "°", "•", "…", "©", "™", ",", "."),
    )

    private fun buildKeys() {
        val rows = if (layer == 0) lettersRows else symbolRows
        val list = mutableListOf<Key>()
        val (from, to) = span()
        for ((r, row) in rows.withIndex()) {
            val step = (to - from) / row.size
            row.forEachIndexed { i, k ->
                val shown = if (layer == 0 && shift && k.length == 1 && k[0].isLetter()) k.uppercase() else k
                list += Key(shown, shown, r, from + i * step, from + (i + 1) * step)
            }
        }
        // inner row: function keys
        val fn = listOf(if (layer == 0) "123" else "abc", "⇆", "space", "@", "⏎", "✕")
        val widths = floatArrayOf(1f, 1f, 3f, 1f, 1.3f, 1f)
        val total = widths.sum(); var a = from
        fn.forEachIndexed { i, k -> val w = (to - from) * widths[i] / total; list += Key(k, k, 4, a, a + w, wide = k == "space"); a += w }
        keys = list
    }

    /** Angular span of the fan (degrees, 0 = right, 90 = down on screen). */
    private fun span(): Pair<Float, Float> = when (mode) { 1 -> 190f to 268f; 2 -> 272f to 350f; else -> (270f - fanDeg / 2) to (270f + fanDeg / 2) }

    private fun pivot(): PointF = when (mode) {
        1 -> PointF(width * 0.98f, height * 1.02f)
        2 -> PointF(width * 0.02f, height * 1.02f)
        else -> PointF(width / 2f, height + width * 0.45f)
    }

    private fun radii(): FloatArray {
        val base = if (mode == 0) width * 0.95f else width * 0.98f
        val band = if (mode == 0) width * 0.07f else width * 0.085f
        // row 0 outer ... row 4 inner
        return FloatArray(6) { base - it * band }
    }

    // ------------------------------------------------------------- open / close

    fun open() { if (isOpen) return; if (keys.isEmpty()) buildKeys(); isOpen = true; dirty = true; openedAt = SystemClock.uptimeMillis(); SciFiSound.open(); invalidate() }
    fun close() { if (!isOpen) return; isOpen = false; dirty = true; SciFiSound.close(); hover = -1; invalidate() }
    fun toggle() = if (isOpen) close() else open()

    // ------------------------------------------------------------- input

    private fun keyAt(x: Float, y: Float): Int {
        val pv = pivot(); val rr = radii()
        val d = hypot(x - pv.x, y - pv.y)
        var ang = Math.toDegrees(atan2((y - pv.y).toDouble(), (x - pv.x).toDouble())).toFloat()
        if (ang < 0) ang += 360f
        for ((i, k) in keys.withIndex()) {
            if (d <= rr[k.row] && d > rr[k.row + 1] && ang >= k.a0 && ang < k.a1) return i
        }
        return -1
    }

    private fun press(i: Int) {
        val k = keys.getOrNull(i) ?: return
        flash = i; flashAt = SystemClock.uptimeMillis(); dirty = true
        SciFiSound.tap(i)
        when (k.value) {
            "⇧" -> { shift = !shift; buildKeys() }
            "123" -> { layer = 1; buildKeys() }
            "abc" -> { layer = 0; buildKeys() }
            "⇆" -> { mode = (mode + 1) % 3; buildKeys() }
            "✕" -> close()
            "space" -> onKey(" ")
            "⌫" -> onKey("\b")
            "⏎" -> onKey("\n")
            else -> { onKey(k.value); if (shift) { shift = false; buildKeys() } }
        }
        invalidate()
    }

    /** Air typing: hover position of a fingertip (screen px) or null. */
    fun hoverAt(p: PointF?) { val h = if (p == null || !isOpen) -1 else keyAt(p.x, p.y); if (h != hover) { hover = h; dirty = true }; invalidate() }
    /** Air typing: pinch happened at this point -> press the key there. */
    fun airPress(p: PointF): Boolean { val i = keyAt(p.x, p.y); if (i < 0) return false; press(i); return true }
    fun contains(x: Float, y: Float) = isOpen && keyAt(x, y) >= 0
    /** Touch / pinch at keyboard-pixel coordinates (used by the 3D keyboard). */
    fun pressAt(x: Float, y: Float): Boolean { val i = keyAt(x, y); if (i < 0) return false; press(i); return true }
    fun hoverPx(x: Float, y: Float) { val h = keyAt(x, y); if (h != hover) { hover = h; dirty = true } }
    fun clearHover() { if (hover != -1) { hover = -1; dirty = true } }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isOpen) return false
        val i = keyAt(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (i < 0) return false; hover = i; invalidate() }
            MotionEvent.ACTION_MOVE -> { hover = i; invalidate() }
            MotionEvent.ACTION_UP -> { if (i >= 0) press(i); hover = -1; dirty = true; invalidate() }
            MotionEvent.ACTION_CANCEL -> { hover = -1; invalidate() }
        }
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { buildKeys() }

    // ------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        if (!isOpen) return
        val now = SystemClock.uptimeMillis()
        val t = ((now - openedAt) / 650f).coerceIn(0f, 1f)          // opening animation 0..1
        val ease = 1f - (1f - t) * (1f - t) * (1f - t)
        val pv = pivot(); val rr = radii()
        val (from, to) = span(); val mid = (from + to) / 2

        // energy arc sweeping open
        glow.alpha = (180 * ease).toInt()
        val outer = RectF(pv.x - rr[0] - 14, pv.y - rr[0] - 14, pv.x + rr[0] + 14, pv.y + rr[0] + 14)
        val sweep = (to - from) * ease
        c.drawArc(outer, mid - sweep / 2, sweep, false, glow)

        label.textSize = width * (if (mode == 0) 0.036f else 0.042f)
        for ((i, k) in keys.withIndex()) {
            // keys appear row by row from the inside out, and fan from the centre
            val rowT = ((t * 1.6f) - (4 - k.row) * 0.12f).coerceIn(0f, 1f)
            if (rowT <= 0f) continue
            val a0 = mid + (k.a0 - mid) * rowT; val a1 = mid + (k.a1 - mid) * rowT
            val ro = rr[k.row] - 3; val ri = rr[k.row + 1] + 3
            sector(pv, ri, ro, a0 + 0.6f, a1 - 0.6f)
            val lit = i == hover || (i == flash && now - flashAt < 160)
            keyFill.shader = LinearGradient(pv.x, pv.y - ro, pv.x, pv.y - ri,
                if (lit) Color.argb(230, 60, 200, 255) else Color.argb(150, 20, 40, 120),
                if (lit) Color.argb(230, 140, 110, 255) else Color.argb(150, 10, 20, 60), Shader.TileMode.CLAMP)
            keyFill.alpha = (255 * rowT).toInt()
            c.drawPath(path, keyFill)
            keyEdge.alpha = (255 * rowT).toInt(); keyEdge.color = if (lit) Color.WHITE else cyan
            c.drawPath(path, keyEdge)
            // label at the key centre, upright
            val am = Math.toRadians(((a0 + a1) / 2).toDouble()); val rm = (ro + ri) / 2
            val lx = pv.x + (kotlin.math.cos(am) * rm).toFloat(); val ly = pv.y + (kotlin.math.sin(am) * rm).toFloat()
            label.alpha = (255 * rowT).toInt()
            c.drawText(if (k.value == "space") "⎵" else k.label, lx, ly + label.textSize * 0.35f, label)
        }

        // scanning line across the keys while opening
        if (t < 1f) {
            val sa = from + (to - from) * t
            val a = Math.toRadians(sa.toDouble())
            c.drawLine(pv.x + (kotlin.math.cos(a) * rr[5]).toFloat(), pv.y + (kotlin.math.sin(a) * rr[5]).toFloat(),
                pv.x + (kotlin.math.cos(a) * rr[0]).toFloat(), pv.y + (kotlin.math.sin(a) * rr[0]).toFloat(), scan)
        }

        // typed text preview above the keyboard
        val topY = pv.y - rr[0] - width * 0.05f
        hint.textSize = width * 0.04f
        val text = if (preview.isEmpty()) "type…" else preview.takeLast(34)
        val tw = max(hint.measureText(text), width * 0.3f) / 2 + 30
        c.drawRoundRect(width / 2f - tw, topY - hint.textSize * 1.3f, width / 2f + tw, topY + hint.textSize * 0.5f, 30f, 30f, previewBg)
        hint.alpha = 255; c.drawText(text, width / 2f, topY, hint)

        if (t < 1f || now - flashAt < 200) postInvalidateOnAnimation()
    }

    private fun sector(pv: PointF, ri: Float, ro: Float, a0: Float, a1: Float) {
        path.reset()
        path.arcTo(RectF(pv.x - ro, pv.y - ro, pv.x + ro, pv.y + ro), a0, a1 - a0, true)
        path.arcTo(RectF(pv.x - ri, pv.y - ri, pv.x + ri, pv.y + ri), a1, -(a1 - a0))
        path.close()
    }
}
