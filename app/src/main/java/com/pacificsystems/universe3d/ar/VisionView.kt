package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import android.view.View

/**
 * VISION VIEWER: scans everything around you in 3D using the phone's depth.
 *  - live depth "thermal" layer over the camera (near = warm, far = cold)
 *  - a 3D point cloud of the room that keeps building up as you move the phone,
 *    drawn back in place every frame (points stay where they are in the real world)
 *  - scan line sweep
 */
class VisionView(context: Context) : View(context) {
    var depthBitmap: Bitmap? = null
    var depthMatrix = Matrix()
    /** World points (x, y, z, colour) collected so far. */
    val cloud = FloatArray(MAX * 4); var count = 0; private var writeAt = 0
    /** World -> screen (4x4 column major, includes viewport). */
    var vp = FloatArray(16); var hasVp = false

    private val img = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 150 }
    private val pt = Paint()
    private val scan = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 120, 240, 255); strokeWidth = 4f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 240, 255); textAlign = Paint.Align.CENTER; letterSpacing = 0.2f }
    private val start = SystemClock.uptimeMillis()

    fun addPoint(x: Float, y: Float, z: Float, color: Int) {
        val o = writeAt * 4
        cloud[o] = x; cloud[o + 1] = y; cloud[o + 2] = z; cloud[o + 3] = Float.fromBits(color)
        writeAt = (writeAt + 1) % MAX; if (count < MAX) count++
    }

    fun clear() { count = 0; writeAt = 0 }

    override fun onDraw(c: Canvas) {
        depthBitmap?.let { c.drawBitmap(it, depthMatrix, img) }
        if (hasVp) {
            val w = width.toFloat(); val h = height.toFloat()
            for (i in 0 until count) {
                val o = i * 4
                val x = cloud[o]; val y = cloud[o + 1]; val z = cloud[o + 2]
                val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
                val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
                val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
                if (cw <= 0.05f) continue
                val sx = (cx / cw * 0.5f + 0.5f) * w; val sy = (1f - (cy / cw * 0.5f + 0.5f)) * h
                if (sx < 0 || sy < 0 || sx > w || sy > h) continue
                pt.color = cloud[o + 3].toRawBits()
                val s = (6f / cw).coerceIn(2f, 7f)
                c.drawRect(sx - s / 2, sy - s / 2, sx + s / 2, sy + s / 2, pt)
            }
        }
        val t = ((SystemClock.uptimeMillis() - start) % 2000) / 2000f
        c.drawLine(0f, height * t, width.toFloat(), height * t, scan)
        text.textSize = width * 0.035f
        c.drawText("VISION SCAN  •  ${count / 1000}K POINTS  •  MOVE THE PHONE AROUND", width / 2f, height * 0.06f, text)
        postInvalidateOnAnimation()
    }

    companion object { const val MAX = 60000 }
}
