package com.pacificsystems.universe3d.ar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.media.Image
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

enum class HandGesture { NONE, OPEN_PALM, FIST, PINCH_INDEX, PINCH_MIDDLE, PINCH_RING, PINCH_LITTLE, POINT, THUMBS_UP }

/**
 * On-device hand tracking (MediaPipe Hand Landmarker, free, no internet needed).
 * Runs on the same camera image ARCore uses. Gives 21 points per hand in SCREEN pixels.
 */
class HandTracker(context: Context, private val listener: (points: List<PointF>?, gesture: HandGesture) -> Unit) {

    private val executor = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private var landmarker: HandLandmarker? = null

    // image-normalized -> screen pixel affine map (set every frame by the AR view)
    @Volatile var origin = PointF(); @Volatile var axisX = PointF(); @Volatile var axisY = PointF()

    private var yBuf = ByteArray(0); private var uBuf = ByteArray(0); private var vBuf = ByteArray(0)
    private val bitmaps = arrayOfNulls<Bitmap>(2); private var bufIdx = 0; private var argb = IntArray(0)
    private var pendingMap = FloatArray(6)
    /** Camera image used for the last result, and its image-normalised -> screen map (ox, oy, ax, ay, bx, by). */
    @Volatile var handImage: Bitmap? = null
    @Volatile var handImageMap = FloatArray(6)
    /** Unfiltered hand points matching handImage (for the cutout). */
    @Volatile var rawHands: List<List<PointF>> = emptyList()

    // gesture smoothing
    private var candidate = HandGesture.NONE; private var candidateFrames = 0
    var gesture = HandGesture.NONE; private set
    private val filters = Array(21) { OneEuro2D() }
    private val filters2 = Array(21) { OneEuro2D() }
    /** The other hand (e.g. the pointing hand), or null. Screen pixels. */
    @Volatile var secondHand: List<PointF>? = null
    /** Main hand in 3D (metres, MediaPipe world space: x right, y down, z away). */
    @Volatile var mainWorld: List<FloatArray>? = null

    init {
        executor.execute {
            for (delegate in listOf(Delegate.GPU, Delegate.CPU)) try {
                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(delegate).build())
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(2)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setResultListener { result, _ -> onResult(result) }
                    .setErrorListener { e -> Log.e(TAG, "MediaPipe error", e); busy.set(false) }
                    .build()
                landmarker = HandLandmarker.createFromOptions(context, options)
                Log.i(TAG, "Hand tracker running on $delegate")
                break
            } catch (e: Exception) {
                Log.e(TAG, "Hand tracker could not start on $delegate", e)
            }
        }
    }

    val isReady get() = landmarker != null

    /** Call from the AR frame callback. Copies the camera image and returns at once. */
    fun submit(image: Image) {
        if (landmarker == null || !busy.compareAndSet(false, true)) { image.close(); return }
        pendingMap = floatArrayOf(origin.x, origin.y, axisX.x, axisX.y, axisY.x, axisY.y)
        val w = image.width; val h = image.height
        try {
            val y = image.planes[0]; val u = image.planes[1]; val v = image.planes[2]
            yBuf = copy(y.buffer, yBuf); uBuf = copy(u.buffer, uBuf); vBuf = copy(v.buffer, vBuf)
            val yStride = y.rowStride; val uvStride = u.rowStride; val uvPix = u.pixelStride
            image.close()
            executor.execute { convertAndDetect(w, h, yStride, uvStride, uvPix) }
        } catch (e: Exception) {
            image.close(); busy.set(false)
        }
    }

    private fun copy(b: java.nio.ByteBuffer, dst: ByteArray): ByteArray {
        val arr = if (dst.size >= b.remaining()) dst else ByteArray(b.remaining())
        b.get(arr, 0, b.remaining()); return arr
    }

    private fun convertAndDetect(w: Int, h: Int, yStride: Int, uvStride: Int, uvPix: Int) {
        try {
            if (argb.size != w * h) argb = IntArray(w * h)
            for (j in 0 until h) {
                val yRow = j * yStride; val uvRow = (j shr 1) * uvStride
                for (i in 0 until w) {
                    val yy = (yBuf[yRow + i].toInt() and 0xff) - 16
                    val uvi = uvRow + (i shr 1) * uvPix
                    val uu = (uBuf.getOrElse(uvi) { 128.toByte() }.toInt() and 0xff) - 128
                    val vv = (vBuf.getOrElse(uvi) { 128.toByte() }.toInt() and 0xff) - 128
                    val y1 = 1192 * (if (yy < 0) 0 else yy)
                    var r = (y1 + 1634 * vv) shr 10; var g = (y1 - 833 * vv - 400 * uu) shr 10; var b = (y1 + 2066 * uu) shr 10
                    r = r.coerceIn(0, 255); g = g.coerceIn(0, 255); b = b.coerceIn(0, 255)
                    argb[j * w + i] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            bufIdx = 1 - bufIdx
            val bmp = bitmaps[bufIdx]?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmaps[bufIdx] = it }
            bmp.setPixels(argb, 0, w, 0, 0, w, h)
            pendingBmp = bmp; pendingMapUsed = pendingMap.copyOf()
            landmarker?.detectAsync(BitmapImageBuilder(bmp).build(), SystemClock.uptimeMillis())
        } catch (e: Exception) {
            Log.e(TAG, "detect failed", e); busy.set(false)
        }
    }

    @Volatile private var pendingBmp: Bitmap? = null; private var pendingMapUsed = FloatArray(6)

    private fun onResult(result: HandLandmarkerResult) {
        busy.set(false)
        handImage = pendingBmp; handImageMap = pendingMapUsed
        val all = result.landmarks().filter { it.size >= 21 }
        if (all.isEmpty()) {
            filters.forEach { it.reset() }; filters2.forEach { it.reset() }; secondHand = null; rawHands = emptyList()
            setGesture(HandGesture.NONE); listener(null, gesture); return
        }
        val now = SystemClock.uptimeMillis() / 1000f
        fun toScreen(hand: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>, f: Array<OneEuro2D>) =
            hand.mapIndexed { i, lm ->
                val x = origin.x + lm.x() * axisX.x + lm.y() * axisY.x
                val y = origin.y + lm.x() * axisX.y + lm.y() * axisY.y
                f[i].filter(x, y, now, predict = 0.06f)    // look ~60 ms ahead to hide tracking delay
            }
        // main hand = the bigger one on screen (closest to the camera)
        val order = all.indices.sortedByDescending { i -> val h = all[i]; hypot(h[0].x() - h[9].x(), h[0].y() - h[9].y()) }
        val sorted = order.map { all[it] }
        val pts = toScreen(sorted[0], filters)
        val m = handImageMap
        rawHands = sorted.map { h -> h.map { lm -> PointF(m[0] + lm.x() * m[2] + lm.y() * m[4], m[1] + lm.x() * m[3] + lm.y() * m[5]) } }
        mainWorld = result.worldLandmarks().getOrNull(order[0])?.map { floatArrayOf(it.x(), it.y(), it.z()) }
        secondHand = if (sorted.size > 1) toScreen(sorted[1], filters2) else { filters2.forEach { it.reset() }; null }
        setGesture(classify(pts))
        listener(pts, gesture)
    }

    private fun setGesture(g: HandGesture) {
        if (g == candidate) candidateFrames++ else { candidate = g; candidateFrames = 1 }
        if (candidateFrames >= 3) gesture = g
    }

    fun close() { executor.execute { landmarker?.close(); landmarker = null }; executor.shutdown() }

    companion object {
        private const val TAG = "3DU-Hands"

        /** MediaPipe order: 0 wrist, 1-4 thumb, 5-8 index, 9-12 middle, 13-16 ring, 17-20 little. */
        fun classify(p: List<PointF>): HandGesture {
            fun d(a: Int, b: Int) = hypot(p[a].x - p[b].x, p[a].y - p[b].y)
            val palm = d(0, 9).coerceAtLeast(1f)
            val tips = intArrayOf(8, 12, 16, 20)
            val best = tips.minBy { d(4, it) }
            if (d(4, best) / palm < 0.28f) return when (best) {
                8 -> HandGesture.PINCH_INDEX; 12 -> HandGesture.PINCH_MIDDLE
                16 -> HandGesture.PINCH_RING; else -> HandGesture.PINCH_LITTLE
            }
            val pairs = arrayOf(8 to 6, 12 to 10, 16 to 14, 20 to 18)
            val ext = pairs.map { (tip, pip) -> d(tip, 0) > d(pip, 0) * 1.15f }
            val extended = ext.count { it }
            val thumbOut = d(4, 5) / palm > 0.75f && d(4, 17) / palm > 1.1f
            return when {
                extended == 4 -> HandGesture.OPEN_PALM
                extended == 1 && ext[0] -> HandGesture.POINT
                extended == 0 && thumbOut -> HandGesture.THUMBS_UP
                extended == 0 -> HandGesture.FIST
                else -> HandGesture.NONE
            }
        }
    }
}

/** One Euro filter for a 2D point: steady when still, quick when moving. */
class OneEuro2D(private val minCutoff: Float = 1.7f, private val beta: Float = 0.01f, private val dCutoff: Float = 1f) {
    private var x = 0f; private var y = 0f; private var dx = 0f; private var dy = 0f; private var t = -1f
    fun reset() { t = -1f }
    fun filter(nx: Float, ny: Float, now: Float, predict: Float = 0f): PointF {
        if (t < 0f) { x = nx; y = ny; dx = 0f; dy = 0f; t = now; return PointF(nx, ny) }
        val dt = (now - t).coerceAtLeast(1e-3f); t = now
        val ad = alpha(dCutoff, dt)
        dx += ad * ((nx - x) / dt - dx); dy += ad * ((ny - y) / dt - dy)
        val a = alpha(minCutoff + beta * hypot(dx, dy), dt)
        x += a * (nx - x); y += a * (ny - y)
        return PointF(x + dx * predict, y + dy * predict)
    }
    private fun alpha(cutoff: Float, dt: Float): Float { val tau = 1f / (2f * Math.PI.toFloat() * cutoff); return 1f / (1f + tau / dt) }
}
