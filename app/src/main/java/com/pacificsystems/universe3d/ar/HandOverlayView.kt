package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.View
import kotlin.math.hypot

/**
 * 1) Real-hand cutout: paints your real hand (from the camera image) ON TOP of every virtual screen
 *    and object, so your hand is always in front, like a headset.
 * 2) Optional thin sci-fi skeleton + pinch / pointer markers.
 */
class HandOverlayView(context: Context) : View(context) {
    private var pts: List<PointF>? = null
    private var gesture = HandGesture.NONE
    private var image: Bitmap? = null
    private var map = FloatArray(6)
    private var raw: List<List<PointF>> = emptyList()
    var showSkeleton = true
    var pointer: PointF? = null           // laser dot when pointing
    var pointerProgress = 0f

    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 90, 220, 255); strokeWidth = 3f; style = Paint.Style.STROKE }
    private val joint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255) }
    private val pinch = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 210, 90); style = Paint.Style.STROKE; strokeWidth = 6f }
    private val laser = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 80, 80); maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL) }
    private val img = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val m = Matrix()

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun update(p: List<PointF>?, g: HandGesture, image: Bitmap?, map: FloatArray, raw: List<List<PointF>>) {
        pts = p; gesture = g; this.image = image; this.map = map; this.raw = raw; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // ---- 1. real hand in front of everything
        val bmp = image
        if (bmp != null && raw.isNotEmpty()) {
            m.setPolyToPoly(
                floatArrayOf(0f, 0f, bmp.width.toFloat(), 0f, 0f, bmp.height.toFloat()), 0,
                floatArrayOf(map[0], map[1], map[0] + map[2], map[1] + map[3], map[0] + map[4], map[1] + map[5]), 0, 3)
            for (h in raw) {
                if (h.size < 21) continue
                val clip = handShape(h)
                canvas.save(); canvas.clipPath(clip); canvas.drawBitmap(bmp, m, img); canvas.restore()
            }
        }
        val p = pts ?: return
        // ---- 2. thin skeleton
        if (showSkeleton) {
            for ((a, b) in BONES) canvas.drawLine(p[a].x, p[a].y, p[b].x, p[b].y, bone)
            for (i in TIPS) canvas.drawCircle(p[i].x, p[i].y, 6f, joint)
        }
        val touchTip = when (gesture) {
            HandGesture.PINCH_INDEX -> 8; HandGesture.PINCH_MIDDLE -> 12
            HandGesture.PINCH_RING -> 16; HandGesture.PINCH_LITTLE -> 20; else -> -1
        }
        if (touchTip > 0) canvas.drawCircle((p[4].x + p[touchTip].x) / 2, (p[4].y + p[touchTip].y) / 2, 30f, pinch)
        pointer?.let {
            canvas.drawCircle(it.x, it.y, 16f, laser)
            if (pointerProgress > 0f) canvas.drawArc(it.x - 30, it.y - 30, it.x + 30, it.y + 30, -90f, 360f * pointerProgress, false, pinch)
        }
    }

    /** Hand silhouette: thick rounded fingers + filled palm, built from the 21 points. */
    private fun handShape(h: List<PointF>): Path {
        val palm = hypot(h[0].x - h[9].x, h[0].y - h[9].y)
        val path = Path()
        val fingers = Path()
        for ((a, b) in BONES) { fingers.moveTo(h[a].x, h[a].y); fingers.lineTo(h[b].x, h[b].y) }
        stroke.strokeWidth = palm * 0.30f
        stroke.getFillPath(fingers, path)
        val palmPoly = Path().apply {
            moveTo(h[0].x, h[0].y); lineTo(h[1].x, h[1].y); lineTo(h[5].x, h[5].y); lineTo(h[9].x, h[9].y)
            lineTo(h[13].x, h[13].y); lineTo(h[17].x, h[17].y); close()
        }
        path.op(palmPoly, Path.Op.UNION)
        // wrist / forearm a little below the wrist point
        val ux = h[0].x - h[9].x; val uy = h[0].y - h[9].y
        val wrist = Path().apply {
            moveTo(h[0].x, h[0].y); lineTo(h[0].x + ux * 0.8f, h[0].y + uy * 0.8f)
        }
        val wr = Path(); stroke.strokeWidth = palm * 0.7f; stroke.getFillPath(wrist, wr)
        path.op(wr, Path.Op.UNION)
        return path
    }

    companion object {
        val TIPS = intArrayOf(4, 8, 12, 16, 20)
        val BONES = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20)
    }
}
