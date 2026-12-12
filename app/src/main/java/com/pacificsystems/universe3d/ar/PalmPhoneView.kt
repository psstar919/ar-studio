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
 * "Phone on your palm": your real phone's apps projected onto your hand.
 *  - Palm: clock, date, battery, page, name of the app your thumb is on.
 *  - Finger joints (12 slots): app icons.
 *  - One-hand control: touch thumb tip to a finger joint and hold 0.4 s -> opens that app.
 *    Thumb on the base of the index finger (hold) -> next page of apps.
 */
class PalmPhoneView(context: Context) : View(context) {

    class AppEntry(val label: String, val icon: Bitmap, val launch: Intent)

    private val apps: List<AppEntry> by lazy { loadApps() }
    private var page = 0
    private val slotsPerPage = 12
    private val slotJoints = intArrayOf(8, 7, 6, 12, 11, 10, 16, 15, 14, 20, 19, 18)   // finger tips first

    private var pts: List<PointF>? = null
    private var focus = -1                 // slot index, or PAGE_SLOT
    private var focusSince = 0L
    private var lastFired = 0L

    private val cyan = Color.rgb(90, 225, 255)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 0, 30, 45) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; style = Paint.Style.STROKE; strokeWidth = 4f }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 90, 225, 255); style = Paint.Style.STROKE; strokeWidth = 16f; maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL) }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 150f; isFakeBoldText = true }
    private val mid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER; textSize = 46f }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 34f }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 210, 90); style = Paint.Style.STROKE; strokeWidth = 6f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 38f; setShadowLayer(8f, 0f, 0f, Color.BLACK) }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 20, 30) }

    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    private val palmMatrix = Matrix()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun update(p: List<PointF>?) { pts = p; if (p != null) handleThumb(p) else focus = -1; invalidate() }

    // ------------------------------------------------------------ apps

    private fun loadApps(): List<AppEntry> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val preferred = listOf("whatsapp", "youtube", "camera", "chrome", "dialer", "phone", "messag", "gmail", "maps",
            "instagram", "gallery", "photos", "spotify", "settings", "calendar", "clock")
        val size = 128
        return pm.queryIntentActivities(main, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .mapNotNull { ri ->
                val pkg = ri.activityInfo.packageName
                val launch = pm.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
                val icon = try { ri.loadIcon(pm).toBitmap(size, size) } catch (e: Exception) { return@mapNotNull null }
                AppEntry(ri.loadLabel(pm).toString(), icon, launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            .distinctBy { it.launch.`package` }
            .sortedWith(compareBy<AppEntry> { a ->
                val key = (a.label + " " + a.launch.`package`).lowercase()
                preferred.indexOfFirst { key.contains(it) }.let { if (it < 0) 999 else it }
            }.thenBy { it.label.lowercase() })
    }

    private val pageCount get() = ((apps.size + slotsPerPage - 1) / slotsPerPage).coerceAtLeast(1)
    private fun appAt(slot: Int): AppEntry? = apps.getOrNull(page * slotsPerPage + slot)

    // ------------------------------------------------------------ one-hand thumb control

    private fun handleThumb(p: List<PointF>) {
        val palm = hypot(p[0].x - p[9].x, p[0].y - p[9].y).coerceAtLeast(1f)
        val thumb = p[4]
        var best = -1; var bestD = Float.MAX_VALUE
        for (i in slotJoints.indices) {
            val d = hypot(thumb.x - p[slotJoints[i]].x, thumb.y - p[slotJoints[i]].y)
            if (d < bestD) { bestD = d; best = i }
        }
        val dPage = hypot(thumb.x - p[5].x, thumb.y - p[5].y)
        val target = when {
            bestD / palm < 0.22f && (appAt(best) != null) -> best
            dPage / palm < 0.20f -> PAGE_SLOT
            else -> -1
        }
        val now = SystemClock.uptimeMillis()
        if (target != focus) { focus = target; focusSince = now; return }
        if (focus >= 0 || focus == PAGE_SLOT) {
            if (now - focusSince > 400 && now - lastFired > 1200) {
                lastFired = now
                if (focus == PAGE_SLOT) { page = (page + 1) % pageCount }
                else appAt(focus)?.let { context.startActivity(it.launch) }
                focusSince = now
            }
        }
    }

    // ------------------------------------------------------------ drawing

    override fun onDraw(c: Canvas) {
        val p = pts ?: return
        // palm quad: index base, pinky base, and two points either side of the wrist
        val across = PointF(p[5].x - p[17].x, p[5].y - p[17].y)
        val tl = p[5]; val tr = p[17]
        val br = PointF(p[0].x - across.x * 0.35f, p[0].y - across.y * 0.35f)
        val bl = PointF(p[0].x + across.x * 0.35f, p[0].y + across.y * 0.35f)
        val src = floatArrayOf(0f, 0f, W, 0f, W, H, 0f, H)
        val dst = floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y)
        palmMatrix.setPolyToPoly(src, 0, dst, 0, 4)

        // ---- palm screen (drawn in a virtual 600x700 canvas, warped onto the palm)
        c.save(); c.concat(palmMatrix)
        val r = RectF(20f, 20f, W - 20f, H - 20f)
        c.drawRoundRect(r, 60f, 60f, glass)
        c.drawRoundRect(r, 60f, 60f, glow)
        c.drawRoundRect(r, 60f, 60f, edge)
        val now = Date()
        c.drawText(timeFmt.format(now), W / 2, 230f, big)
        c.drawText(dateFmt.format(now), W / 2, 300f, mid)
        c.drawText("Battery ${battery()}%", W / 2, 360f, small)
        val focusName = when (focus) { PAGE_SLOT -> "Next page"; -1 -> "Thumb on a finger to open"; else -> appAt(focus)?.label ?: "" }
        c.drawText(focusName, W / 2, 470f, mid)
        if (focus >= 0 || focus == PAGE_SLOT) {
            val prog = ((SystemClock.uptimeMillis() - focusSince) / 400f).coerceIn(0f, 1f)
            c.drawArc(RectF(W / 2 - 50, 510f, W / 2 + 50, 610f), -90f, 360f * prog, false, ring)
        }
        c.drawText("Page ${page + 1}/$pageCount", W / 2, 660f, small)
        c.restore()

        // ---- app icons on the finger joints
        val palmSize = hypot(p[0].x - p[9].x, p[0].y - p[9].y)
        val iconR = (palmSize * 0.13f).coerceIn(22f, 70f)
        for (i in slotJoints.indices) {
            val app = appAt(i) ?: continue
            val j = p[slotJoints[i]]
            val dst2 = RectF(j.x - iconR, j.y - iconR, j.x + iconR, j.y + iconR)
            iconPaint.alpha = if (i == focus) 255 else 215
            c.drawBitmap(app.icon, null, dst2, iconPaint)
            if (i == focus) {
                c.drawCircle(j.x, j.y, iconR * 1.35f, ring)
                val tw = label.measureText(app.label) / 2 + 16f
                val ly = j.y - iconR * 1.7f
                c.drawRoundRect(j.x - tw, ly - 40f, j.x + tw, ly + 12f, 20f, 20f, pill)
                c.drawText(app.label, j.x, ly, label)
            }
        }
        // page button marker on index base
        c.drawCircle(p[5].x, p[5].y, iconR * 0.6f, if (focus == PAGE_SLOT) ring else edge)
        postInvalidateOnAnimation()
    }

    private var batt = -1; private var battAt = 0L
    private fun battery(): Int {
        val t = SystemClock.uptimeMillis()
        if (batt >= 0 && t - battAt < 30000) return batt
        battAt = t
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0); val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        batt = lvl * 100 / sc.coerceAtLeast(1); return batt
    }

    companion object { private const val W = 600f; private const val H = 700f; private const val PAGE_SLOT = -2 }
}
