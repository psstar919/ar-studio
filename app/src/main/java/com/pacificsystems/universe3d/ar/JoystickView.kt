package com.pacificsystems.universe3d.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/** Racing controls: left stick = steer + throttle, right button = boost. */
class JoystickView(context: Context) : View(context) {
    var steer = 0f; var throttle = 0f; var boost = false
    private var cx = 0f; private var cy = 0f; private var active = -1; private var boostId = -1
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(80, 225, 255) }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 80, 225, 255); maskFilter = BlurMaskFilter(20f, BlurMaskFilter.Blur.NORMAL) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    private fun r() = width * 0.15f
    private fun baseX() = width * 0.22f
    private fun baseY() = height * 0.82f
    private fun bx() = width * 0.80f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex; val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val px = e.getX(i); val py = e.getY(i)
                if (hypot(px - baseX(), py - baseY()) < r() * 1.6f) active = id
                else if (hypot(px - bx(), py - baseY()) < r()) { boostId = id; boost = true }
                else return active >= 0 || boostId >= 0
            }
            MotionEvent.ACTION_MOVE -> {
                val k = e.findPointerIndex(active)
                if (k >= 0) { val dx = (e.getX(k) - baseX()) / r(); val dy = (e.getY(k) - baseY()) / r()
                    val l = hypot(dx, dy).coerceAtLeast(1f); steer = dx / l; throttle = -dy / l }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (id == active) { active = -1; steer = 0f; throttle = 0f }
                if (id == boostId) { boostId = -1; boost = false }
            }
        }
        invalidate(); return true
    }

    override fun onDraw(c: Canvas) {
        c.drawCircle(baseX(), baseY(), r(), ring)
        c.drawCircle(baseX() + steer * r(), baseY() - throttle * r(), r() * 0.4f, glow)
        c.drawCircle(bx(), baseY(), r() * 0.8f, if (boost) glow else ring)
        text.textSize = r() * 0.3f; c.drawText("BOOST", bx(), baseY() + text.textSize * 0.35f, text)
    }
}
