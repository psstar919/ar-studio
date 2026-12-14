package com.pacificsystems.universe3d.ar

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.os.BatteryManager
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.drawable.toBitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

/**
 * Phone on your palm.
 *  PALM    = app menu (3 x 3 grid). Slide your THUMB over an app on your palm and hold 0.5 s -> it opens
 *            as a window in the room (web apps) or full screen (phone apps).
 *  FINGERS = info: time (index), battery (middle), date (ring), open windows (little).
 *  Thumb on INDEX TIP (hold) = next page.  Thumb on LITTLE TIP (hold) = previous page.
 */
class PalmPhoneView(context: Context, private val onOpenWeb: (WebApp) -> Unit, private val windowCount: () -> Int) : View(context) {

    private class Tile(val label: String, val icon: Bitmap, val web: WebApp?, val launch: Intent?)

    private val tiles: List<Tile> by lazy {
        WebApps.all.map { Tile(it.name, WebApps.icon(it), it, null) }
    }
    private val perPage = 12
    private var page = 0
    private val pageCount get() = ((tiles.size + perPage - 1) / perPage).coerceAtLeast(1)

    private var pts: List<PointF>? = null
    private val corners = Array(4) { PointF() }; private var haveCorners = false
    private val palmMatrix = Matrix(); private val inverse = Matrix()

    private var hover = NONE; private var hoverSince = 0L; private var lastFired = 0L

    private val cyan = Color.rgb(90, 225, 255)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 0, 25, 38) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 5f }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 90, 225, 255); style = Paint.Style.STROKE; strokeWidth = 18f; maskFilter = BlurMaskFilter(20f, BlurMaskFilter.Blur.NORMAL) }
    private val tileName = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 30f }
    private val header = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER; textSize = 34f; isFakeBoldText = true }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 90); style = Paint.Style.STROKE; strokeWidth = 7f }
    private val chipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 0, 25, 38) }
    private val chipEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 3f }
    private val chipText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val thumbDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 90) }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL) }
    private val lightText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 235, 250, 255); textAlign = Paint.Align.CENTER; setShadowLayer(10f, 0f, 0f, Color.argb(200, 120, 220, 255))
    }

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("d MMM", Locale.getDefault())

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    private var pointer: PointF? = null

    /** p = palm hand, other = the second (pointing) hand if visible. */
    fun update(p: List<PointF>?, other: List<PointF>? = null) {
        pts = p
        pointer = other?.get(8)
        if (p == null) { haveCorners = false; hover = NONE } else { updateQuad(p); handleThumb(p) }
        invalidate()
    }

    private fun nativeApps(): List<Tile> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0).filter { it.activityInfo.packageName != context.packageName }
            .mapNotNull { ri ->
                val launch = pm.getLaunchIntentForPackage(ri.activityInfo.packageName) ?: return@mapNotNull null
                val bmp = try { ri.loadIcon(pm).toBitmap(128, 128) } catch (e: Exception) { return@mapNotNull null }
                Tile(ri.loadLabel(pm).toString(), bmp, null, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.distinctBy { it.launch?.`package` }.sortedBy { it.label.lowercase() }
    }

    // ---------------------------------------------------------- palm geometry (smoothed)

    private fun updateQuad(p: List<PointF>) {
        // "up" = wrist -> middle knuckle. "right" = up turned 90 deg on screen (so text is never mirrored)
        var ux = p[9].x - p[0].x; var uy = p[9].y - p[0].y
        val len = hypot(ux, uy).coerceAtLeast(1f); ux /= len; uy /= len
        val rx = -uy; val ry = ux
        val cx = (p[0].x + p[5].x + p[9].x + p[17].x) / 4f
        val cy = (p[0].y + p[5].y + p[9].y + p[17].y) / 4f
        val h = len * 0.80f
        val w = kotlin.math.abs((p[17].x - p[5].x) * rx + (p[17].y - p[5].y) * ry) * 0.95f
        val hx = ux * h / 2; val hy = uy * h / 2; val wx = rx * w / 2; val wy = ry * w / 2
        val target = arrayOf(
            PointF(cx + hx - wx, cy + hy - wy),   // top-left
            PointF(cx + hx + wx, cy + hy + wy),   // top-right
            PointF(cx - hx + wx, cy - hy + wy),   // bottom-right
            PointF(cx - hx - wx, cy - hy - wy))   // bottom-left
        val k = if (haveCorners) 0.6f else 1f
        for (i in 0..3) { corners[i].x += (target[i].x - corners[i].x) * k; corners[i].y += (target[i].y - corners[i].y) * k }
        haveCorners = true
        val src = floatArrayOf(0f, 0f, W, 0f, W, H, 0f, H)
        val dst = floatArrayOf(corners[0].x, corners[0].y, corners[1].x, corners[1].y, corners[2].x, corners[2].y, corners[3].x, corners[3].y)
        palmMatrix.setPolyToPoly(src, 0, dst, 0, 4)
        palmMatrix.invert(inverse)
    }

    private fun cellRect(i: Int): RectF {
        val col = i % 3; val row = i / 3
        val cw = (W - 120f) / 3f; val ch = (H - 140f) / 4f
        return RectF(60f + col * cw, 40f + row * ch, 60f + (col + 1) * cw, 40f + (row + 1) * ch)
    }

    // ---------------------------------------------------------- one-hand thumb control

    private val prevArrow = RectF(60f, H - 95f, 220f, H - 20f)
    private val nextArrow = RectF(W - 220f, H - 95f, W - 60f, H - 20f)

    /** Grid cell in SCREEN pixels: 4 columns x 3 rows, level, centred on the palm. */
    private fun screenCell(i: Int): RectF {
        val cx = (corners[0].x + corners[1].x + corners[2].x + corners[3].x) / 4f
        val cy = (corners[0].y + corners[1].y + corners[2].y + corners[3].y) / 4f
        val pw = hypot(corners[1].x - corners[0].x, corners[1].y - corners[0].y)
        val cell = (pw * 0.30f).coerceIn(50f, 200f)
        val col = i % 4; val row = i / 4
        val x0 = cx - cell * 2f; val y0 = cy - cell * 1.5f
        return RectF(x0 + col * cell, y0 + row * cell, x0 + (col + 1) * cell, y0 + (row + 1) * cell)
    }
    private fun screenPrev(): RectF { val a = screenCell(8); return RectF(a.left - a.width() * 0.9f, a.top, a.left, a.bottom) }
    private fun screenNext(): RectF { val a = screenCell(11); return RectF(a.right, a.top, a.right + a.width() * 0.9f, a.bottom) }

    private fun targetAt(screen: PointF): Int {
        if (!haveCorners) return NONE
        if (screenNext().contains(screen.x, screen.y)) return NEXT
        if (screenPrev().contains(screen.x, screen.y)) return PREV
        for (i in 0 until perPage) if (screenCell(i).contains(screen.x, screen.y) && tileAt(i) != null) return i
        return NONE
    }

    private var swipeAnim = 0f
    private var lastTip = PointF()
    private var pageChangedAt = 0L
    private var swipeStartX = Float.NaN; private var swipeStartT = 0L; private var swipeLastX = 0f

    /** Finger sliding sideways across the palm = next / previous page. */
    private fun handleSwipe(screen: PointF?) {
        val now = SystemClock.uptimeMillis()
        if (screen == null) { swipeStartX = Float.NaN; return }
        val g0 = screenCell(0); val g1 = screenCell(perPage - 1)
        val inside = screen.x in g0.left - g0.width()..g1.right + g0.width() && screen.y in g0.top - g0.height()..g1.bottom + g0.height()
        if (!inside) { swipeStartX = Float.NaN; return }
        if (swipeStartX.isNaN() || now - swipeStartT > 700) { swipeStartX = screen.x; swipeStartT = now }
        swipeLastX = screen.x
        val dx = swipeLastX - swipeStartX
        val gridW = g1.right - g0.left
        if (kotlin.math.abs(dx) > gridW * 0.45f && now - lastFired > 500) {
            lastFired = now
            if (dx < 0) { page = (page + 1) % pageCount; swipeAnim = 0.6f } else { page = (page - 1 + pageCount) % pageCount; swipeAnim = -0.6f }
            pageChangedAt = now
            swipeStartX = Float.NaN; hover = NONE
        }
    }

    /** Finger tap on the phone screen over a palm icon. */
    fun tapAt(x: Float, y: Float): Boolean {
        if (pts == null || !haveCorners) return false
        return when (val t = targetAt(PointF(x, y))) {
            NONE -> false
            NEXT -> { page = (page + 1) % pageCount; true }
            PREV -> { page = (page - 1 + pageCount) % pageCount; true }
            else -> { tileAt(t)?.web?.let(onOpenWeb); true }
        }
    }

    private fun handleThumb(p: List<PointF>) {
        handleSwipe(pointer ?: p[4])
        val palm = hypot(p[0].x - p[9].x, p[0].y - p[9].y).coerceAtLeast(1f)
        // other hand's index finger first (most precise), then this hand's thumb
        var target = pointer?.let { targetAt(it) } ?: NONE
        val byPointer = target != NONE
        if (target == NONE) target = targetAt(p[4])
        if (target == NONE && hypot(p[4].x - p[8].x, p[4].y - p[8].y) / palm < 0.22f) target = NEXT
        if (target == NONE && hypot(p[4].x - p[20].x, p[4].y - p[20].y) / palm < 0.22f) target = PREV
        val now = SystemClock.uptimeMillis()
        val tip = pointer ?: p[4]
        val still = hypot(tip.x - lastTip.x, tip.y - lastTip.y) < palm * 0.06f
        lastTip = PointF(tip.x, tip.y)
        if (target != hover || !still || now - pageChangedAt < 1000) { hover = target; hoverSince = now; return }
        if (!swipeStartX.isNaN() && kotlin.math.abs(swipeLastX - swipeStartX) > screenCell(0).width() * 0.5f) { hoverSince = now; return }
        val dwell = if (byPointer) 600 else 700
        if (hover != NONE && now - hoverSince > dwell && now - lastFired > 1000) {
            lastFired = now; hoverSince = now
            when (hover) {
                NEXT -> page = (page + 1) % pageCount
                PREV -> page = (page - 1 + pageCount) % pageCount
                else -> tileAt(hover)?.let { t -> t.web?.let(onOpenWeb) ?: t.launch?.let { context.startActivity(it) } }
            }
        }
    }

    private fun tileAt(i: Int) = tiles.getOrNull(page * perPage + i)

    // ---------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        val p = pts ?: return
        if (!haveCorners) return
        val now = SystemClock.uptimeMillis()
        val prog = if (hover != NONE) ((now - hoverSince) / 450f).coerceIn(0f, 1f) else 0f

        // ---- PALM: level 4 x 3 grid of glowing app icons on the palm
        val cell0 = screenCell(0)
        val sz = cell0.width() * 0.66f
        val slide = swipeAnim * cell0.width() * 4f
        for (i in 0 until perPage) {
            val t = tileAt(i) ?: continue
            val cr = screenCell(i)
            val cx = cr.centerX() + slide; val cy = cr.centerY()
            val ic = RectF(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2)
            halo.color = Color.argb(if (i == hover) 210 else 80, 140, 220, 255)
            c.drawRoundRect(RectF(ic.left - 6, ic.top - 6, ic.right + 6, ic.bottom + 6), sz * 0.3f, sz * 0.3f, halo)
            icon.alpha = if (i == hover) 255 else 225
            c.drawBitmap(t.icon, null, ic, icon)
            if (i == hover) {
                c.drawArc(RectF(ic.left - 8, ic.top - 8, ic.right + 8, ic.bottom + 8), -90f, 360f * prog, false, ring)
                lightText.textSize = sz * 0.34f
                c.drawText(t.label, cx, ic.top - sz * 0.2f, lightText)
            }
        }
        lightText.textSize = sz * 0.6f
        val pr = screenPrev(); val nr = screenNext()
        c.drawText("‹", pr.centerX(), pr.centerY() + sz * 0.2f, lightText)
        c.drawText("›", nr.centerX(), nr.centerY() + sz * 0.2f, lightText)
        if (hover == PREV) c.drawArc(RectF(pr.centerX() - sz / 2, pr.centerY() - sz / 2, pr.centerX() + sz / 2, pr.centerY() + sz / 2), -90f, 360f * prog, false, ring)
        if (hover == NEXT) c.drawArc(RectF(nr.centerX() - sz / 2, nr.centerY() - sz / 2, nr.centerX() + sz / 2, nr.centerY() + sz / 2), -90f, 360f * prog, false, ring)
        val last = screenCell(perPage - 1)
        for (d in 0 until pageCount) {
            thumbDot.alpha = if (d == page) 255 else 90
            c.drawCircle((cell0.left + last.right) / 2 + (d - (pageCount - 1) / 2f) * sz * 0.35f, last.bottom + sz * 0.25f, sz * 0.07f, thumbDot)
        }
        thumbDot.alpha = 255
        swipeAnim *= 0.75f

        // ---- FINGERS: info printed along each finger
        val palmSize = hypot(p[0].x - p[9].x, p[0].y - p[9].y)
        chipText.textSize = (palmSize * 0.12f).coerceIn(18f, 44f)
        alongFinger(c, p, 5, 6, 7, timeFmt.format(Date()), hover == NEXT, prog)
        alongFinger(c, p, 9, 10, 11, "⚡${battery()}%", false, 0f)
        alongFinger(c, p, 13, 14, 15, dateFmt.format(Date()), false, 0f)
        alongFinger(c, p, 17, 18, 19, "▣${windowCount()}", hover == PREV, prog)

        pointer?.let { c.drawCircle(it.x, it.y, 14f, thumbDot) }
        postInvalidateOnAnimation()
    }

    /** Draws text along a finger (between its first and second joints), rotated with the finger. */
    private fun alongFinger(c: Canvas, p: List<PointF>, base: Int, mid: Int, upper: Int, text: String, active: Boolean, prog: Float) {
        val x = (p[mid].x + p[upper].x) / 2f; val y = (p[mid].y + p[upper].y) / 2f
        var ang = Math.toDegrees(kotlin.math.atan2((p[upper].y - p[base].y).toDouble(), (p[upper].x - p[base].x).toDouble())).toFloat()
        if (ang > 90f) ang -= 180f; if (ang < -90f) ang += 180f        // keep text readable
        c.save(); c.rotate(ang, x, y)
        lightText.textSize = chipText.textSize * 0.8f
        c.drawText(text, x, y + lightText.textSize * 0.35f, lightText)
        c.restore()
        if (active) c.drawArc(RectF(p[upper + 1].x - 24, p[upper + 1].y - 24, p[upper + 1].x + 24, p[upper + 1].y + 24), -90f, 360f * prog, false, ring)
    }

    private var batt = -1; private var battAt = 0L
    private fun battery(): Int {
        val t = SystemClock.uptimeMillis()
        if (batt >= 0 && t - battAt < 30000) return batt
        battAt = t
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        batt = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return batt
    }

    companion object { private const val W = 600f; private const val H = 640f; private const val NONE = -1; private const val NEXT = -2; private const val PREV = -3 }
}
