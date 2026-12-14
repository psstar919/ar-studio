package com.pacificsystems.universe3d.ar

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.media.MediaPlayer
import android.opengl.Matrix
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.DepthPoint
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import com.google.android.filament.Stream
import io.github.sceneview.material.setExternalTexture
import io.github.sceneview.math.Size
import io.github.sceneview.node.PlaneNode
import io.github.sceneview.node.ViewNode2
import io.github.sceneview.node.ImageNode
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.webkit.WebView
import android.os.SystemClock
import io.github.sceneview.texture.VideoTexture
import kotlin.math.hypot

/**
 * 3D Universe AR – v0.1
 * Camera opens straight into the AR world. Place content with touch or hand, it stays locked to the
 * real world, real hands show in front of virtual things (depth occlusion), real room lighting,
 * sci-fi palm menu with finger gestures.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var sceneView: ARSceneView
    private lateinit var handOverlay: HandOverlayView
    private lateinit var palmPhone: PalmPhoneView
    private lateinit var phoneButton: TextView
    private lateinit var toolbar: android.widget.LinearLayout
    private lateinit var webHost: FrameLayout
    private lateinit var keyboard: HoloKeyboardView
    private var kbTarget: WebView? = null
    private var phoneMode = false
    private lateinit var menu: RadialMenuView
    private lateinit var status: TextView
    private var hands: HandTracker? = null

    private class Placed(val anchorNode: AnchorNode, val content: Node, val item: CatalogItem, val player: MediaPlayer? = null,
                         val web: WebView? = null, val webW: Int = 0, val webH: Int = 0,
                         val shot: Bitmap? = null, val videoView: android.view.TextureView? = null) {
        var floating = web != null          // floating windows keep turning to face you; pinned ones stay
    }
    private val placed = mutableListOf<Placed>()
    private var selected: Placed? = null

    private var nextItem: CatalogItem = Catalog.jewellery[0]
    private var lastFrame: Frame? = null
    private var pendingCenterPlace = false
    private var gridVisible = false

    // hand grab state
    private var grabbing: Placed? = null
    private var lastGrabHit: HitResult? = null
    private var prevGesture = HandGesture.NONE

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) setup() else { Toast.makeText(this, "Camera permission is needed for AR", Toast.LENGTH_LONG).show(); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        try { WebView.enableSlowWholeDocumentDraw() } catch (_: Throwable) {}
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) setup()
        else permission.launch(Manifest.permission.CAMERA)
    }

    private fun setup() {
        try { setupInner() } catch (e: Throwable) {
            Log.e(TAG, "setup failed", e)
            try { java.io.File(filesDir, "last_crash.txt").writeText("start-up\n" + Log.getStackTraceString(e)) } catch (_: Exception) {}
            val tv = TextView(this).apply { setTextColor(Color.WHITE); setPadding(40, 120, 40, 40); textSize = 13f
                text = "3D Universe could not start. Please send this to Claude:\n\n" + Log.getStackTraceString(e).take(2500) }
            setContentView(android.widget.ScrollView(this).apply { addView(tv) })
        }
    }

    private fun setupInner() {
        val root = FrameLayout(this)
        webHost = FrameLayout(this)
        root.addView(webHost, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sceneView = ARSceneView(this, viewNodeWindowManager = ViewNode2.WindowManager(this))
        root.addView(sceneView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        handOverlay = HandOverlayView(this)
        root.addView(handOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        palmPhone = PalmPhoneView(this, onOpenWeb = { app -> openWindow(app); setPalm(false) }, windowCount = { placed.count { it.web != null } }).apply { visibility = View.GONE }
        root.addView(palmPhone, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        status = TextView(this).apply {
            setTextColor(Color.rgb(120, 230, 255)); textSize = 15f; gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 0f, Color.BLACK); setPadding(24, 90, 24, 24)
        }
        root.addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val touchLayer = View(this)
        touchLayer.setOnTouchListener { _, e -> onTouchLayer(e) }
        root.addView(touchLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        menu = RadialMenuView(this, ::onMenu)
        root.addView(menu, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        phoneButton = TextView(this).apply {
            text = "📱"; textSize = 30f; gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(200, 20, 140, 180)); setPadding(30, 20, 30, 20)
            setOnClickListener { togglePhoneMode() }
        }
        root.addView(phoneButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(30, 0, 0, 260) })
        toolbar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setBackgroundColor(Color.argb(150, 0, 20, 30)); setPadding(12, 8, 12, 8)
            fun btn(t: String, a: () -> Unit) = TextView(this@MainActivity).apply {
                text = t; textSize = 24f; setTextColor(Color.rgb(120, 230, 255)); setPadding(34, 14, 34, 14)
                setOnClickListener { a() }
                setOnTouchListener(RepeatTouch(a))
            }.also { addView(it) }
            btn("⟲") { rotateSelected(15f) }; btn("⟳") { rotateSelected(-15f) }
            btn("－") { scaleSelected(0.92f) }; btn("＋") { scaleSelected(1.08f) }
            btn("🗑") { removeSelected() }
            visibility = View.GONE
        }
        root.addView(toolbar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(0, 0, 0, 40) })
        setContentView(root)

        keyboard = HoloKeyboardView(this) { k -> onKeyboardKey(k) }.apply { fanDeg = 62f; layout(0, 0, KB_W, KB_H) }
        val kbButton = TextView(this).apply {
            text = "⌨"; textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.rgb(140, 235, 255))
            setBackgroundColor(Color.argb(150, 0, 25, 35)); setPadding(30, 14, 30, 14)
            setOnClickListener { toggleKeyboard() }
        }
        root.addView(kbButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(30, 0, 0, 420) })

        val intro = IntroView(this) { }
        root.addView(intro, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        intro.postDelayed({ root.removeView(intro); showGestureHelp(root) }, 3300)

        configureAr()
        hands = HandTracker(this) { pts, gesture -> runOnUiThread { try { onHand(pts, gesture) } catch (e: Exception) { Log.e(TAG, "hand", e) } } }
    }

    // ---------------------------------------------------------------- AR setup

    private fun configureAr() = with(sceneView) {
        planeRenderer.isEnabled = true
        planeRenderer.isVisible = false
        configureSession { session, config ->
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR   // real room light + reflections
            config.focusMode = Config.FocusMode.AUTO
            config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            config.instantPlacementMode = Config.InstantPlacementMode.DISABLED
            config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC))
                Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED                // hand in front of objects
        }

        onSessionUpdated = { _, frame -> try { onFrame(frame) } catch (e: Exception) { Log.e(TAG, "frame", e) } }

    }

    private var occlusionOn = false
    private fun onFrame(frame: Frame) {
        lastFrame = frame
        sceneView.cameraStream?.let { cs -> if (cs.isDepthOcclusionEnabled != occlusionOn) cs.isDepthOcclusionEnabled = occlusionOn }
        faceWindowsToCamera(frame)
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        status.text = when {
            !tracking -> "Move the phone slowly to scan the room"
            nextItem.onWall -> "Tap a WALL to pin the video   •   ✋ for menu"
            else -> "Tap a surface to place ${nextItem.label}   •   ✋ for menu"
        }
        if (pendingCenterPlace && tracking) {
            pendingCenterPlace = false
            val h = hitPlane(frame, sceneView.width / 2f, sceneView.height / 2f)
            if (h != null || nextItem.onWall) place(h)
        }

        // feed the hand tracker the same camera image ARCore uses
        hands?.let { h ->
            if (!h.isReady) return@let
            updateImageToScreenMap(frame, h)
            try { h.submit(frame.acquireCameraImage()) } catch (_: NotYetAvailableException) { } catch (e: Exception) { }
        }
    }

    private fun updateImageToScreenMap(frame: Frame, h: HandTracker) {
        val inPts = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        val out = FloatArray(6)
        frame.transformCoordinates2d(Coordinates2d.IMAGE_NORMALIZED, inPts, Coordinates2d.VIEW, out)
        h.origin = PointF(out[0], out[1])
        h.axisX = PointF(out[2] - out[0], out[3] - out[1])
        h.axisY = PointF(out[4] - out[0], out[5] - out[1])
    }

    /** Surface normal of a hit (pose Y axis). */
    private fun normalOf(hit: HitResult): FloatArray = hit.hitPose.yAxis

    private fun isWallHit(hit: HitResult) = kotlin.math.abs(normalOf(hit)[1]) < 0.5f
    private fun isFloorHit(hit: HitResult) = normalOf(hit)[1] > 0.7f

    /**
     * Finds a real surface under the screen point. Uses detected planes first, then depth hits,
     * which also work on plain white walls that have no texture for plane detection.
     */
    private fun hitSurface(frame: Frame, x: Float, y: Float, wall: Boolean): HitResult? {
        val hits = frame.hitTest(x, y)
        val ok = { h: HitResult -> if (wall) isWallHit(h) else isFloorHit(h) }
        hits.firstOrNull { h -> val t = h.trackable
            t is Plane && t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(h.hitPose) && ok(h) }?.let { return it }
        hits.firstOrNull { h -> val t = h.trackable
            (t is DepthPoint || (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL)) && ok(h) }?.let { return it }
        // a plane hit just outside its polygon edge is still fine (walls are often only partly detected)
        return hits.firstOrNull { h -> val t = h.trackable
            t is Plane && t.trackingState == TrackingState.TRACKING && ok(h) }
    }

    private fun hitPlane(frame: Frame, x: Float, y: Float): HitResult? = hitSurface(frame, x, y, nextItem.onWall)

    /** Pose whose Z axis = wall normal and Y axis = world up, so screens stand upright. */
    private fun uprightPose(position: FloatArray, normalIn: FloatArray): Pose {
        var nx = normalIn[0]; var nz = normalIn[2]
        val len = kotlin.math.sqrt(nx * nx + nz * nz).coerceAtLeast(1e-4f); nx /= len; nz /= len
        // basis: X = up x Z, Y = up, Z = n (horizontal)
        val zx = nx; val zy = 0f; val zz = nz
        val xx = zz; val xy = 0f; val xz = -zx     // (0,1,0) x (zx,0,zz) = (zz, 0, -zx)
        val q = quatFromBasis(xx, xy, xz, 0f, 1f, 0f, zx, zy, zz)
        return Pose(position, q)
    }

    // ---- tiny quaternion math (x, y, z, w)
    private fun qMul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2])
    private fun qInv(q: FloatArray) = floatArrayOf(-q[0], -q[1], -q[2], q[3])
    private fun qSlerp(a: FloatArray, bIn: FloatArray, t: Float): FloatArray {
        var b = bIn; var d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
        if (d < 0) { b = floatArrayOf(-b[0], -b[1], -b[2], -b[3]); d = -d }
        val r = FloatArray(4) { a[it] + (b[it] - a[it]) * t }      // nlerp: smooth and stable
        val l = kotlin.math.sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2] + r[3] * r[3])
        return FloatArray(4) { r[it] / l }
    }

    /** Hand orientation in WORLD space from MediaPipe 3D landmarks + camera pose. */
    private fun handWorldQuat(w: List<FloatArray>, cam: Pose): FloatArray? {
        fun v(i: Int) = floatArrayOf(w[i][0], -w[i][1], -w[i][2])        // MediaPipe -> camera axes
        val p0 = v(0); val p5 = v(5); val p9 = v(9); val p17 = v(17)
        var y = floatArrayOf(p9[0] - p0[0], p9[1] - p0[1], p9[2] - p0[2])
        val yl = kotlin.math.sqrt(y[0] * y[0] + y[1] * y[1] + y[2] * y[2]); if (yl < 1e-5f) return null
        y = floatArrayOf(y[0] / yl, y[1] / yl, y[2] / yl)
        var x = floatArrayOf(p17[0] - p5[0], p17[1] - p5[1], p17[2] - p5[2])
        val d = x[0] * y[0] + x[1] * y[1] + x[2] * y[2]
        x = floatArrayOf(x[0] - y[0] * d, x[1] - y[1] * d, x[2] - y[2] * d)
        val xl = kotlin.math.sqrt(x[0] * x[0] + x[1] * x[1] + x[2] * x[2]); if (xl < 1e-5f) return null
        x = floatArrayOf(x[0] / xl, x[1] / xl, x[2] / xl)
        val z = floatArrayOf(x[1] * y[2] - x[2] * y[1], x[2] * y[0] - x[0] * y[2], x[0] * y[1] - x[1] * y[0])
        val handCam = quatFromBasis(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2])
        return qMul(cam.rotationQuaternion, handCam)
    }

    private fun quatFromBasis(m00: Float, m10: Float, m20: Float, m01: Float, m11: Float, m21: Float, m02: Float, m12: Float, m22: Float): FloatArray {
        // columns are the basis vectors X, Y, Z
        val tr = m00 + m11 + m22
        return if (tr > 0) { val s = kotlin.math.sqrt(tr + 1f) * 2f
            floatArrayOf((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s)
        } else if (m00 > m11 && m00 > m22) { val s = kotlin.math.sqrt(1f + m00 - m11 - m22) * 2f
            floatArrayOf(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s)
        } else if (m11 > m22) { val s = kotlin.math.sqrt(1f + m11 - m00 - m22) * 2f
            floatArrayOf((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s)
        } else { val s = kotlin.math.sqrt(1f + m22 - m00 - m11) * 2f
            floatArrayOf((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s) }
    }

    /** No wall found: float the screen upright 1.5 m in front of the camera, facing the user. */
    private fun floatingScreenPose(frame: Frame, dist: Float = 1.5f): Pose {
        val cam = frame.camera.pose
        val f = cam.zAxis   // camera looks along -Z
        val pos = floatArrayOf(cam.tx() - f[0] * dist, cam.ty() - f[1] * dist, cam.tz() - f[2] * dist)
        return uprightPose(pos, floatArrayOf(f[0], 0f, f[2]))
    }

    // ---------------------------------------------------------------- touch

    private fun onTap(e: MotionEvent, node: Node?) {
        if (menu.isOpen) return
        // tapped existing content -> select
        val hitPlaced = node?.let { n -> placed.firstOrNull { p -> isInside(n, p.anchorNode) } } ?: pickNearest(e.x, e.y)
        if (hitPlaced != null) { select(hitPlaced); return }
        val frame = lastFrame ?: return
        if (frame.camera.trackingState != TrackingState.TRACKING) return
        val h = hitPlane(frame, e.x, e.y)
        if (h != null || nextItem.onWall) place(h)
    }

    private fun isInside(n: Node, root: Node): Boolean {
        var cur: Node? = n
        while (cur != null) { if (cur == root) return true; cur = cur.parent }
        return false
    }

    // ---------------------------------------------------------------- placing

    private fun place(hit: HitResult?) {
        val frame = lastFrame ?: return
        val session = sceneView.session ?: return
        val anchor: Anchor = when {
            nextItem.onWall && hit != null && isWallHit(hit) ->
                session.createAnchor(uprightPose(hit.hitPose.translation, normalOf(hit)))
            nextItem.onWall -> { toast("No wall found here, placing the screen in front of you"); session.createAnchor(floatingScreenPose(frame)) }
            hit != null && isFloorHit(hit) -> session.createAnchor(Pose.makeTranslation(hit.hitPose.tx(), hit.hitPose.ty(), hit.hitPose.tz()))
            else -> { toast("Point at a table or floor"); return }
        }
        val anchorNode = AnchorNode(sceneView.engine, anchor).apply {
            visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED)   // no blinking out
            isEditable = false; isPositionEditable = false
        }
        sceneView.addChildNode(anchorNode)

        val p = if (nextItem.id == Catalog.VIDEO) makeVideo(anchorNode) else makeModel(anchorNode, nextItem)
        p?.let { placed += it; select(it) }
        if (gridVisible) { gridVisible = false; sceneView.planeRenderer.isVisible = false }
    }

    private fun makeModel(anchorNode: AnchorNode, item: CatalogItem): Placed? {
        val instance = sceneView.modelLoader.createModelInstance(assetFileLocation = "models/${item.id}.glb")
        val model = ModelNode(modelInstance = instance, scaleToUnits = null).apply {
            scale = Scale(item.displayScale)
            isEditable = false                      // own touch + hand control below
        }
        // face the viewer
        lastFrame?.camera?.pose?.let { cam ->
            val a = anchorNode.anchor.pose
            val yaw = Math.toDegrees(kotlin.math.atan2((cam.tx() - a.tx()).toDouble(), (cam.tz() - a.tz()).toDouble())).toFloat()
            model.worldRotation = Rotation(0f, yaw, 0f)
        }
        anchorNode.addChildNode(model)
        return Placed(anchorNode, model, item)
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private fun makeVideo(anchorNode: AnchorNode): Placed? = try {
        val w = 960; val h = 540
        val tv = android.view.TextureView(this).apply { layoutParams = FrameLayout.LayoutParams(w, h) }
        webHost.addView(tv)
        val player = MediaPlayer().apply {
            val afd = assets.openFd("video/demo.mp4")
            setDataSource(afd.fileDescriptor, afd.startOffset, afd.length); afd.close()
            isLooping = true
            setOnPreparedListener { it.start() }
            setOnErrorListener { _, what, extra -> Log.w(TAG, "video error $what/$extra"); runOnUiThread { toast("Video error $what") }; true }
        }
        tv.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, a: Int, b: Int) {
                player.setSurface(android.view.Surface(st)); player.prepareAsync()
            }
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, a: Int, b: Int) {}
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
        val shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        // Anchor Z = wall normal, Y = up. 3 cm off the wall.
        val video = ImageNode(
            materialLoader = sceneView.materialLoader, bitmap = shot,
            size = Size(0.8f, 0.45f), center = Position(z = 0.03f),
            normal = io.github.sceneview.math.Direction(z = 1f)
        ).apply { isEditable = false }
        anchorNode.addChildNode(video)
        val p = Placed(anchorNode, video, Catalog.screens[0], player, shot = shot, videoView = tv)
        startWindowRefresh()
        p
    } catch (e: Exception) {
        Log.e(TAG, "video failed", e); toast("Video could not start: ${e.message}"); null
    }

    // ---------------------------------------------------------------- AR app windows

    private var lastWindowOpen = 0L
    private val windowItem = CatalogItem("window", "Window", "▣", 1f, onWall = true)
    private val pxPerMeter = 1500f

    /** Opens a web app as a live window floating 1.2 m in front of you. Grab it to move it to a wall. */
    private fun openWindow(app: WebApp) {
        val frame = lastFrame ?: return
        val session = sceneView.session ?: return
        val wm = sceneView.viewNodeWindowManager ?: return
        if (placed.count { it.web != null } >= 12) { toast("Max 12 windows open: close one first"); return }
        if (SystemClock.uptimeMillis() - lastWindowOpen < 2500) return            // no accidental double opens
        placed.firstOrNull { it.web != null && it.web.tag == app.name }?.let { select(it); toast("${app.name} is already open"); return }
        lastWindowOpen = SystemClock.uptimeMillis()
        val w = 1080; val h = 1350
        val web = WebApps.webView(this, app) { wv, editable -> if (editable) { kbTarget = wv; openKeyboard() } }.apply { layoutParams = FrameLayout.LayoutParams(w, h); tag = app.name }
        // windows open 1.6 m away, spread left / right / up around you so they never stack
        val n = placed.count { p -> p.web != null }
        val slots = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(-0.6f, 0f), floatArrayOf(0.6f, 0f), floatArrayOf(0f, 0.45f),
            floatArrayOf(-0.6f, 0.45f), floatArrayOf(0.6f, 0.45f), floatArrayOf(-1.2f, 0f), floatArrayOf(1.2f, 0f))
        val sl = slots[n % slots.size]
        val anchor = session.createAnchor(floatingScreenPose(frame, 1.6f).compose(Pose.makeTranslation(sl[0], sl[1] + 0.15f, 0f)))
        val anchorNode = AnchorNode(sceneView.engine, anchor).apply {
            visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED)
            isEditable = false; isPositionEditable = false
        }
        sceneView.addChildNode(anchorNode)
        webHost.addView(web)
        // the page is copied into a texture ~12 times a second (see refreshWindows)
        val shot = Bitmap.createBitmap(w * 2 / 3, h * 2 / 3, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val node = ImageNode(
            materialLoader = sceneView.materialLoader, bitmap = shot,
            size = Size(w / pxPerMeter, h / pxPerMeter),
            center = Position(z = 0.03f),
            normal = io.github.sceneview.math.Direction(z = 1f)
        ).apply { isEditable = false; scale = Scale(0.5f) }
        startWindowRefresh()
        anchorNode.addChildNode(node)
        val p = Placed(anchorNode, node, windowItem, web = web, webW = w, webH = h, shot = shot)
        placed += p; select(p)
        toast("${app.name} opened. Touch to use it, hold 0.6 s to move it, 2 fingers to resize")
    }

    /** Floating windows slowly turn to face you, so you never see them from behind (mirrored). */
    private fun faceWindowsToCamera(frame: Frame) {
        val cam = frame.camera.pose
        for (p in placed) {
            if (!p.floating || p === grabbing) continue
            val wp = p.content.worldPosition
            val n = floatArrayOf(cam.tx() - wp.x, 0f, cam.tz() - wp.z)
            if (n[0] * n[0] + n[2] * n[2] < 1e-4f) continue
            val q = uprightPose(floatArrayOf(wp.x, wp.y, wp.z), n).rotationQuaternion
            val cur = p.content.worldQuaternion
            val sm = qSlerp(floatArrayOf(cur.x, cur.y, cur.z, cur.w), q, 0.15f)
            p.content.worldQuaternion = dev.romainguy.kotlin.math.Quaternion(sm[0], sm[1], sm[2], sm[3])
        }
    }

    private var refreshing = false
    private val diag = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 220, 255); textSize = 28f }
    private fun startWindowRefresh() {
        if (refreshing) return
        refreshing = true
        mainHandler.post(object : Runnable {
            override fun run() {
                updateInvVP()
                val vids = placed.filter { it.videoView != null && it.shot != null }
                for (v in vids) try {
                    val bmp = v.shot!!
                    v.videoView!!.getBitmap(bmp)
                    cutHands(Canvas(bmp), v.content, 0.8f, 0.45f, bmp.width, bmp.height)
                    (v.content as ImageNode).bitmap = bmp
                } catch (e: Exception) { Log.w(TAG, "video copy", e) }
                val wins = placed.filter { it.web != null && it.shot != null }
                for (p in wins) try {
                    val bmp = p.shot!!; val web = p.web!!
                    if (web.width == 0) { web.measure(View.MeasureSpec.makeMeasureSpec(p.webW, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(p.webH, View.MeasureSpec.EXACTLY)); web.layout(0, 0, p.webW, p.webH) }
                    val c = Canvas(bmp)
                    c.drawColor(Color.WHITE, android.graphics.PorterDuff.Mode.SRC)
                    c.save(); c.scale(bmp.width.toFloat() / p.webW, bmp.height.toFloat() / p.webH); web.draw(c); c.restore()
                    if (web.progress < 100) c.drawText("Loading ${web.progress}%  ${web.width}x${web.height}", 16f, bmp.height - 16f, diag)
                    cutHands(c, p.content, p.webW / pxPerMeter, p.webH / pxPerMeter, bmp.width, bmp.height)
                    (p.content as ImageNode).bitmap = bmp
                } catch (e: Exception) { Log.w(TAG, "window refresh", e) }
                // keyboard panel
                val kn = kbNode; val kb = kbBitmap
                if (kn != null && kb != null) {
                    if (!keyboard.isOpen) closeKeyboard()
                    else {
                        val t = ((SystemClock.uptimeMillis() - kbOpenedAt) / 450f).coerceIn(0f, 1f)
                        kn.scale = Scale(0.2f + 0.8f * (1f - (1f - t) * (1f - t)))
                        if (keyboard.dirty || keyboard.animating) {
                            keyboard.dirty = false
                            kb.eraseColor(Color.TRANSPARENT)
                            keyboard.draw(Canvas(kb))
                            kn.bitmap = kb
                        }
                    }
                }
                if (wins.isEmpty() && vids.isEmpty() && kbNode == null) { refreshing = false; return }
                mainHandler.postDelayed(this, 45)
            }
        })
    }

    // ---- projection helpers -------------------------------------------------
    private var invVP = FloatArray(16); private var invOk = false
    private fun updateInvVP() {
        val frame = lastFrame ?: run { invOk = false; return }
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16)
        frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        invOk = Matrix.invertM(invVP, 0, vp, 0)
    }

    /** Screen point -> (u, v) on a flat panel node (0..1 inside), or null if the ray misses its plane. */
    private fun panelUV(node: Node, wM: Float, hM: Float, x: Float, y: Float, zOff: Float = 0.03f): FloatArray? {
        if (!invOk) return null
        val nx = 2f * x / sceneView.width - 1f; val ny = 1f - 2f * y / sceneView.height
        fun un(z: Float): FloatArray { val o = FloatArray(4); Matrix.multiplyMV(o, 0, invVP, 0, floatArrayOf(nx, ny, z, 1f), 0); return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3]) }
        val a = un(-1f); val b = un(1f)
        val dir = floatArrayOf(b[0] - a[0], b[1] - a[1], b[2] - a[2])
        val q = node.worldQuaternion
        val qp = Pose(floatArrayOf(0f, 0f, 0f), floatArrayOf(q.x, q.y, q.z, q.w))
        val n = qp.zAxis; val ax = qp.xAxis; val ay = qp.yAxis
        val c0 = node.worldPosition
        val c = floatArrayOf(c0.x + n[0] * zOff, c0.y + n[1] * zOff, c0.z + n[2] * zOff)
        val denom = dir[0] * n[0] + dir[1] * n[1] + dir[2] * n[2]
        if (kotlin.math.abs(denom) < 1e-6f) return null
        val t = ((c[0] - a[0]) * n[0] + (c[1] - a[1]) * n[1] + (c[2] - a[2]) * n[2]) / denom
        if (t <= 0f) return null
        val hx = a[0] + dir[0] * t - c[0]; val hy = a[1] + dir[1] * t - c[1]; val hz = a[2] + dir[2] * t - c[2]
        val s = node.scale.x
        val lx = (hx * ax[0] + hy * ax[1] + hz * ax[2]) / (wM * s); val ly = (hx * ay[0] + hy * ay[1] + hz * ay[2]) / (hM * s)
        return floatArrayOf(lx + 0.5f, 0.5f - ly, t)
    }

    // ---- 3D holographic keyboard ----------------------------------------------
    private var kbNode: ImageNode? = null
    private var kbAnchor: AnchorNode? = null
    private var kbBitmap: Bitmap? = null
    private var kbOpenedAt = 0L
    private val kbWm = 0.62f
    private val kbHm get() = kbWm * KB_H / KB_W

    private fun openKeyboard() {
        if (kbNode != null) { keyboard.open(); return }
        val frame = lastFrame ?: return; val session = sceneView.session ?: return
        val cam = frame.camera.pose
        val f = cam.zAxis
        // 45 cm in front, 15 cm below your eyes, tilted back towards you like a desk keyboard
        val pos = floatArrayOf(cam.tx() - f[0] * 0.45f, cam.ty() - f[1] * 0.45f - 0.15f, cam.tz() - f[2] * 0.45f)
        val face = uprightPose(pos, floatArrayOf(f[0], 0f, f[2]))
        val tilt = Pose.makeRotation(floatArrayOf(-kotlin.math.sin(Math.toRadians(17.5)).toFloat(), 0f, 0f, kotlin.math.cos(Math.toRadians(17.5)).toFloat()))
        val anchor = try { session.createAnchor(face.compose(tilt)) } catch (e: Exception) { return }
        val an = AnchorNode(sceneView.engine, anchor).apply { visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED); isEditable = false; isPositionEditable = false }
        sceneView.addChildNode(an)
        val bmp = Bitmap.createBitmap(KB_W, KB_H, Bitmap.Config.ARGB_8888)
        val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = bmp, size = Size(kbWm, kbHm),
            center = Position(), normal = io.github.sceneview.math.Direction(z = 1f)).apply { isEditable = false; scale = Scale(0.2f) }
        an.addChildNode(node)
        kbNode = node; kbAnchor = an; kbBitmap = bmp; kbOpenedAt = SystemClock.uptimeMillis()
        keyboard.open()
        if (::toolbar.isInitialized) toolbar.visibility = View.GONE
        startWindowRefresh()
    }

    private fun closeKeyboard() {
        keyboard.close()
        kbAnchor?.let { sceneView.removeChildNode(it); try { it.anchor.detach() } catch (_: Exception) {}; it.destroy() }
        kbAnchor = null; kbNode = null; kbBitmap = null
    }

    private fun toggleKeyboard() = if (kbNode != null) closeKeyboard() else openKeyboard()

    /** Screen point -> keyboard pixel, or null if not on the keyboard. */
    private fun kbPixel(x: Float, y: Float): FloatArray? {
        val n = kbNode ?: return null
        val uv = panelUV(n, kbWm, kbHm, x, y, 0f) ?: return null
        if (uv[0] !in 0f..1f || uv[1] !in 0f..1f) return null
        return floatArrayOf(uv[0] * KB_W, uv[1] * KB_H)
    }

    // ---- real hand in front: cut a hand-shaped hole in screens so the live camera hand shows through
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private fun cutHands(c: Canvas, node: Node, wM: Float, hM: Float, bw: Int, bh: Int) {
        for (hand in handsOnScreen) {
            if (hand.size < 21) continue
            val px = FloatArray(42); var inside = false
            for (i in 0 until 21) {
                val uv = panelUV(node, wM, hM, hand[i].x, hand[i].y) ?: return
                px[i * 2] = uv[0] * bw; px[i * 2 + 1] = uv[1] * bh
                if (uv[0] in -0.3f..1.3f && uv[1] in -0.3f..1.3f) inside = true
            }
            if (!inside) continue
            val palm = hypot(px[0] - px[18], px[1] - px[19])
            holePaint.style = Paint.Style.STROKE; holePaint.strokeWidth = palm * 0.34f
            for ((a, b) in HandOverlayView.BONES) c.drawLine(px[a * 2], px[a * 2 + 1], px[b * 2], px[b * 2 + 1], holePaint)
            holePaint.style = Paint.Style.FILL
            val palmPath = android.graphics.Path().apply {
                moveTo(px[0], px[1]); for (i in intArrayOf(1, 5, 9, 13, 17)) lineTo(px[i * 2], px[i * 2 + 1]); close()
            }
            c.drawPath(palmPath, holePaint)
            // wrist / arm below the palm
            holePaint.style = Paint.Style.STROKE; holePaint.strokeWidth = palm * 0.8f
            c.drawLine(px[0], px[1], px[0] + (px[0] - px[18]) * 1.5f, px[1] + (px[1] - px[19]) * 1.5f, holePaint)
        }
    }

    /** Screen point -> (window, pixel x, pixel y) on that window's web page, nearest window first. */
    private fun hitWindow(x: Float, y: Float): Triple<Placed, Float, Float>? {
        val frame = lastFrame ?: return null
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16); val inv = FloatArray(16)
        frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        if (!Matrix.invertM(inv, 0, vp, 0)) return null
        val nx = 2f * x / sceneView.width - 1f; val ny = 1f - 2f * y / sceneView.height
        fun unproject(z: Float): FloatArray { val o = FloatArray(4); Matrix.multiplyMV(o, 0, inv, 0, floatArrayOf(nx, ny, z, 1f), 0); return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3]) }
        val a = unproject(-1f); val b = unproject(1f)
        val dir = floatArrayOf(b[0] - a[0], b[1] - a[1], b[2] - a[2])
        var best: Triple<Placed, Float, Float>? = null; var bestT = Float.MAX_VALUE
        for (p in placed) {
            val web = p.web ?: continue
            val q = p.content.worldQuaternion
            val qp = Pose(floatArrayOf(0f, 0f, 0f), floatArrayOf(q.x, q.y, q.z, q.w))
            val n = qp.zAxis; val ax = qp.xAxis; val ay = qp.yAxis
            val c0 = p.content.worldPosition
            val c = Position(c0.x + n[0] * 0.03f, c0.y + n[1] * 0.03f, c0.z + n[2] * 0.03f)
            val denom = dir[0] * n[0] + dir[1] * n[1] + dir[2] * n[2]
            if (kotlin.math.abs(denom) < 1e-6f) continue
            val t = ((c.x - a[0]) * n[0] + (c.y - a[1]) * n[1] + (c.z - a[2]) * n[2]) / denom
            if (t <= 0f || t >= bestT) continue
            val hx = a[0] + dir[0] * t - c.x; val hy = a[1] + dir[1] * t - c.y; val hz = a[2] + dir[2] * t - c.z
            val lx = hx * ax[0] + hy * ax[1] + hz * ax[2]; val ly = hx * ay[0] + hy * ay[1] + hz * ay[2]
            val s = p.content.scale.x
            val hw = p.webW / pxPerMeter * s / 2f; val hh = p.webH / pxPerMeter * s / 2f
            if (kotlin.math.abs(lx) <= hw && kotlin.math.abs(ly) <= hh) {
                bestT = t
                best = Triple(p, (lx / hw * 0.5f + 0.5f) * p.webW, (0.5f - ly / hh * 0.5f) * p.webH)
            }
        }
        return best
    }

    private fun sendToWeb(web: WebView, action: Int, px: Float, py: Float, downAt: Long) {
        val ev = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, px, py, 0)
        web.dispatchTouchEvent(ev); ev.recycle()
    }

    private fun select(p: Placed?) { selected = p; if (::toolbar.isInitialized) toolbar.visibility = if (p != null) View.VISIBLE else View.GONE }

    private fun removeSelected() {
        val p = selected ?: placed.lastOrNull() ?: return
        p.player?.release()
        p.web?.let { webHost.removeView(it); it.destroy() }
        p.videoView?.let { webHost.removeView(it) }
        sceneView.removeChildNode(p.anchorNode)
        p.anchorNode.anchor.detach()
        p.anchorNode.destroy()
        placed.remove(p); select(placed.lastOrNull())
    }

    private fun clearAll() {
        while (placed.isNotEmpty()) { selected = placed.last(); removeSelected() }
    }

    private fun scaleSelected(f: Float) { selected?.content?.let { it.scale = Scale((it.scale.x * f).coerceIn(0.2f, 30f)) } }

    private fun rotateSelected(deg: Float) {
        val c = selected?.content ?: return
        if (selected?.item?.onWall == true) return
        c.rotation = Rotation(c.rotation.x, c.rotation.y + deg, c.rotation.z)
    }

    // ---------------------------------------------------------------- screen projection (for hand picking)

    private fun screenOf(p: Placed): PointF? {
        val frame = lastFrame ?: return null
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16)
        frame.camera.getViewMatrix(view, 0)
        frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        val w = p.content.worldPosition
        val v = floatArrayOf(w.x, w.y, w.z, 1f); val o = FloatArray(4)
        Matrix.multiplyMV(o, 0, vp, 0, v, 0)
        if (o[3] <= 0f) return null
        return PointF((o[0] / o[3] * 0.5f + 0.5f) * sceneView.width, (1f - (o[1] / o[3] * 0.5f + 0.5f)) * sceneView.height)
    }

    private fun pickNearest(x: Float, y: Float, maxDist: Float = 140f): Placed? =
        placed.mapNotNull { p -> screenOf(p)?.let { s -> p to hypot(s.x - x, s.y - y) } }
            .filter { it.second < maxDist }.minByOrNull { it.second }?.first

    // ---------------------------------------------------------------- hands

    // ---- shared grab / move (used by hand pinch and by finger touch)

    private fun beginGrab(p: Placed) {
        grabbing = p; lastGrabHit = null; grabHandQ = null; grabObjQ = null; select(p)
        lastFrame?.camera?.pose?.let { c -> val w = p.content.worldPosition; grabDist = hypot(hypot(w.x - c.tx(), w.y - c.ty()), w.z - c.tz()).coerceIn(0.4f, 4f) }
    }

    /** Ray from the camera through a screen point: (ox, oy, oz, dx, dy, dz), direction normalised. */
    private fun screenRay(frame: Frame, x: Float, y: Float): FloatArray? {
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16); val inv = FloatArray(16)
        frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        if (!Matrix.invertM(inv, 0, vp, 0)) return null
        val nx = 2f * x / sceneView.width - 1f; val ny = 1f - 2f * y / sceneView.height
        fun un(z: Float): FloatArray { val o = FloatArray(4); Matrix.multiplyMV(o, 0, inv, 0, floatArrayOf(nx, ny, z, 1f), 0); return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3]) }
        val a = un(-1f); val b = un(1f)
        val d = floatArrayOf(b[0] - a[0], b[1] - a[1], b[2] - a[2]); val l = kotlin.math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
        return floatArrayOf(a[0], a[1], a[2], d[0] / l, d[1] / l, d[2] / l)
    }

    private var grabDist = 1.5f
    private fun moveGrab(x: Float, y: Float) {
        val g = grabbing ?: return
        val frame = lastFrame ?: return
        if (g.web != null) {
            // screens: follow your finger in the air at the same distance; snap to a wall when you point at one close by
            val wall = hitSurface(frame, x, y, true)
            val cam = frame.camera.pose
            if (wall != null && wall.distance < grabDist + 0.4f) {
                lastGrabHit = wall; val hp = wall.hitPose
                g.content.worldPosition = Position(hp.tx(), hp.ty(), hp.tz())
            } else {
                lastGrabHit = null
                val ray = screenRay(frame, x, y) ?: return
                val cur = g.content.worldPosition
                val tx = ray[0] + ray[3] * grabDist; val ty = ray[1] + ray[4] * grabDist; val tz = ray[2] + ray[5] * grabDist
                g.content.worldPosition = Position(cur.x + (tx - cur.x) * 0.35f, cur.y + (ty - cur.y) * 0.35f, cur.z + (tz - cur.z) * 0.35f)
            }
            return
        }
        hitSurface(frame, x, y, g.item.onWall)?.let { hit ->
            lastGrabHit = hit
            val hp = hit.hitPose
            // smooth follow so it glides instead of jumping
            val cur = g.content.worldPosition
            val k = 0.30f
            g.content.worldPosition = Position(cur.x + (hp.tx() - cur.x) * k, cur.y + (hp.ty() - cur.y) * k, cur.z + (hp.tz() - cur.z) * k)
        }
    }

    // ---- finger touch: 1 finger drags an object, 2 fingers resize + rotate the selected object

    private var touchDragging = false
    private var prevSpan = 0f
    private var prevAngle = 0f

    private var kbTouch = false
    private var resizing: Placed? = null; private var resizeCenter = PointF(); private var resizeD0 = 1f; private var resizeS0 = 1f
    private var webTouch: Placed? = null; private var webDownAt = 0L; private var longPress: Runnable? = null
    private var downX = 0f; private var downY = 0f; private var downTime = 0L; private var multi = false

    private fun onTouchLayer(e: MotionEvent): Boolean = try { touchLayerImpl(e) } catch (ex: Exception) { Log.e(TAG, "touch", ex); true }

    private fun touchLayerImpl(e: MotionEvent): Boolean {
        if (menu.isOpen) return false
        if (kbTouch) {
            val k = kbPixel(e.x, e.y)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (k != null) keyboard.hoverPx(k[0], k[1]) else keyboard.clearHover()
                MotionEvent.ACTION_UP -> { if (k != null) keyboard.pressAt(k[0], k[1]); keyboard.clearHover(); kbTouch = false }
                MotionEvent.ACTION_CANCEL -> { keyboard.clearHover(); kbTouch = false }
            }
            return true
        }
        resizing?.let { r ->
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val d = hypot(e.x - resizeCenter.x, e.y - resizeCenter.y)
                    r.content.scale = Scale((resizeS0 * d / resizeD0).coerceIn(0.15f, 3f))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resizing = null
            }
            return true
        }
        webTouch?.let { w ->
            if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                // second finger: stop using the page, resize/rotate the window instead
                sendToWeb(w.web!!, MotionEvent.ACTION_CANCEL, 0f, 0f, webDownAt); webTouch = null
                longPress?.let { mainHandler.removeCallbacks(it) }
            } else {
                val hit = hitWindow(e.x, e.y)
                val px = if (hit != null && hit.first === w) hit.second else 0f
                val py = if (hit != null && hit.first === w) hit.third else 0f
                if (hypot(e.x - downX, e.y - downY) > 15f) longPress?.let { mainHandler.removeCallbacks(it) }
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (hit?.first === w) sendToWeb(w.web!!, MotionEvent.ACTION_MOVE, px, py, webDownAt)
                    MotionEvent.ACTION_UP -> { sendToWeb(w.web!!, MotionEvent.ACTION_UP, px, py, webDownAt); webTouch = null; longPress?.let { mainHandler.removeCallbacks(it) } }
                    MotionEvent.ACTION_CANCEL -> { sendToWeb(w.web!!, MotionEvent.ACTION_CANCEL, px, py, webDownAt); webTouch = null }
                }
                return true
            }
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downTime = e.eventTime; multi = false
                if (palmShown && palmPhone.tapAt(e.x, e.y)) return true
                kbPixel(e.x, e.y)?.let { k -> keyboard.hoverPx(k[0], k[1]); kbTouch = true; return true }
                val wh = hitWindow(e.x, e.y)
                if (wh != null) {
                    val fx = wh.second / wh.first.webW; val fy = wh.third / wh.first.webH
                    val nearCorner = (fx < 0.14f || fx > 0.86f) && (fy < 0.12f || fy > 0.88f)
                    if (nearCorner) {
                        // stretch from a corner: distance from the screen's centre sets its size
                        resizing = wh.first; select(wh.first)
                        val c = screenOf(wh.first) ?: PointF(e.x, e.y)
                        resizeCenter = c; resizeD0 = hypot(e.x - c.x, e.y - c.y).coerceAtLeast(20f); resizeS0 = wh.first.content.scale.x
                        return true
                    }
                    // touching a window: use the web page; hold still 0.6 s to pick the window up instead
                    webTouch = wh.first; select(wh.first)
                    webDownAt = SystemClock.uptimeMillis()
                    sendToWeb(wh.first.web!!, MotionEvent.ACTION_DOWN, wh.second, wh.third, webDownAt)
                    val target = wh.first
                    longPress = Runnable {
                        if (webTouch === target && !multi) {
                            sendToWeb(target.web!!, MotionEvent.ACTION_CANCEL, 0f, 0f, webDownAt)
                            webTouch = null; beginGrab(target); touchDragging = true
                            toast("Moving window: drag it to a wall or anywhere")
                        }
                    }.also { mainHandler.postDelayed(it, 600) }
                    return true
                }
                pickNearest(e.x, e.y, 180f)?.let { beginGrab(it); touchDragging = true }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                multi = true
                if (touchDragging) { touchDragging = false; endGrab() }
                prevSpan = span(e); prevAngle = angle(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) {
                    val sp = span(e); val an = angle(e)
                    if (prevSpan > 10f) scaleSelected(sp / prevSpan)
                    rotateSelected(-(an - prevAngle))
                    prevSpan = sp; prevAngle = an
                } else if (touchDragging) moveGrab(e.x, e.y)
            }
            MotionEvent.ACTION_POINTER_UP -> if (e.pointerCount == 2) prevSpan = 0f
            MotionEvent.ACTION_UP -> {
                val moved = hypot(e.x - downX, e.y - downY) > 25f
                if (touchDragging) { touchDragging = false; if (moved) endGrab() else { grabbing = null; lastGrabHit = null } }
                else if (!multi && !moved && e.eventTime - downTime < 400) tapAt(e.x, e.y)
            }
            MotionEvent.ACTION_CANCEL -> { touchDragging = false; endGrab() }
        }
        return true
    }

    private fun tapAt(x: Float, y: Float) {
        val frame = lastFrame ?: return
        if (frame.camera.trackingState != TrackingState.TRACKING) return
        val h = hitPlane(frame, x, y)
        if (h != null || nextItem.onWall) place(h)
    }

    private fun span(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
    private fun angle(e: MotionEvent) = Math.toDegrees(kotlin.math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()

    // ---- hands

    private var palmSince = 0L
    private var palmStart = PointF()
    private var handPinching = false
    private var grabTwist = 0f
    private var grabHandQ: FloatArray? = null
    private var grabObjQ: FloatArray? = null
    private var handGoneSince = 0L
    private var scaleRefY = -1f

    private object Mathf { fun deltaAngle(a: Float, b: Float): Float { var d = (b - a) % 360f; if (d > 180f) d -= 360f; if (d < -180f) d += 360f; return d } }

    private var autoPalm = true
    private fun togglePhoneMode() {
        autoPalm = !autoPalm
        if (!autoPalm) setPalm(false)
        phoneButton.setBackgroundColor(if (autoPalm) Color.argb(200, 20, 140, 180) else Color.argb(150, 0, 25, 35))
        toast(if (autoPalm) "Palm apps ON: open your palm to the camera" else "Palm apps OFF")
    }

    // ---- gesture state
    private var palmShown = false
    @Volatile private var handsOnScreen: List<List<PointF>> = emptyList()
    private val airPinch = booleanArrayOf(false, false)
    private var gestureSince = 0L
    private var gestureHeld = HandGesture.NONE
    private var gestureFired = false
    private var twoHandRef = -1f; private var twoHandAngle = 0f
    private var pointTarget: Placed? = null; private var pointSince = 0L; private var pointPx = PointF()

    private fun setPalm(show: Boolean) {
        if (show == palmShown) return
        palmShown = show
        palmPhone.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * GESTURES
     *  open palm (hold)           -> your apps appear on the palm  (📱 button turns this on / off)
     *  pinch thumb + index        -> grab / move / turn objects and screens
     *  pinch with BOTH hands      -> stretch (resize) and rotate the selected thing
     *  point index finger + hold  -> laser tap on a screen (touch it from far away)
     *  fist (hold 0.7 s)          -> close palm apps, let go of everything
     *  thumbs up (hold 0.7 s)     -> place the current item in front of you
     */
    private fun onHand(pts: List<PointF>?, gesture: HandGesture) {
        val h = hands
        handOverlay.update(pts, gesture, null, FloatArray(6), emptyList())
        handsOnScreen = listOfNotNull(pts, h?.secondHand)
        val now = SystemClock.uptimeMillis()
        menu.handStatus = when {
            h?.isReady != true -> "Hand tracking starting…"
            pts == null -> "Show your hand behind the phone"
            handPinching -> "Holding"
            else -> gesture.name.lowercase().replace('_', ' ')
        }
        if (pts == null) {
            if (handPinching) { handPinching = false; endGrab() }
            prevGesture = HandGesture.NONE; handOverlay.pointer = null; twoHandRef = -1f
            if (palmShown) { if (handGoneSince == 0L) handGoneSince = now else if (now - handGoneSince > 900) setPalm(false) }
            return
        }
        handGoneSince = 0L
        if (gesture != gestureHeld) { gestureHeld = gesture; gestureSince = now; gestureFired = false }
        val held = now - gestureSince
        prevGesture = gesture

        // ---- keyboard: thumb + little finger (hold) opens / closes it
        if (gesture == HandGesture.PINCH_LITTLE && held > 450 && !gestureFired) { gestureFired = true; toggleKeyboard(); return }
        // ---- air typing: hover a fingertip over a key, pinch to press (either hand)
        if (keyboard.isOpen && kbNode != null) {
            val typingHands = listOfNotNull(h?.secondHand, pts)
            var hovering = false
            for ((idx, hp) in typingHands.withIndex()) {
                val ps = hypot(hp[0].x - hp[9].x, hp[0].y - hp[9].y).coerceAtLeast(1f)
                val r = hypot(hp[4].x - hp[8].x, hp[4].y - hp[8].y) / ps
                val uv = kbPixel(hp[8].x, hp[8].y)
                if (uv != null && !hovering) { keyboard.hoverPx(uv[0], uv[1]); hovering = true }
                val wasPinched = airPinch[idx]
                if (!wasPinched && r < 0.28f) {
                    airPinch[idx] = true
                    kbPixel((hp[4].x + hp[8].x) / 2, (hp[4].y + hp[8].y) / 2)?.let { keyboard.pressAt(it[0], it[1]) }
                } else if (wasPinched && r > 0.45f) airPinch[idx] = false
            }
            if (!hovering) keyboard.clearHover()
            if (hovering) return
        }

        val pinchPoint = PointF((pts[4].x + pts[8].x) / 2f, (pts[4].y + pts[8].y) / 2f)
        val palmSize = hypot(pts[0].x - pts[9].x, pts[0].y - pts[9].y).coerceAtLeast(1f)
        val pinchRatio = hypot(pts[4].x - pts[8].x, pts[4].y - pts[8].y) / palmSize

        // ---- palm apps
        if (autoPalm && !handPinching && gesture == HandGesture.OPEN_PALM && held > 300) setPalm(true)
        if (palmShown) {
            if (gesture == HandGesture.FIST && held > 500) { setPalm(false); return }
            palmPhone.update(pts, h?.secondHand)
            return
        }

        // ---- two-hand stretch / rotate
        val other = h?.secondHand
        if (other != null && selected != null) {
            val p2 = hypot(other[4].x - other[8].x, other[4].y - other[8].y) / hypot(other[0].x - other[9].x, other[0].y - other[9].y).coerceAtLeast(1f)
            if (pinchRatio < 0.32f && p2 < 0.32f) {
                val a = pinchPoint; val b = PointF((other[4].x + other[8].x) / 2f, (other[4].y + other[8].y) / 2f)
                val d = hypot(a.x - b.x, a.y - b.y); val ang = Math.toDegrees(kotlin.math.atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())).toFloat()
                if (twoHandRef > 0f) { scaleSelected(d / twoHandRef); rotateSelected(-Mathf.deltaAngle(twoHandAngle, ang)) }
                twoHandRef = d; twoHandAngle = ang
                if (handPinching) { handPinching = false; grabbing = null }
                menu.handStatus = "Two-hand stretch"
                return
            }
        }
        twoHandRef = -1f

        // ---- grab (thumb + index pinch) with hysteresis
        if (!handPinching && pinchRatio < 0.30f) {
            val p = pickNearest(pinchPoint.x, pinchPoint.y, 320f) ?: hitWindow(pinchPoint.x, pinchPoint.y)?.first
            if (p != null) { handPinching = true; beginGrab(p) }
        } else if (handPinching && pinchRatio > 0.50f) { handPinching = false; endGrab() }
        if (handPinching) {
            moveGrab(pinchPoint.x, pinchPoint.y)
            val g = grabbing; val world = h?.mainWorld; val cam = lastFrame?.camera?.pose
            if (g != null && world != null && cam != null && (!g.item.onWall || g.web != null)) {
                if (g.web != null) g.floating = false
                handWorldQuat(world, cam)?.let { hq ->
                    if (grabHandQ == null) { grabHandQ = hq; val oq = g.content.worldQuaternion; grabObjQ = floatArrayOf(oq.x, oq.y, oq.z, oq.w) }
                    val target = qMul(qMul(hq, qInv(grabHandQ!!)), grabObjQ!!)
                    val cur = g.content.worldQuaternion
                    val sm = qSlerp(floatArrayOf(cur.x, cur.y, cur.z, cur.w), target, 0.35f)
                    g.content.worldQuaternion = dev.romainguy.kotlin.math.Quaternion(sm[0], sm[1], sm[2], sm[3])
                }
            }
            return
        }

        // ---- point: laser tap on screens
        if (gesture == HandGesture.POINT) {
            val tip = pts[8]
            handOverlay.pointer = tip
            val hit = hitWindow(tip.x, tip.y)
            if (hit == null || hit.first !== pointTarget || hypot(hit.second - pointPx.x, hit.third - pointPx.y) > 40f) {
                pointTarget = hit?.first; pointSince = now; pointPx = PointF(hit?.second ?: 0f, hit?.third ?: 0f)
            }
            val prog = if (pointTarget != null) ((now - pointSince) / 900f).coerceIn(0f, 1f) else 0f
            handOverlay.pointerProgress = prog
            if (prog >= 1f && hit != null) {
                val web = hit.first.web!!; val t0 = SystemClock.uptimeMillis()
                sendToWeb(web, MotionEvent.ACTION_DOWN, hit.second, hit.third, t0)
                sendToWeb(web, MotionEvent.ACTION_UP, hit.second, hit.third, t0)
                select(hit.first); pointSince = now + 600
            }
            return
        } else { handOverlay.pointer = null; pointTarget = null }

        // ---- fist: let go / deselect
        if (gesture == HandGesture.FIST && held > 700 && !gestureFired) { gestureFired = true; select(null); toast("Released") }
        // ---- thumbs up: place current item in front of you
        if (gesture == HandGesture.THUMBS_UP && held > 700 && !gestureFired) { gestureFired = true; pendingCenterPlace = true; toast("Placing ${nextItem.label}") }
    }

    private fun endGrab() {
        val g = grabbing ?: return
        grabbing = null
        if (g.web != null && lastGrabHit == null) {
            val session = sceneView.session ?: return
            val w = g.content.worldPosition; val q = g.content.worldQuaternion
            val a = try { session.createAnchor(Pose(floatArrayOf(w.x, w.y, w.z), floatArrayOf(q.x, q.y, q.z, q.w))) } catch (e: Exception) { null } ?: return
            val old = g.anchorNode.anchor
            g.anchorNode.anchor = a; try { old.detach() } catch (_: Exception) {}
            g.content.position = Position(); g.content.worldQuaternion = q
            return
        }
        val hit = lastGrabHit ?: return
        lastGrabHit = null
        val session = sceneView.session ?: return
        val rot = g.content.worldQuaternion
        val old: Anchor = g.anchorNode.anchor
        val newAnchor = try {
            if (g.item.onWall) session.createAnchor(uprightPose(hit.hitPose.translation, normalOf(hit)))
            else session.createAnchor(Pose.makeTranslation(hit.hitPose.tx(), hit.hitPose.ty(), hit.hitPose.tz()))
        } catch (e: Exception) { Log.w(TAG, "re-anchor failed", e); null }
        if (newAnchor == null) { g.content.position = Position(); return }
        g.anchorNode.anchor = newAnchor
        if (g.web != null) { g.floating = !isWallHit(hit); if (!g.floating) g.content.worldQuaternion = dev.romainguy.kotlin.math.Quaternion(newAnchor.pose.qx(), newAnchor.pose.qy(), newAnchor.pose.qz(), newAnchor.pose.qw()) }
        try { old.detach() } catch (_: Exception) {}
        g.content.position = Position()
        if (!g.item.onWall) g.content.worldQuaternion = rot
        grabHandQ = null
    }

    // ---------------------------------------------------------------- menu actions

    private fun onMenu(action: String) {
        when {
            action.startsWith("item:") -> {
                Catalog.get(action.removePrefix("item:"))?.let { nextItem = it; gridVisible = true; sceneView.planeRenderer.isVisible = true; toast("${it.label}: tap a ${if (it.onWall) "wall" else "surface"}") }
            }
            action == "place" -> pendingCenterPlace = true
            action == "bigger" -> scaleSelected(1.25f)
            action == "smaller" -> scaleSelected(0.8f)
            action == "rotate" -> rotateSelected(45f)
            action == "play" -> selected?.player?.let { if (it.isPlaying) it.pause() else it.start() }
            action == "delete" -> removeSelected()
            action == "clear" -> clearAll()
            action == "phone" -> togglePhoneMode()
            action == "grid" -> { gridVisible = !gridVisible; sceneView.planeRenderer.isVisible = gridVisible }
            action == "occlusion" -> {
                val cs = sceneView.cameraStream ?: return
                occlusionOn = !occlusionOn; cs.isDepthOcclusionEnabled = occlusionOn
                toast("Room depth ${if (occlusionOn) "ON (objects hide behind real things)" else "OFF"}")
            }
        }
    }

    private fun onKeyboardKey(k: String) {
        val target = kbTarget?.takeIf { w -> placed.any { it.web === w } } ?: selected?.web ?: placed.lastOrNull { it.web != null }?.web
        if (target != null) WebApps.type(target, k)
        keyboard.preview = when (k) { "\b" -> keyboard.preview.dropLast(1); "\n" -> ""; else -> keyboard.preview + k }
        if (target == null && k != "\b" && k != "\n") toast("Open an app window to type into")
    }

    private fun showGestureHelp(root: FrameLayout) {
        val help = TextView(this).apply {
            text = "✋ Open palm: your apps\n🤏 Pinch: grab, move, turn\n🤏🤏 Both hands pinch: stretch\n☝ Point + hold: tap a screen\n✊ Fist: close / let go\n👍 Thumbs up: place here\n▢ Drag a screen corner: resize\n🤙 Thumb + little finger: keyboard"
            setTextColor(Color.rgb(140, 235, 255)); textSize = 15f; setLineSpacing(8f, 1f)
            setBackgroundColor(Color.argb(170, 0, 18, 28)); setPadding(40, 30, 40, 30)
        }
        root.addView(help, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        help.setOnClickListener { root.removeView(help) }
        help.postDelayed({ root.removeView(help) }, 7000)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        hands?.close()
        placed.forEach { it.player?.release() }
        super.onDestroy()
    }

    /** If the app ever crashes, the reason is saved and shown on the next start (with a Copy button). */
    private fun installCrashLogger() {
        val file = java.io.File(filesDir, "last_crash.txt")
        if (file.exists()) {
            val text = file.readText(); file.delete()
            android.app.AlertDialog.Builder(this).setTitle("3D Universe closed last time")
                .setMessage("Please send this to Claude:\n\n" + text.take(3000))
                .setPositiveButton("Copy") { _, _ ->
                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", text)); toast("Copied")
                }.setNegativeButton("Close", null).show()
        }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { file.writeText("v${packageManager.getPackageInfo(packageName, 0).versionName}  thread=${t.name}\n" + Log.getStackTraceString(e)) } catch (_: Exception) {}
            prev?.uncaughtException(t, e)
        }
    }

    /** Repeats an action while a button is held down. */
    private inner class RepeatTouch(private val action: () -> Unit) : View.OnTouchListener {
        private val r = object : Runnable { override fun run() { action(); mainHandler.postDelayed(this, 60) } }
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { action(); mainHandler.postDelayed(r, 350) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mainHandler.removeCallbacks(r)
            }
            return true
        }
    }

    companion object { private const val TAG = "3DU"; private const val KB_W = 1200; private const val KB_H = 720 }
}
