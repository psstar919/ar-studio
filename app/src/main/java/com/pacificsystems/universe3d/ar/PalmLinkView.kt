package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * STEP 1
 *  - Show one palm (or both palms) open to the camera.
 *  - The app scans and CALIBRATES the palm(s) with a sci-fi effect, then "PALM LINKED".
 *  - A menu of buttons appears above your palm (between both hands if you show two).
 *  - Press a button: hold the other hand's fingertip on it, or touch it on the screen.
 *  - Fist = hide the menu. Show your palm again = menu back.
 */
class PalmLinkView(context: Context, private val onButton: (String) -> Unit) : View(context) {

    // ---------------------------------------------------------------- state
    private class Hand { var pts: List<PointF>? = null; var gesture = HandGesture.NONE }
    private val hands = arrayOf(Hand(), Hand())

    private var calib = 0f                  // 0..1 calibration progress
    private var calibStart = 0L
    var linked = false; private set
    var showPoints = true
    private var linkedAt = 0L
    private var menuShown = false
    private var menuAlpha = 0f
    private val menuCenter = PointF(); private var menuW = 0f; private var haveMenuPos = false
    private var twoHands = false
    private var lastSeen = 0L

    private val buttons = listOf("3D VIEWER" to "◈", "VISION" to "◎", "MUSIC" to "♫", "GAMES" to "◆", "HOLO" to "✦", "KEYBOARD" to "⌨", "APPS" to "▣", "SETTINGS" to "⚙", "CLOSE" to "✕")
    private var hover = -1; private var hoverSince = 0L; private var lastPress = 0L
    private var pressed = -1; private var pressedAt = 0L
    private var touchPoint: PointF? = null

    // ---------------------------------------------------------------- paints
    private val cyan = Color.rgb(80, 225, 255)
    private val violet = Color.rgb(160, 110, 255)
    private val neon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
    private val neonGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 16f; strokeCap = Paint.Cap.ROUND; maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val scanP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = violet; strokeWidth = 5f; maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL) }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 8f; strokeCap = Paint.Cap.ROUND }
    private val arcBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 80, 225, 255); style = Paint.Style.STROKE; strokeWidth = 8f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true; letterSpacing = 0.15f; setShadowLayer(14f, 0f, 0f, cyan) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER; letterSpacing = 0.2f }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 4, 18, 32) }
    private val btnFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val btnEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 90); style = Paint.Style.STROKE; strokeWidth = 6f; strokeCap = Paint.Cap.ROUND }
    private val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 90); maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL) }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    // ---------------------------------------------------------------- input from hand tracking

    fun update(main: List<PointF>?, mainGesture: HandGesture, second: List<PointF>?) {
        hands[0].pts = main; hands[0].gesture = mainGesture
        hands[1].pts = second; hands[1].gesture = second?.let { HandTracker.classify(it) } ?: HandGesture.NONE
        val now = SystemClock.uptimeMillis()
        if (main != null) lastSeen = now

        val openPalms = hands.filter { it.pts != null && it.gesture == HandGesture.OPEN_PALM }
        // ---- calibration
        if (!linked) {
            if (openPalms.isNotEmpty() && steady(openPalms[0].pts!!)) {
                if (calibStart == 0L) calibStart = now
                calib = ((now - calibStart) / CALIB_MS).coerceIn(0f, 1f)
                if (calib >= 1f) { linked = true; linkedAt = now; menuShown = true; SciFiSound.open() }
            } else { calibStart = 0L; calib = max(0f, calib - 0.05f) }
        } else {
            // ---- show / hide menu
            if (openPalms.isNotEmpty() && !menuShown) { menuShown = true; SciFiSound.tap(3) }
            if (hands[0].gesture == HandGesture.FIST && menuShown) { menuShown = false; SciFiSound.close() }
            if (main == null && now - lastSeen > 2500) menuShown = false
        }
        twoHands = openPalms.size == 2
        placeMenu()
        handlePointer(now)
        invalidate()
    }

    private var prevCenter = PointF(); private var stillSince = 0L
    private fun steady(p: List<PointF>): Boolean {
        val c = center(p); val size = palmSize(p)
        val moved = hypot(c.x - prevCenter.x, c.y - prevCenter.y) > size * 0.35f
        prevCenter = c
        return !moved
    }

    private fun center(p: List<PointF>) = PointF((p[0].x + p[5].x + p[9].x + p[17].x) / 4f, (p[0].y + p[5].y + p[9].y + p[17].y) / 4f)
    private fun palmSize(p: List<PointF>) = hypot(p[0].x - p[9].x, p[0].y - p[9].y).coerceAtLeast(1f)

    private var ringR = 0f
    /** Circular menu centred on the palm (or between both palms). */
    private fun placeMenu() {
        val a = hands[0].pts ?: return
        val target: PointF; val r: Float
        if (twoHands && hands[1].pts != null) {
            val b = hands[1].pts!!
            val ca = center(a); val cb = center(b)
            target = PointF((ca.x + cb.x) / 2f, (ca.y + cb.y) / 2f)
            r = (hypot(ca.x - cb.x, ca.y - cb.y) * 0.55f).coerceIn(width * 0.22f, width * 0.42f)
        } else {
            target = center(a)
            r = (palmSize(a) * 1.75f).coerceIn(width * 0.2f, width * 0.4f)
        }
        if (!haveMenuPos) { menuCenter.set(target); ringR = r; haveMenuPos = true }
        menuCenter.x += (target.x - menuCenter.x) * 0.3f; menuCenter.y += (target.y - menuCenter.y) * 0.3f
        ringR += (r - ringR) * 0.2f
    }

    /** Button circles on the ring: (cx, cy, radius) packed in RectF for hit tests. */
    private fun buttonRects(): List<RectF> {
        val n = buttons.size
        val br = (ringR * 0.36f).coerceAtMost(ringR * Math.PI.toFloat() / n * 0.9f)
        return (0 until n).map { i ->
            val a = Math.toRadians(-90.0 + i * 360.0 / n)
            val x = menuCenter.x + (cos(a) * ringR).toFloat(); val y = menuCenter.y + (sin(a) * ringR).toFloat()
            RectF(x - br, y - br, x + br, y + br)
        }
    }

    private fun handlePointer(now: Long) {
        if (!menuShown) { hover = -1; return }
        // the pointing fingertip: the other hand's index finger (or a screen touch)
        val pointer = touchPoint ?: hands[1].pts?.get(8)?.takeIf { !twoHands }
        val rects = buttonRects()
        val h = pointer?.let { p -> rects.indexOfFirst { it.contains(p.x, p.y) } } ?: -1
        if (h != hover) { hover = h; hoverSince = now; return }
        if (hover >= 0 && now - hoverSince > DWELL_MS && now - lastPress > 900) press(hover, now)
    }

    private fun press(i: Int, now: Long) {
        lastPress = now; pressed = i; pressedAt = now; hoverSince = now
        SciFiSound.tap(i)
        val name = buttons[i].first
        if (name == "CLOSE") { menuShown = false; SciFiSound.close() }
        onButton(name)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!menuShown) return false
        val rects = buttonRects()
        val i = rects.indexOfFirst { it.contains(e.x, e.y) }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { if (i < 0) return false; touchPoint = PointF(e.x, e.y); hover = i }
            MotionEvent.ACTION_MOVE -> { touchPoint = PointF(e.x, e.y); hover = i }
            MotionEvent.ACTION_UP -> { if (i >= 0) press(i, SystemClock.uptimeMillis()); touchPoint = null; hover = -1 }
            MotionEvent.ACTION_CANCEL -> { touchPoint = null; hover = -1 }
        }
        invalidate(); return true
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()

        if (!linked) {
            val p = hands[0].pts
            if (p == null) {
                small.textSize = w * 0.04f; small.alpha = 220
                c.drawText("SHOW YOUR OPEN PALM TO LINK", w / 2, height * 0.88f, small)
            } else drawCalibration(c, p, now)
        } else if (now - linkedAt < 1400) {
            drawLinkedBurst(c, now)
        }

        // menu fade
        menuAlpha += ((if (menuShown) 1f else 0f) - menuAlpha) * 0.2f
        if (menuAlpha > 0.02f && haveMenuPos) drawMenu(c, now)

        // live hand tracking: all 21 points on each hand
        if (linked && showPoints) for (h in hands) h.pts?.let { p ->
            neon.alpha = 150
            for ((x, y) in BONES) c.drawLine(p[x].x, p[x].y, p[y].x, p[y].y, neon)
            for (pt in p) c.drawCircle(pt.x, pt.y, 5f, dot)
        }
        // pointing fingertip marker
        if (menuShown) (touchPoint ?: hands[1].pts?.get(8)?.takeIf { !twoHands })?.let { c.drawCircle(it.x, it.y, 14f, tip) }

        postInvalidateOnAnimation()
    }

    private fun drawCalibration(c: Canvas, p: List<PointF>, now: Long) {
        val cen = center(p); val size = palmSize(p)
        // neon hand outline
        val glowA = (120 + 100 * sin(now / 180.0)).toInt()
        neonGlow.alpha = glowA
        for ((a, b) in BONES) { c.drawLine(p[a].x, p[a].y, p[b].x, p[b].y, neonGlow) }
        for ((a, b) in BONES) { c.drawLine(p[a].x, p[a].y, p[b].x, p[b].y, neon) }
        for (pt in p) c.drawCircle(pt.x, pt.y, 6f, dot)
        // scanning line sweeping over the hand
        val top = p.minOf { it.y } - 20; val bottom = p.maxOf { it.y } + 20
        val left = p.minOf { it.x } - 30; val right = p.maxOf { it.x } + 30
        val sy = top + (bottom - top) * ((now % 1200) / 1200f)
        c.drawLine(left, sy, right, sy, scanP)
        // progress ring around the palm
        val r = size * 0.9f
        val rr = RectF(cen.x - r, cen.y - r, cen.x + r, cen.y + r)
        c.drawOval(rr, arcBg)
        c.drawArc(rr, -90f, 360f * calib, false, arc)
        for (k in 0 until 12) {                      // rotating tick marks
            val a = Math.toRadians((k * 30 + now / 10.0) % 360)
            c.drawLine(cen.x + (cos(a) * r * 1.08).toFloat(), cen.y + (sin(a) * r * 1.08).toFloat(),
                cen.x + (cos(a) * r * 1.16).toFloat(), cen.y + (sin(a) * r * 1.16).toFloat(), neon)
        }
        text.textSize = width * 0.05f; text.alpha = 255
        c.drawText(if (calib > 0f) "CALIBRATING ${(calib * 100).toInt()}%" else "HOLD YOUR PALM STILL", cen.x, cen.y + r * 1.45f, text)
    }

    private fun drawLinkedBurst(c: Canvas, now: Long) {
        val t = (now - linkedAt) / 1400f
        val cen = hands[0].pts?.let { center(it) } ?: PointF(width / 2f, height / 2f)
        neonGlow.alpha = (255 * (1 - t)).toInt()
        c.drawCircle(cen.x, cen.y, width * 0.1f + t * width * 0.6f, neonGlow)
        text.textSize = width * 0.065f; text.alpha = (255 * min(1f, (1 - t) * 2f)).toInt()
        c.drawText("PALM LINKED", width / 2f, height * 0.2f, text)
    }

    private fun drawMenu(c: Canvas, now: Long) {
        val a = (255 * menuAlpha).toInt()
        val grow = 0.6f + 0.4f * menuAlpha
        val r = ringR * grow
        // rings
        neonGlow.alpha = (90 * menuAlpha).toInt(); c.drawCircle(menuCenter.x, menuCenter.y, r, neonGlow)
        arcBg.alpha = (90 * menuAlpha).toInt(); c.drawCircle(menuCenter.x, menuCenter.y, r, arcBg)
        c.save(); c.rotate((now / 25f) % 360f, menuCenter.x, menuCenter.y)
        neon.alpha = (160 * menuAlpha).toInt()
        val rr = RectF(menuCenter.x - r * 1.22f, menuCenter.y - r * 1.22f, menuCenter.x + r * 1.22f, menuCenter.y + r * 1.22f)
        for (k in 0 until 3) c.drawArc(rr, k * 120f, 70f, false, neon)
        c.restore()
        // buttons
        val rects = buttonRects()
        for ((i, b) in rects.withIndex()) {
            val cx = menuCenter.x + (b.centerX() - menuCenter.x) * grow; val cy = menuCenter.y + (b.centerY() - menuCenter.y) * grow
            val br = b.width() / 2f
            val hi = i == hover; val flash = i == pressed && now - pressedAt < 250
            btnFill.color = when { flash -> Color.argb(235, 120, 230, 255); hi -> Color.argb(215, 40, 120, 200); else -> Color.argb(175, 8, 36, 70) }
            btnFill.alpha = (btnFill.alpha * menuAlpha).toInt()
            c.drawCircle(cx, cy, br, btnFill)
            btnEdge.color = if (hi) Color.WHITE else cyan; btnEdge.alpha = a
            c.drawCircle(cx, cy, br, btnEdge)
            glyph.textSize = br * 0.75f; glyph.alpha = a
            c.drawText(buttons[i].second, cx, cy + glyph.textSize * 0.15f, glyph)
            small.textSize = br * 0.3f; small.alpha = a
            c.drawText(buttons[i].first, cx, cy + br * 0.62f, small)
            if (hi && touchPoint == null) {
                val prog = ((now - hoverSince) / DWELL_MS).coerceIn(0f, 1f)
                c.drawArc(RectF(cx - br - 8, cy - br - 8, cx + br + 8, cy + br + 8), -90f, 360f * prog, false, ring)
            }
        }
        small.textSize = width * 0.03f; small.alpha = a
        c.drawText(if (twoHands) "TWO-HAND MODE" else "3D UNIVERSE", menuCenter.x, menuCenter.y - r - r * 0.5f, small)
    }

    private val path = Path()
    /** Button shape with cut corners (sci-fi). */
    private fun hexRect(r: RectF, p: Path) {
        val k = r.height() * 0.18f
        p.moveTo(r.left + k, r.top); p.lineTo(r.right - k, r.top); p.lineTo(r.right, r.top + k)
        p.lineTo(r.right, r.bottom - k); p.lineTo(r.right - k, r.bottom); p.lineTo(r.left + k, r.bottom)
        p.lineTo(r.left, r.bottom - k); p.lineTo(r.left, r.top + k); p.close()
    }

    companion object {
        private const val CALIB_MS = 1800f
        private const val DWELL_MS = 600f
        val BONES = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20)
    }
}
