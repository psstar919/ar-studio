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
        WebApps.all.map { Tile(it.name, WebApps.icon(it), it, null) } + nativeApps()
    }
    private val perPage = 9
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

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("d MMM", Locale.getDefault())

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun update(p: List<PointF>?) {
        pts = p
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
        // palm square: index knuckle to little knuckle on top, wrist line at the bottom, a bit bigger
        val ax = p[5].x - p[17].x; val ay = p[5].y - p[17].y
        val tl = PointF(p[5].x + ax * 0.08f, p[5].y + ay * 0.08f)
        val tr = PointF(p[17].x - ax * 0.08f, p[17].y - ay * 0.08f)
        val br = PointF(p[0].x - ax * 0.45f, p[0].y - ay * 0.45f)
        val bl = PointF(p[0].x + ax * 0.45f, p[0].y + ay * 0.45f)
        val target = arrayOf(tl, tr, br, bl)
        val k = if (haveCorners) 0.5f else 1f
        for (i in 0..3) { corners[i].x += (target[i].x - corners[i].x) * k; corners[i].y += (target[i].y - corners[i].y) * k }
        haveCorners = true
        val src = floatArrayOf(0f, 0f, W, 0f, W, H, 0f, H)
        val dst = floatArrayOf(corners[0].x, corners[0].y, corners[1].x, corners[1].y, corners[2].x, corners[2].y, corners[3].x, corners[3].y)
        palmMatrix.setPolyToPoly(src, 0, dst, 0, 4)
        palmMatrix.invert(inverse)
    }

    private fun cellRect(i: Int): RectF {
        val col = i % 3; val row = i / 3
        val cw = (W - 60f) / 3f; val ch = (H - 130f) / 3f
        return RectF(30f + col * cw, 100f + row * ch, 30f + (col + 1) * cw, 100f + (row + 1) * ch)
    }

    // ---------------------------------------------------------- one-hand thumb control

    private fun handleThumb(p: List<PointF>) {
        val palm = hypot(p[0].x - p[9].x, p[0].y - p[9].y).coerceAtLeast(1f)
        val thumb = floatArrayOf(p[4].x, p[4].y)
        inverse.mapPoints(thumb)
        var target = NONE
        if (thumb[0] in 0f..W && thumb[1] in 0f..H) {
            for (i in 0 until perPage) if (cellRect(i).contains(thumb[0], thumb[1]) && tileAt(i) != null) target = i
        }
        if (target == NONE && hypot(p[4].x - p[8].x, p[4].y - p[8].y) / palm < 0.22f) target = NEXT
        if (target == NONE && hypot(p[4].x - p[20].x, p[4].y - p[20].y) / palm < 0.22f) target = PREV
        val now = SystemClock.uptimeMillis()
        if (target != hover) { hover = target; hoverSince = now; return }
        if (hover != NONE && now - hoverSince > 500 && now - lastFired > 1200) {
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
        val prog = if (hover != NONE) ((now - hoverSince) / 500f).coerceIn(0f, 1f) else 0f

        // ---- PALM: app grid, warped onto the palm
        c.save(); c.concat(palmMatrix)
        val r = RectF(8f, 8f, W - 8f, H - 8f)
        c.drawRoundRect(r, 50f, 50f, glass); c.drawRoundRect(r, 50f, 50f, glow); c.drawRoundRect(r, 50f, 50f, edge)
        val first = tileAt(0)
        c.drawText(if (first?.web != null) "APPS  •  open as window" else "PHONE APPS  •  full screen", W / 2, 66f, header)
        for (i in 0 until perPage) {
            val t = tileAt(i) ?: continue
            val cr = cellRect(i)
            val s = minOf(cr.width(), cr.height()) * 0.58f
            val ic = RectF(cr.centerX() - s / 2, cr.top + 10f, cr.centerX() + s / 2, cr.top + 10f + s)
            c.drawBitmap(t.icon, null, ic, icon)
            c.drawText(t.label.take(10), cr.centerX(), ic.bottom + 34f, tileName)
            if (i == hover) c.drawArc(RectF(ic.left - 10, ic.top - 10, ic.right + 10, ic.bottom + 10), -90f, 360f * prog, false, ring)
        }
        c.drawText("${page + 1} / $pageCount", W / 2, H - 18f, tileName)
        c.restore()

        // ---- FINGERS: info chips on the finger tips
        val palmSize = hypot(p[0].x - p[9].x, p[0].y - p[9].y)
        chipText.textSize = (palmSize * 0.14f).coerceIn(22f, 48f)
        chip(c, p[8], timeFmt.format(Date()), hover == NEXT, prog)
        chip(c, p[12], "${battery()}%", false, 0f)
        chip(c, p[16], dateFmt.format(Date()), false, 0f)
        chip(c, p[20], "▣ ${windowCount()}", hover == PREV, prog)

        c.drawCircle(p[4].x, p[4].y, 12f, thumbDot)   // shows where your thumb is
        postInvalidateOnAnimation()
    }

    private fun chip(c: Canvas, at: PointF, text: String, active: Boolean, prog: Float) {
        val tw = chipText.measureText(text) / 2 + 18f; val h = chipText.textSize * 0.75f
        val y = at.y - chipText.textSize * 1.1f
        val rr = RectF(at.x - tw, y - h, at.x + tw, y + h * 0.6f)
        c.drawRoundRect(rr, 22f, 22f, chipBg); c.drawRoundRect(rr, 22f, 22f, if (active) ring else chipEdge)
        c.drawText(text, at.x, y + h * 0.25f, chipText)
        if (active) c.drawArc(RectF(at.x - 26, at.y - 26, at.x + 26, at.y + 26), -90f, 360f * prog, false, ring)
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

    companion object { private const val W = 600f; private const val H = 660f; private const val NONE = -1; private const val NEXT = -2; private const val PREV = -3 }
}
