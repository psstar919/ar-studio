package com.pacificsystems.universe3d.ar

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Draws the holographic tools (clock, timer, note, calendar) and the tic-tac-toe board into bitmaps. */
object HoloDraw {
    private val cyan = Color.rgb(80, 225, 255); private val violet = Color.rgb(170, 120, 255)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 18f; color = cyan; maskFilter = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = cyan; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true; setShadowLayer(16f, 0f, 0f, cyan) }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan; textAlign = Paint.Align.CENTER }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 4, 20, 40) }

    private fun frame(c: Canvas, w: Float, h: Float) {
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        val r = RectF(14f, 14f, w - 14f, h - 14f)
        c.drawRoundRect(r, 40f, 40f, panel); c.drawRoundRect(r, 40f, 40f, glow); c.drawRoundRect(r, 40f, 40f, line)
    }

    fun clock(b: Bitmap) {
        val c = Canvas(b); val w = b.width.toFloat(); val h = b.height.toFloat(); frame(c, w, h)
        val cal = Calendar.getInstance(); val cx = w / 2; val cy = h * 0.44f; val r = w * 0.32f
        c.drawCircle(cx, cy, r, line)
        for (i in 0 until 60) { val a = Math.toRadians(i * 6.0 - 90); val l = if (i % 5 == 0) 0.85f else 0.93f
            c.drawLine(cx + (cos(a) * r * l).toFloat(), cy + (sin(a) * r * l).toFloat(), cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(), line) }
        fun hand(deg: Double, len: Float, col: Int, wd: Float) { val a = Math.toRadians(deg - 90); val p = Paint(line).apply { color = col; strokeWidth = wd }
            c.drawLine(cx, cy, cx + (cos(a) * r * len).toFloat(), cy + (sin(a) * r * len).toFloat(), p) }
        val sec = cal.get(Calendar.SECOND); val min = cal.get(Calendar.MINUTE); val hr = cal.get(Calendar.HOUR)
        hand((hr + min / 60.0) * 30, 0.5f, Color.WHITE, 12f); hand((min + sec / 60.0) * 6, 0.75f, cyan, 8f); hand(sec * 6.0, 0.9f, violet, 4f)
        text.textSize = w * 0.11f; c.drawText(SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()), cx, h * 0.9f, text)
    }

    fun timer(b: Bitmap, ms: Long, running: Boolean) {
        val c = Canvas(b); val w = b.width.toFloat(); val h = b.height.toFloat(); frame(c, w, h)
        val s = ms / 1000; val txt = String.format(Locale.US, "%02d:%02d.%d", s / 60, s % 60, (ms / 100) % 10)
        val ring = RectF(w * 0.18f, h * 0.12f, w * 0.82f, h * 0.76f)
        c.drawArc(ring, -90f, 360f * ((ms % 60000) / 60000f), false, line)
        text.textSize = w * 0.14f; c.drawText(txt, w / 2, h * 0.49f, text)
        dim.textSize = w * 0.06f; c.drawText(if (running) "TAP TO PAUSE" else "TAP TO START  •  HOLD 🗑 TO RESET", w / 2, h * 0.9f, dim)
    }

    fun note(b: Bitmap, s: String) {
        val c = Canvas(b); val w = b.width.toFloat(); val h = b.height.toFloat(); frame(c, w, h)
        dim.textSize = w * 0.06f; c.drawText("HOLO NOTE", w / 2, h * 0.12f, dim)
        text.textSize = w * 0.075f; text.textAlign = Paint.Align.LEFT
        val words = (if (s.isEmpty()) "Open ⌨ KEYBOARD and type…" else s).split(" ")
        var lineStr = ""; var y = h * 0.25f
        for (wd in words) { val t = if (lineStr.isEmpty()) wd else "$lineStr $wd"
            if (text.measureText(t) > w * 0.84f) { c.drawText(lineStr, w * 0.08f, y, text); y += text.textSize * 1.3f; lineStr = wd } else lineStr = t }
        c.drawText(lineStr + if ((System.currentTimeMillis() / 500) % 2 == 0L) "▌" else "", w * 0.08f, y, text)
        text.textAlign = Paint.Align.CENTER
    }

    fun calendar(b: Bitmap) {
        val c = Canvas(b); val w = b.width.toFloat(); val h = b.height.toFloat(); frame(c, w, h)
        val cal = Calendar.getInstance(); val today = cal.get(Calendar.DAY_OF_MONTH)
        text.textSize = w * 0.08f; c.drawText(SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date()).uppercase(), w / 2, h * 0.14f, text)
        cal.set(Calendar.DAY_OF_MONTH, 1); val first = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7; val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val cw = w * 0.84f / 7; val top = h * 0.26f
        dim.textSize = w * 0.045f
        "MTWTFSS".forEachIndexed { i, ch -> c.drawText(ch.toString(), w * 0.08f + cw * (i + 0.5f), top, dim) }
        for (d in 1..days) { val i = first + d - 1; val x = w * 0.08f + cw * (i % 7 + 0.5f); val y = top + cw * 0.9f * (i / 7 + 1)
            if (d == today) c.drawCircle(x, y - dim.textSize * 0.35f, cw * 0.42f, glow)
            text.textSize = w * 0.05f; c.drawText("$d", x, y, text) }
    }

    fun board(b: Bitmap, cells: IntArray, status: String) {
        val c = Canvas(b); val w = b.width.toFloat(); val h = b.height.toFloat(); frame(c, w, h)
        val m = w * 0.12f; val cell = (w - 2 * m) / 3
        for (i in 1..2) { c.drawLine(m + cell * i, m, m + cell * i, m + cell * 3, line); c.drawLine(m, m + cell * i, m + cell * 3, m + cell * i, line) }
        for (i in 0 until 9) {
            val cx = m + cell * (i % 3 + 0.5f); val cy = m + cell * (i / 3 + 0.5f); val r = cell * 0.3f
            when (cells[i]) {
                1 -> { val p = Paint(line).apply { strokeWidth = 12f }; c.drawLine(cx - r, cy - r, cx + r, cy + r, p); c.drawLine(cx + r, cy - r, cx - r, cy + r, p) }
                2 -> c.drawCircle(cx, cy, r, Paint(line).apply { color = violet; strokeWidth = 12f })
            }
        }
        dim.textSize = w * 0.055f; c.drawText(status, w / 2, h - m * 0.35f, dim)
    }
}
