package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.view.View

/** Draws the 21 tracked hand points and bones in a sci-fi style over the camera. */
class HandOverlayView(context: Context) : View(context) {
    private var pts: List<PointF>? = null
    private var gesture = HandGesture.NONE

    private val bone = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 90, 220, 255); strokeWidth = 5f; style = Paint.Style.STROKE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 90, 220, 255); strokeWidth = 18f; style = Paint.Style.STROKE; maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL) }
    private val joint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(90, 220, 255) }
    private val pinch = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 210, 90); style = Paint.Style.STROKE; strokeWidth = 6f }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    fun update(p: List<PointF>?, g: HandGesture) { pts = p; gesture = g; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val p = pts ?: return
        for ((a, b) in BONES) { canvas.drawLine(p[a].x, p[a].y, p[b].x, p[b].y, glow) }
        for ((a, b) in BONES) { canvas.drawLine(p[a].x, p[a].y, p[b].x, p[b].y, bone) }
        p.forEachIndexed { i, pt -> canvas.drawCircle(pt.x, pt.y, if (i in TIPS) 11f else 7f, if (i in TIPS) tip else joint) }
        val touchTip = when (gesture) {
            HandGesture.PINCH_INDEX -> 8; HandGesture.PINCH_MIDDLE -> 12
            HandGesture.PINCH_RING -> 16; HandGesture.PINCH_LITTLE -> 20; else -> -1
        }
        if (touchTip > 0) canvas.drawCircle((p[4].x + p[touchTip].x) / 2, (p[4].y + p[touchTip].y) / 2, 34f, pinch)
    }

    companion object {
        val TIPS = setOf(4, 8, 12, 16, 20)
        val BONES = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11, 11 to 12,
            9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20)
    }
}
