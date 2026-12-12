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
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import android.graphics.SurfaceTexture
import android.view.Surface
import com.google.android.filament.Stream
import io.github.sceneview.material.setExternalTexture
import io.github.sceneview.math.Size
import io.github.sceneview.node.PlaneNode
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
    private lateinit var menu: RadialMenuView
    private lateinit var status: TextView
    private var hands: HandTracker? = null

    private class Placed(val anchorNode: AnchorNode, val content: Node, val item: CatalogItem, val player: MediaPlayer? = null)
    private val placed = mutableListOf<Placed>()
    private var selected: Placed? = null

    private var nextItem: CatalogItem = Catalog.jewellery[0]
    private var lastFrame: Frame? = null
    private var pendingCenterPlace = false
    private var gridVisible = true

    // hand grab state
    private var grabbing: Placed? = null
    private var lastGrabHit: HitResult? = null
    private var prevGesture = HandGesture.NONE

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) setup() else { Toast.makeText(this, "Camera permission is needed for AR", Toast.LENGTH_LONG).show(); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) setup()
        else permission.launch(Manifest.permission.CAMERA)
    }

    private fun setup() {
        val root = FrameLayout(this)
        sceneView = ARSceneView(this)
        root.addView(sceneView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        handOverlay = HandOverlayView(this)
        root.addView(handOverlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        status = TextView(this).apply {
            setTextColor(Color.rgb(120, 230, 255)); textSize = 15f; gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 0f, Color.BLACK); setPadding(24, 90, 24, 24)
        }
        root.addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        menu = RadialMenuView(this, ::onMenu)
        root.addView(menu, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)

        configureAr()
        hands = HandTracker(this) { pts, gesture -> runOnUiThread { onHand(pts, gesture) } }
    }

    // ---------------------------------------------------------------- AR setup

    private fun configureAr() = with(sceneView) {
        planeRenderer.isEnabled = true
        configureSession { session, config ->
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR   // real room light + reflections
            config.focusMode = Config.FocusMode.AUTO
            config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            config.instantPlacementMode = Config.InstantPlacementMode.DISABLED
            config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC))
                Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED                // hand in front of objects
        }
        cameraStream?.isDepthOcclusionEnabled = true

        onSessionUpdated = { _, frame -> onFrame(frame) }

        setOnGestureListener(onSingleTapConfirmed = { e, node -> onTap(e, node) })
    }

    private fun onFrame(frame: Frame) {
        lastFrame = frame
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        status.text = when {
            !tracking -> "Move the phone slowly to scan the room"
            nextItem.onWall -> "Tap a WALL to pin the video   •   ✋ for menu"
            else -> "Tap a surface to place ${nextItem.label}   •   ✋ for menu"
        }
        if (pendingCenterPlace && tracking) {
            pendingCenterPlace = false
            hitPlane(frame, sceneView.width / 2f, sceneView.height / 2f)?.let { place(it) }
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

    private fun hitPlane(frame: Frame, x: Float, y: Float): HitResult? =
        frame.hitTest(x, y).firstOrNull { hit ->
            val p = hit.trackable
            p is Plane && p.trackingState == TrackingState.TRACKING && p.isPoseInPolygon(hit.hitPose)
        }

    // ---------------------------------------------------------------- touch

    private fun onTap(e: MotionEvent, node: Node?) {
        if (menu.isOpen) return
        // tapped existing content -> select
        val hitPlaced = node?.let { n -> placed.firstOrNull { p -> isInside(n, p.anchorNode) } } ?: pickNearest(e.x, e.y)
        if (hitPlaced != null) { select(hitPlaced); return }
        val frame = lastFrame ?: return
        if (frame.camera.trackingState != TrackingState.TRACKING) return
        hitPlane(frame, e.x, e.y)?.let { place(it) }
    }

    private fun isInside(n: Node, root: Node): Boolean {
        var cur: Node? = n
        while (cur != null) { if (cur == root) return true; cur = cur.parent }
        return false
    }

    // ---------------------------------------------------------------- placing

    private fun place(hit: HitResult) {
        val plane = hit.trackable as? Plane ?: return
        val vertical = plane.type == Plane.Type.VERTICAL
        if (nextItem.onWall != vertical) {
            toast(if (nextItem.onWall) "Video goes on a WALL" else "Place this on a table or floor"); return
        }
        val anchor = hit.createAnchor()
        val anchorNode = AnchorNode(sceneView.engine, anchor)
        sceneView.addChildNode(anchorNode)

        val p = if (nextItem.id == Catalog.VIDEO) makeVideo(anchorNode) else makeModel(anchorNode, nextItem)
        p?.let { placed += it; select(it) }
        if (placed.size == 1 && gridVisible) { gridVisible = false; sceneView.planeRenderer.isVisible = false }
    }

    private fun makeModel(anchorNode: AnchorNode, item: CatalogItem): Placed? {
        val instance = sceneView.modelLoader.createModelInstance(assetFileLocation = "models/${item.id}.glb")
        val model = ModelNode(modelInstance = instance, scaleToUnits = null).apply {
            scale = Scale(item.displayScale)
            isEditable = true                       // drag / pinch / rotate with fingers on screen
            editableScaleRange = 0.2f..30f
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

    private fun makeVideo(anchorNode: AnchorNode): Placed? = try {
        // Video -> SurfaceTexture -> Filament stream -> external texture on a flat plane
        val surfaceTexture = SurfaceTexture(0).apply { detachFromGLContext() }
        val surface = Surface(surfaceTexture)
        val stream = Stream.Builder().stream(surfaceTexture).build(sceneView.engine)
        val texture = VideoTexture.Builder().stream(stream).build(sceneView.engine)
        val material = sceneView.materialLoader.createVideoInstance(texture).apply { setExternalTexture(texture) }

        val player = MediaPlayer().apply {
            setSurface(surface)
            setDataSource(Catalog.videoUrl); isLooping = true
            setOnPreparedListener { it.start() }
            setOnErrorListener { _, what, _ -> Log.w(TAG, "video error $what"); true }
            prepareAsync()
        }
        // Wall plane: anchor "up" (Y) is the wall normal, so a plane with normal Y lies flat on the wall.
        val video = PlaneNode(
            engine = sceneView.engine,
            size = Size(0.8f, 0.45f),
            center = Position(y = 0.004f),         // 4 mm off the wall
            materialInstance = material
        )
        anchorNode.addChildNode(video)
        Placed(anchorNode, video, Catalog.screens[0], player)
    } catch (e: Exception) {
        Log.e(TAG, "video failed", e); toast("Video could not start"); null
    }

    private fun select(p: Placed?) { selected = p }

    private fun removeSelected() {
        val p = selected ?: placed.lastOrNull() ?: return
        p.player?.release()
        sceneView.removeChildNode(p.anchorNode)
        p.anchorNode.anchor.detach()
        p.anchorNode.destroy()
        placed.remove(p); selected = placed.lastOrNull()
    }

    private fun clearAll() {
        while (placed.isNotEmpty()) { selected = placed.last(); removeSelected() }
        gridVisible = true; sceneView.planeRenderer.isVisible = true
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

    private fun onHand(pts: List<PointF>?, gesture: HandGesture) {
        handOverlay.update(pts, gesture)
        menu.handStatus = when {
            hands?.isReady != true -> "Hand tracking starting…"
            pts == null -> "Show your hand behind the phone"
            else -> "Hand: ${gesture.name.lowercase().replace('_', ' ')}"
        }
        if (pts == null) { endGrab(); prevGesture = HandGesture.NONE; return }
        val palm = PointF((pts[0].x + pts[5].x + pts[9].x + pts[17].x) / 4f, (pts[0].y + pts[5].y + pts[9].y + pts[17].y) / 4f)
        val pinchPoint = PointF((pts[4].x + pts[8].x) / 2f, (pts[4].y + pts[8].y) / 2f)
        val started = gesture != prevGesture
        prevGesture = gesture

        if (menu.isOpen) {
            menu.followPalm(palm)
            if (started) menu.onGesture(gesture)
            return
        }
        when (gesture) {
            HandGesture.OPEN_PALM -> if (started) menu.open(palm)
            HandGesture.PINCH_INDEX -> {
                // grab: pinch near an object, move hand, release to drop it there (re-anchored)
                if (started) grabbing = pickNearest(pinchPoint.x, pinchPoint.y, 220f)?.also { select(it) }
                grabbing?.let { g ->
                    val frame = lastFrame ?: return@let
                    hitPlane(frame, pinchPoint.x, pinchPoint.y)?.let { hit ->
                        lastGrabHit = hit
                        val hp = hit.hitPose
                        g.content.worldPosition = Position(hp.tx(), hp.ty(), hp.tz())
                    }
                }
            }
            else -> endGrab()
        }
    }

    private fun endGrab() {
        val g = grabbing ?: return
        grabbing = null
        val hit = lastGrabHit ?: return
        lastGrabHit = null
        val plane = hit.trackable as? Plane ?: return
        if ((plane.type == Plane.Type.VERTICAL) != g.item.onWall) return
        val rot = g.content.worldRotation
        val old: Anchor = g.anchorNode.anchor
        g.anchorNode.anchor = hit.createAnchor()
        old.detach()
        g.content.position = Position()
        g.content.worldRotation = rot
    }

    // ---------------------------------------------------------------- menu actions

    private fun onMenu(action: String) {
        when {
            action.startsWith("item:") -> {
                Catalog.get(action.removePrefix("item:"))?.let { nextItem = it; toast("${it.label}: tap a ${if (it.onWall) "wall" else "surface"}") }
            }
            action == "place" -> pendingCenterPlace = true
            action == "bigger" -> scaleSelected(1.25f)
            action == "smaller" -> scaleSelected(0.8f)
            action == "rotate" -> rotateSelected(45f)
            action == "play" -> selected?.player?.let { if (it.isPlaying) it.pause() else it.start() }
            action == "delete" -> removeSelected()
            action == "clear" -> clearAll()
            action == "grid" -> { gridVisible = !gridVisible; sceneView.planeRenderer.isVisible = gridVisible }
            action == "occlusion" -> {
                val cs = sceneView.cameraStream ?: return
                cs.isDepthOcclusionEnabled = !cs.isDepthOcclusionEnabled
                toast("Hand-in-front (depth) ${if (cs.isDepthOcclusionEnabled) "ON" else "OFF"}")
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        hands?.close()
        placed.forEach { it.player?.release() }
        super.onDestroy()
    }

    companion object { private const val TAG = "3DU" }
}
