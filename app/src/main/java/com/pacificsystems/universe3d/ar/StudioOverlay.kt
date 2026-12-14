package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.view.View

/** Crisp 2D layer drawn over the camera: grid, selection box, axis gizmo, size label, drawing stroke, finger cursor. */
class StudioOverlay(context: Context) : View(context) {
    var grid: FloatArray? = null          // x1,y1,x2,y2,...
    var axisX: FloatArray? = null; var axisZ: FloatArray? = null
    var box: FloatArray? = null
    var gizmoC: PointF? = null; var gizmoEnds: Array<PointF?> = arrayOfNulls(3); var activeAxis = -1
    var label: String? = null; var labelAt: PointF? = null
    var stroke: List<PointF>? = null
    var finger: PointF? = null; var pinching = false

    private val gridP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 120, 220, 255); strokeWidth = 1.5f }
    private val axP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3f }
    private val boxP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(90, 230, 255); strokeWidth = 3f }
    private val boxGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 90, 230, 255); strokeWidth = 9f; maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL) }
    private val gz = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 6f; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 34f; isFakeBoldText = true; textAlign = Paint.Align.CENTER; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
    private val tag = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 4, 20, 34) }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 120, 230); strokeWidth = 8f; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val cur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(90, 230, 255); strokeWidth = 4f; style = Paint.Style.STROKE }
    private val axisColors = intArrayOf(Color.rgb(255, 70, 90), Color.rgb(110, 240, 90), Color.rgb(70, 140, 255))
    private val axisNames = arrayOf("X", "Y", "Z")

    override fun onDraw(c: Canvas) {
        grid?.let { c.drawLines(it, gridP) }
        axisX?.let { axP.color = Color.argb(170, 255, 70, 90); c.drawLines(it, axP) }
        axisZ?.let { axP.color = Color.argb(170, 70, 140, 255); c.drawLines(it, axP) }
        box?.let { c.drawLines(it, boxGlow); c.drawLines(it, boxP) }
        gizmoC?.let { o ->
            for (k in 0..2) gizmoEnds[k]?.let { e ->
                gz.color = axisColors[k]; gz.alpha = if (activeAxis == -1 || activeAxis == k) 255 else 90
                gz.strokeWidth = if (activeAxis == k) 10f else 6f
                c.drawLine(o.x, o.y, e.x, e.y, gz); c.drawCircle(e.x, e.y, 14f, gz)
                txt.textSize = 26f; c.drawText(axisNames[k], e.x, e.y - 20f, txt)
            }
        }
        val l = label; val at = labelAt
        if (l != null && at != null) {
            txt.textSize = 32f; val w = txt.measureText(l) / 2 + 18
            c.drawRoundRect(at.x - w, at.y - 44, at.x + w, at.y + 10, 16f, 16f, tag); c.drawText(l, at.x, at.y - 6, txt)
        }
        stroke?.let { s -> if (s.size > 1) { val p = Path(); p.moveTo(s[0].x, s[0].y); for (i in 1 until s.size) p.lineTo(s[i].x, s[i].y); c.drawPath(p, strokeP) } }
        finger?.let { f ->
            cur.style = if (pinching) Paint.Style.FILL else Paint.Style.STROKE
            cur.alpha = if (pinching) 200 else 255
            c.drawCircle(f.x, f.y, if (pinching) 16f else 22f, cur)
        }
    }
}
