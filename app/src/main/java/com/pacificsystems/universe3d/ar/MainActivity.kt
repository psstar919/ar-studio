package com.pacificsystems.universe3d.ar

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import dev.romainguy.kotlin.math.Quaternion
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Scale
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 3D Universe Studio — Stage 1: CREATE
 *  Design anything in 3D, in AR, with one hand.
 *  - Set a design stage on a floor / table (or in the air).
 *  - ADD shapes, DRAW tubes or outlines (closed outline = solid), MOVE / TURN / SCALE with one thumb or a pinch.
 *  - AXIS lock (X, Y, Z), SNAP (1 mm .. 5 cm, 15°), exact sizes in mm, materials, copy, undo / redo.
 *  - SAVE as STL (mm, for 3D print / CNC) or GLB (AR, Blender). OPEN STL / OBJ to keep editing.
 */
class MainActivity : AppCompatActivity() {

    // ---------------------------------------------------------------- scene
    private lateinit var sceneView: ARSceneView
    private lateinit var overlay: StudioOverlay
    private lateinit var hint: TextView
    private val modeBtns = HashMap<String, TextView>()
    private lateinit var axisBtn: TextView
    private lateinit var snapBtn: TextView
    private var hands: HandTracker? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastFrame: Frame? = null

    private var stageAnchor: AnchorNode? = null
    private var stage: Node? = null

    // ---------------------------------------------------------------- design data
    private class Obj(val id: Int, var name: String, var mesh: Mesh, var mat: Int, val pos: FloatArray, var rot: FloatArray, val scl: FloatArray) {
        var node: ModelNode? = null; var builtMesh: Mesh? = null; var builtMat = -1
    }
    private class Snap(val id: Int, val name: String, val mesh: Mesh, val mat: Int, val pos: FloatArray, val rot: FloatArray, val scl: FloatArray)
    private class State(val objs: List<Snap>, val sel: Int)

    private val objs = mutableListOf<Obj>()
    private var sel: Obj? = null
    private var nextId = 1
    private val undo = ArrayDeque<State>(); private val redo = ArrayDeque<State>()

    private class Mat(val name: String, val rgb: FloatArray, val metal: Float, val rough: Float, val emissive: Boolean = false)
    private val mats = listOf(
        Mat("Clay grey", floatArrayOf(0.78f, 0.79f, 0.82f), 0f, 0.55f),
        Mat("Studio white", floatArrayOf(0.95f, 0.95f, 0.96f), 0f, 0.4f),
        Mat("Gold", floatArrayOf(1f, 0.77f, 0.34f), 1f, 0.22f),
        Mat("Rose gold", floatArrayOf(0.96f, 0.64f, 0.54f), 1f, 0.25f),
        Mat("Silver", floatArrayOf(0.97f, 0.96f, 0.92f), 1f, 0.18f),
        Mat("Chrome", floatArrayOf(0.8f, 0.81f, 0.84f), 1f, 0.04f),
        Mat("Copper", floatArrayOf(0.95f, 0.55f, 0.38f), 1f, 0.3f),
        Mat("Black metal", floatArrayOf(0.07f, 0.07f, 0.08f), 1f, 0.35f),
        Mat("Red", floatArrayOf(0.86f, 0.08f, 0.1f), 0f, 0.35f),
        Mat("Orange", floatArrayOf(1f, 0.45f, 0.05f), 0f, 0.35f),
        Mat("Yellow", floatArrayOf(1f, 0.82f, 0.1f), 0f, 0.35f),
        Mat("Green", floatArrayOf(0.1f, 0.7f, 0.3f), 0f, 0.35f),
        Mat("Blue", floatArrayOf(0.1f, 0.3f, 0.95f), 0f, 0.35f),
        Mat("Purple", floatArrayOf(0.5f, 0.2f, 0.9f), 0f, 0.35f),
        Mat("Matte black", floatArrayOf(0.05f, 0.05f, 0.05f), 0f, 0.8f),
        Mat("Wood", floatArrayOf(0.55f, 0.34f, 0.17f), 0f, 0.8f),
        Mat("Concrete", floatArrayOf(0.55f, 0.55f, 0.53f), 0f, 0.95f),
        Mat("Diamond", floatArrayOf(0.85f, 0.95f, 1f), 0.3f, 0.02f),
        Mat("Neon cyan", floatArrayOf(0.2f, 0.95f, 1f), 0f, 0.3f, true),
        Mat("Neon pink", floatArrayOf(1f, 0.25f, 0.8f), 0f, 0.3f, true),
    )

    // ---------------------------------------------------------------- tools
    private var mode = "move"                 // move | turn | scale | draw
    private var axis = -1                     // -1 free, 0 X, 1 Y, 2 Z
    private val snaps = floatArrayOf(0f, 0.001f, 0.005f, 0.01f, 0.05f)
    private val snapNames = arrayOf("OFF", "1 mm", "5 mm", "1 cm", "5 cm")
    private var snapIdx = 3
    private val snap get() = snaps[snapIdx]

    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) setup() else { toast("Camera permission is needed"); finish() }
    }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { importFile(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) setup()
        else camPerm.launch(Manifest.permission.CAMERA)
    }

    private fun setup() {
        try { setupInner() } catch (e: Throwable) {
            Log.e(TAG, "setup failed", e)
            setContentView(ScrollView(this).apply { addView(TextView(this@MainActivity).apply {
                setTextColor(Color.WHITE); setPadding(40, 120, 40, 40); text = "3D Universe Studio could not start. Send this to Claude:\n\n" + Log.getStackTraceString(e).take(2500) }) })
        }
    }

    // =====================================================================================================
    // UI: camera + overlay + one-thumb tool rail on the right
    // =====================================================================================================

    private fun setupInner() {
        val root = FrameLayout(this)
        sceneView = ARSceneView(this)
        root.addView(sceneView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        overlay = StudioOverlay(this)
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val touchLayer = View(this).apply { setOnTouchListener { _, e -> try { onTouch(e) } catch (ex: Exception) { Log.e(TAG, "touch", ex); true } } }
        root.addView(touchLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        hint = TextView(this).apply {
            setTextColor(Color.rgb(140, 238, 255)); textSize = 14f; gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 0f, Color.BLACK); setPadding(30, 70, 30, 16); typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(hint, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        val rail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8)
            background = GradientDrawable().apply { setColor(Color.argb(170, 3, 14, 26)); cornerRadius = 36f; setStroke(2, Color.argb(120, 90, 230, 255)) } }
        val scroll = ScrollView(this).apply { addView(rail); isVerticalScrollBarEnabled = false }
        root.addView(scroll, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { setMargins(0, 150, 14, 190) })
        buildDrawBar(root)

        fun btn(icon: String, label: String, repeat: Boolean = false, a: () -> Unit) = TextView(this).apply {
            text = "$icon\n$label"; gravity = Gravity.CENTER; textSize = 10f; setTextColor(Color.rgb(150, 240, 255))
            setPadding(14, 12, 14, 12); minWidth = 150
            background = GradientDrawable().apply { setColor(Color.argb(60, 40, 140, 200)); cornerRadius = 26f }
            if (repeat) setOnTouchListener(Repeat(a)) else setOnClickListener { SciFiSound.tap(label.hashCode()); a() }
        }.also { rail.addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(0, 5, 0, 5) }) }

        btn("＋", "ADD") { addMenu() }
        modeBtns["draw"] = btn("✎", "DRAW") { setMode("draw") }
        modeBtns["move"] = btn("✥", "MOVE") { setMode("move") }
        modeBtns["turn"] = btn("⟳", "TURN") { setMode("turn") }
        modeBtns["scale"] = btn("⤢", "SCALE") { setMode("scale") }
        axisBtn = btn("⊹", "AXIS FREE") { axis = if (axis == 2) -1 else axis + 1; refreshButtons() }
        snapBtn = btn("#", "SNAP 1 cm") { snapIdx = (snapIdx + 1) % snaps.size; refreshButtons() }
        btn("▭", "SIZE mm") { sizeDialog() }
        btn("●", "COLOR") { colorMenu() }
        btn("⧉", "COPY") { duplicate() }
        btn("↶", "UNDO") { doUndo() }
        btn("↷", "REDO") { doRedo() }
        btn("✕", "DELETE") { deleteSel() }
        btn("⇪", "SAVE") { exportMenu() }
        btn("📂", "OPEN") { openFile.launch(arrayOf("*/*")) }
        btn("⌖", "STAGE") { resetStage() }
        refreshButtons()

        val intro = IntroView(this) { }
        root.addView(intro, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        intro.postDelayed({ root.removeView(intro) }, 3300)
        setContentView(root)

        configureAr()
        hands = HandTracker(this) { pts, g -> runOnUiThread { try { onHand(pts, g) } catch (e: Exception) { Log.e(TAG, "hand", e) } } }
    }

    private fun setMode(m: String) { mode = m; if (m != "draw") clearDraw(); refreshButtons(); refreshDraw(); if (m == "draw") toolTip() }

    private fun refreshButtons() {
        for ((k, b) in modeBtns) (b.background as GradientDrawable).setColor(if (k == mode) Color.argb(200, 30, 170, 230) else Color.argb(60, 40, 140, 200))
        axisBtn.text = "⊹\nAXIS ${if (axis == -1) "FREE" else arrayOf("X", "Y", "Z")[axis]}"
        snapBtn.text = "#\nSNAP ${snapNames[snapIdx]}"
        overlay.activeAxis = axis
    }

    private fun configureAr() = with(sceneView) {
        planeRenderer.isEnabled = true
        planeRenderer.isVisible = true
        configureSession { session, config ->
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR
            config.focusMode = Config.FocusMode.AUTO
            config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
        }
        onSessionUpdated = { _, frame -> try { onFrame(frame) } catch (e: Exception) { Log.e(TAG, "frame", e) } }
    }

    // =====================================================================================================
    // Per frame: hint, hand tracking, overlay
    // =====================================================================================================

    private fun onFrame(frame: Frame) {
        lastFrame = frame
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        hint.text = when {
            !tracking -> "Move your phone slowly to see the room"
            stage == null -> "Point at a floor or table, then TAP to set your design stage"
            mode == "draw" -> "DRAW ${drawTool.uppercase()} on the ${if (drawPlane == "floor") "floor" else "wall plane"} • pinch in the air = 3D tube"
            sel == null -> "${objs.size} objects • tap ＋ ADD, or tap an object to select"
            else -> "${mode.uppercase()} ${sel!!.name} • drag anywhere with one thumb • 2 fingers = size + turn"
        }
        hands?.let { h ->
            if (h.isReady) {
                val o = FloatArray(6)
                frame.transformCoordinates2d(Coordinates2d.IMAGE_NORMALIZED, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), Coordinates2d.VIEW, o)
                h.origin = PointF(o[0], o[1]); h.axisX = PointF(o[2] - o[0], o[3] - o[1]); h.axisY = PointF(o[4] - o[0], o[5] - o[1])
                try { h.submit(frame.acquireCameraImage()) } catch (_: Exception) {}
            }
        }
        updateOverlay(frame)
    }

    private fun stageOrigin(): FloatArray? = stageAnchor?.worldPosition?.let { floatArrayOf(it.x, it.y, it.z) }

    private fun updateOverlay(frame: Frame) {
        val o = stageOrigin()
        if (o == null) { overlay.grid = null; overlay.axisX = null; overlay.axisZ = null; overlay.box = null; overlay.gizmoC = null; overlay.label = null; overlay.invalidate(); return }
        val vp = vpMatrix(frame)
        fun pr(x: Float, y: Float, z: Float) = project(vp, o[0] + x, o[1] + y, o[2] + z)
        // grid on the stage
        val g = if (snap in 0.0001f..0.0051f) 0.01f else 0.05f; val n = 12; val lines = ArrayList<Float>()
        for (i in -n..n) {
            val a = pr(i * g, 0f, -n * g); val b = pr(i * g, 0f, n * g); if (a != null && b != null && i != 0) { lines += a.x; lines += a.y; lines += b.x; lines += b.y }
            val c = pr(-n * g, 0f, i * g); val d = pr(n * g, 0f, i * g); if (c != null && d != null && i != 0) { lines += c.x; lines += c.y; lines += d.x; lines += d.y }
        }
        overlay.grid = lines.toFloatArray()
        overlay.axisX = pairLine(pr(-n * g, 0f, 0f), pr(n * g, 0f, 0f)); overlay.axisZ = pairLine(pr(0f, 0f, -n * g), pr(0f, 0f, n * g))
        // selection
        val s = sel
        if (s == null) { overlay.box = null; overlay.gizmoC = null; overlay.label = null }
        else {
            val mn = s.mesh.min; val mx = s.mesh.max
            val corners = Array(8) { i -> val l = floatArrayOf(if (i and 1 == 0) mn[0] else mx[0], if (i and 2 == 0) mn[1] else mx[1], if (i and 4 == 0) mn[2] else mx[2])
                val w = toStage(s, l); pr(w[0], w[1], w[2]) }
            val edges = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 0, 2, 1, 3, 4, 6, 5, 7, 0, 4, 1, 5, 2, 6, 3, 7)
            val bl = ArrayList<Float>()
            for (e in 0 until edges.size / 2) { val a = corners[edges[e * 2]]; val b = corners[edges[e * 2 + 1]]; if (a != null && b != null) { bl += a.x; bl += a.y; bl += b.x; bl += b.y } }
            overlay.box = bl.toFloatArray()
            val c = s.pos; val len = maxOf(0.04f, 0.6f * maxOf(dim(s, 0), dim(s, 1), dim(s, 2)))
            overlay.gizmoC = pr(c[0], c[1], c[2])
            overlay.gizmoEnds = arrayOf(pr(c[0] + len, c[1], c[2]), pr(c[0], c[1] + len, c[2]), pr(c[0], c[1], c[2] + len))
            overlay.label = "${fmt(dim(s, 0))} × ${fmt(dim(s, 1))} × ${fmt(dim(s, 2))} mm"
            val top = pr(c[0], c[1] + dim(s, 1) / 2f + 0.01f, c[2])
            overlay.labelAt = top?.let { PointF(it.x, it.y - 30f) }
        }
        overlay.stroke = strokePts.takeIf { it.size > 1 }?.mapNotNull { p -> pr(p[0], p[1], p[2]) }
        overlay.invalidate()
    }

    private fun pairLine(a: PointF?, b: PointF?) = if (a != null && b != null) floatArrayOf(a.x, a.y, b.x, b.y) else null
    private fun fmt(m: Float): String { val mm = m * 1000f; return if (mm >= 100) mm.roundToInt().toString() else String.format(java.util.Locale.US, "%.1f", mm) }
    private fun dim(o: Obj, k: Int) = o.mesh.size(k) * o.scl[k]

    // =====================================================================================================
    // Stage
    // =====================================================================================================

    private fun placeStage(x: Float, y: Float) {
        val frame = lastFrame ?: return; val session = sceneView.session ?: return
        val hit = surfaceHit(frame, x, y)
        val pos = if (hit != null) floatArrayOf(hit.hitPose.tx(), hit.hitPose.ty(), hit.hitPose.tz()) else {
            val r = screenRay(frame, x, y) ?: return; floatArrayOf(r[0] + r[3] * 0.7f, r[1] + r[4] * 0.7f, r[2] + r[5] * 0.7f) }
        val anchor = try { session.createAnchor(Pose.makeTranslation(pos[0], pos[1], pos[2])) } catch (e: Exception) { toast("Could not set the stage here"); return }
        val an = AnchorNode(sceneView.engine, anchor).apply { visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED); isEditable = false; isPositionEditable = false }
        sceneView.addChildNode(an)
        val st = Node(sceneView.engine); an.addChildNode(st)
        stageAnchor = an; stage = st
        for (o in objs) { o.node = null; buildNode(o) }
        sceneView.planeRenderer.isVisible = false
        SciFiSound.open(); toast(if (hit != null) "Stage set. Tap ＋ ADD to start designing" else "Stage set in the air. Tap ＋ ADD to start designing")
    }

    /** Move the whole design to a new spot. */
    private fun resetStage() {
        stageAnchor?.let { an -> objs.forEach { o -> o.node?.let { n -> stage?.removeChildNode(n); n.destroy() }; o.node = null; o.builtMesh = null }
            sceneView.removeChildNode(an); try { an.anchor.detach() } catch (_: Exception) {}; an.destroy() }
        stageAnchor = null; stage = null; sceneView.planeRenderer.isVisible = true
        toast("Tap a floor or table for the new stage")
    }

    // =====================================================================================================
    // Objects
    // =====================================================================================================

    private fun glbBuffer(b: ByteArray) = ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b).also { it.rewind() }

    private fun buildNode(o: Obj) {
        val st = stage ?: return
        if (o.node != null && o.builtMesh === o.mesh && o.builtMat == o.mat) { applyT(o); return }
        o.node?.let { st.removeChildNode(it); it.destroy() }
        val m = mats[o.mat]
        val inst = sceneView.modelLoader.createModelInstance(glbBuffer(MeshImport.glb(o.mesh.pos, o.mesh.nor, m.rgb, m.metal, m.rough, m.emissive)))
        val n = ModelNode(modelInstance = inst, scaleToUnits = null).apply { isEditable = false }
        st.addChildNode(n); o.node = n; o.builtMesh = o.mesh; o.builtMat = o.mat
        applyT(o)
    }

    private fun applyT(o: Obj) {
        val n = o.node ?: return
        n.position = Position(o.pos[0], o.pos[1], o.pos[2])
        n.quaternion = Quaternion(o.rot[0], o.rot[1], o.rot[2], o.rot[3])
        n.scale = Scale(o.scl[0], o.scl[1], o.scl[2])
    }

    private fun addMenu() {
        if (stage == null) { toast("First tap a floor or table to set your stage"); return }
        val names = arrayOf("Cube", "Sphere", "Cylinder", "Cone", "Pyramid", "Ring (torus)", "Plate", "Rod", "Wall panel")
        android.app.AlertDialog.Builder(this).setTitle("Add shape").setItems(names) { _, i ->
            val (mesh, size) = when (i) {
                0 -> Shapes.box() to floatArrayOf(0.05f, 0.05f, 0.05f)
                1 -> Shapes.sphere() to floatArrayOf(0.05f, 0.05f, 0.05f)
                2 -> Shapes.cylinder() to floatArrayOf(0.05f, 0.06f, 0.05f)
                3 -> Shapes.cone() to floatArrayOf(0.05f, 0.06f, 0.05f)
                4 -> Shapes.pyramid() to floatArrayOf(0.05f, 0.05f, 0.05f)
                5 -> Shapes.torus() to floatArrayOf(0.06f, 0.06f, 0.06f)
                6 -> Shapes.box() to floatArrayOf(0.2f, 0.01f, 0.2f)
                7 -> Shapes.cylinder(24) to floatArrayOf(0.01f, 0.2f, 0.01f)
                else -> Shapes.box() to floatArrayOf(0.3f, 0.3f, 0.01f)
            }
            addObj(names[i].substringBefore(" ("), mesh, size)
        }.show()
    }

    /** New object resting on the stage where the screen centre points. */
    private fun addObj(name: String, mesh: Mesh, scl: FloatArray, at: FloatArray? = null) {
        pushUndo()
        val p = at ?: run {
            val frame = lastFrame; val o = stageOrigin()
            val c = if (frame != null && o != null) planeHit(frame, sceneView.width / 2f, sceneView.height * 0.45f, 0f) else null
            val base = c ?: floatArrayOf(0f, 0f, 0f)
            floatArrayOf(snapV(base[0]), -mesh.min[1] * scl[1], snapV(base[2]))
        }
        val o = Obj(nextId++, "$name ${nextId - 1}", mesh, 0, p, floatArrayOf(0f, 0f, 0f, 1f), scl)
        objs += o; buildNode(o); select(o); SciFiSound.open()
    }

    private fun select(o: Obj?) { sel = o }

    private fun duplicate() {
        val s = sel ?: return toast("Select something first")
        pushUndo()
        val step = maxOf(snap, 0.01f)
        val o = Obj(nextId++, s.name.substringBeforeLast(' ') + " ${nextId - 1}", s.mesh, s.mat,
            floatArrayOf(s.pos[0] + dim(s, 0) + step, s.pos[1], s.pos[2]), s.rot.copyOf(), s.scl.copyOf())
        objs += o; buildNode(o); select(o)
    }

    private fun deleteSel() {
        val s = sel ?: return toast("Select something first")
        pushUndo()
        s.node?.let { stage?.removeChildNode(it); it.destroy() }
        objs.remove(s); select(null); SciFiSound.close()
    }

    private fun colorMenu() {
        val s = sel ?: return toast("Select something first")
        android.app.AlertDialog.Builder(this).setTitle("Material").setItems(mats.map { it.name }.toTypedArray()) { _, i ->
            pushUndo(); s.mat = i; buildNode(s)
        }.show()
    }

    private fun sizeDialog() {
        val s = sel ?: return toast("Select something first")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(50, 20, 50, 0) }
        val fields = (0..2).map { k ->
            EditText(this).apply { hint = arrayOf("Width X (mm)", "Height Y (mm)", "Depth Z (mm)")[k]
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText(fmt(dim(s, k)).replace(",", ".")) }.also { box.addView(it) }
        }
        val posF = (0..2).map { k ->
            EditText(this).apply { hint = arrayOf("Position X (mm)", "Position Y (mm)", "Position Z (mm)")[k]
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                setText(String.format(java.util.Locale.US, "%.1f", s.pos[k] * 1000f).replace(",", ".")) }.also { box.addView(it) }
        }
        android.app.AlertDialog.Builder(this).setTitle("Exact size and position (mm)").setView(box)
            .setPositiveButton("Apply") { _, _ ->
                pushUndo()
                for (k in 0..2) {
                    fields[k].text.toString().toFloatOrNull()?.let { mm -> if (mm > 0 && s.mesh.size(k) > 1e-7f) s.scl[k] = mm / 1000f / s.mesh.size(k) }
                    posF[k].text.toString().toFloatOrNull()?.let { mm -> s.pos[k] = mm / 1000f }
                }
                applyT(s)
            }.setNegativeButton("Cancel", null).show()
    }

    // ---------------------------------------------------------------- undo / redo
    private fun snapshot() = State(objs.map { Snap(it.id, it.name, it.mesh, it.mat, it.pos.copyOf(), it.rot.copyOf(), it.scl.copyOf()) }, sel?.id ?: -1)
    private fun pushUndo() { undo.addLast(snapshot()); if (undo.size > 80) undo.removeFirst(); redo.clear() }
    private fun doUndo() { val s = undo.removeLastOrNull() ?: return toast("Nothing to undo"); redo.addLast(snapshot()); restore(s) }
    private fun doRedo() { val s = redo.removeLastOrNull() ?: return toast("Nothing to redo"); undo.addLast(snapshot()); restore(s) }

    private fun restore(st: State) {
        val old = objs.associateBy { it.id }; val keep = st.objs.map { it.id }.toSet()
        for (o in objs) if (o.id !in keep) o.node?.let { stage?.removeChildNode(it); it.destroy() }
        objs.clear()
        for (sn in st.objs) {
            val o = old[sn.id]?.also { it.name = sn.name; it.mesh = sn.mesh; it.mat = sn.mat; sn.pos.copyInto(it.pos); it.rot = sn.rot.copyOf(); sn.scl.copyInto(it.scl) }
                ?: Obj(sn.id, sn.name, sn.mesh, sn.mat, sn.pos.copyOf(), sn.rot.copyOf(), sn.scl.copyOf())
            objs += o; buildNode(o)
        }
        select(objs.firstOrNull { it.id == st.sel })
    }

    // =====================================================================================================
    // Touch (one thumb): tap = select, drag anywhere = move / turn / scale the selection, 2 fingers = size + turn
    // =====================================================================================================

    private var downX = 0f; private var downY = 0f; private var downT = 0L; private var multi = false
    private var dragging = false; private var dragPushed = false
    private var lastX = 0f; private var lastY = 0f
    private var pos0 = FloatArray(3); private var rot0 = floatArrayOf(0f, 0f, 0f, 1f); private var scl0 = FloatArray(3)
    private var startHit: FloatArray? = null; private var startS = 0f; private var accAngle = 0f
    private var span0 = 0f; private var ang0 = 0f

    private fun onTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downT = e.eventTime; multi = false; dragging = false; dragPushed = false; lastX = e.x; lastY = e.y
                if (stage != null && mode == "draw") drawDown(e.x, e.y)
                else if (stage != null) {
                    pickObj(e.x, e.y)?.let { if (it !== sel) select(it) }
                    sel?.let { beginDrag(it, e.x, e.y) }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                multi = true; if (mode == "draw" && drawTool != "poly") clearDraw()
                sel?.let { s -> pushUndo(); span0 = span(e); ang0 = angle(e); scl0 = s.scl.copyOf(); rot0 = s.rot.copyOf() }
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) sel?.let { s ->
                    if (span0 > 10f) { val f = span(e) / span0; for (k in 0..2) s.scl[k] = (scl0[k] * f).coerceIn(0.0002f, 200f) }
                    val q = axisQuat(0f, 1f, 0f, -(angle(e) - ang0)); s.rot = qMul(q, rot0); applyT(s)
                } else if (mode == "draw" && stage != null && !multi) drawMove(e.x, e.y)
                else if (sel != null && !multi && hypot(e.x - downX, e.y - downY) > 10f) {
                    if (!dragPushed) { pushUndo(); dragPushed = true }
                    dragging = true; dragTo(sel!!, e.x, e.y)
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val tap = !multi && hypot(e.x - downX, e.y - downY) < 25f && e.eventTime - downT < 450
                when {
                    stage == null -> if (tap) placeStage(e.x, e.y)
                    mode == "draw" && !multi -> drawUp(e.x, e.y, tap)
                    tap -> { strokePts.clear(); select(pickObj(e.x, e.y)) }
                }
                if (dragging) sel?.let { applyT(it) }
                dragging = false; strokePts.takeIf { mode != "draw" }?.clear()
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; if (drawTool != "poly") clearDraw() }
        }
        return true
    }

    private fun span(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
    private fun angle(e: MotionEvent) = Math.toDegrees(kotlin.math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()

    private fun beginDrag(s: Obj, x: Float, y: Float) {
        pos0 = s.pos.copyOf(); rot0 = s.rot.copyOf(); scl0 = s.scl.copyOf(); accAngle = 0f
        val frame = lastFrame ?: return
        startHit = null; startS = 0f
        if (mode == "move") {
            if (axis == -1) startHit = planeHit(frame, x, y, s.pos[1])
            else axisParam(frame, x, y, s.pos, axis)?.let { startS = it; startHit = floatArrayOf(0f, 0f, 0f) }
        }
    }

    private fun dragTo(s: Obj, x: Float, y: Float) {
        val frame = lastFrame ?: return
        when (mode) {
            "move" -> {
                val sh = startHit ?: return
                if (axis == -1) {
                    val h = planeHit(frame, x, y, pos0[1]) ?: return
                    s.pos[0] = snapV(pos0[0] + h[0] - sh[0]); s.pos[2] = snapV(pos0[2] + h[2] - sh[2])
                } else {
                    val t = axisParam(frame, x, y, pos0, axis) ?: return
                    s.pos[axis] = snapV(pos0[axis] + t - startS)
                }
            }
            "turn" -> {
                accAngle += (x - lastX) * 0.4f + (if (axis == 0 || axis == 2) (y - lastY) * 0.4f else 0f)
                val a = if (snap > 0f) (accAngle / 15f).roundToInt() * 15f else accAngle
                val ax = if (axis == -1) 1 else axis
                val q = axisQuat(if (ax == 0) 1f else 0f, if (ax == 1) 1f else 0f, if (ax == 2) 1f else 0f, a)
                s.rot = qMul(q, rot0)
            }
            "scale" -> {
                val f = exp(((x - downX) - (y - downY)) * 0.004f)
                for (k in 0..2) if (axis == -1 || axis == k) {
                    var v = scl0[k] * f
                    if (snap > 0f && s.mesh.size(k) > 1e-7f) { val d = maxOf(snap, (v * s.mesh.size(k) / snap).roundToInt() * snap); v = d / s.mesh.size(k) }
                    s.scl[k] = v.coerceIn(0.0002f, 200f)
                }
            }
        }
        applyT(s)
    }

    private fun snapV(v: Float) = if (snap > 0f) (v / snap).roundToInt() * snap else v

    // =====================================================================================================
    // DRAW tools: FREE, LINE, RECT, CIRCLE, POLY (tap points), LATHE (spin a profile)
    //   output: TUBE (round), BAR (square), SOLID (filled + raised), WALL (thick wall along the line)
    //   on the FLOOR (stage) or on a WALL plane facing you; MIRROR across X; pinch in the air = 3D tube
    // =====================================================================================================

    private val strokePts = ArrayList<FloatArray>()     // preview, stage coordinates
    private var strokeInAir = false
    private var drawTool = "free"; private var drawOut = "tube"; private var drawPlane = "floor"; private var mirror = false
    private val thicks = floatArrayOf(0.0005f, 0.001f, 0.002f, 0.004f, 0.008f, 0.015f, 0.03f, 0.06f); private var thickIdx = 3
    private val heights = floatArrayOf(0.001f, 0.002f, 0.005f, 0.01f, 0.02f, 0.05f, 0.1f, 0.3f, 1f, 2.5f); private var heightIdx = 4
    private lateinit var drawBar: View
    private val toolChips = HashMap<String, TextView>()
    private lateinit var outChip: TextView; private lateinit var thickChip: TextView; private lateinit var heightChip: TextView
    private lateinit var planeChip: TextView; private lateinit var mirrorChip: TextView

    private class DPlane(val o: FloatArray, val u: FloatArray, val n: FloatArray, val v: FloatArray)
    private var plane: DPlane? = null
    private val pathUV = ArrayList<FloatArray>()        // freehand / lathe points (u, v)
    private val polyUV = ArrayList<FloatArray>()        // POLY taps
    private var startUV: FloatArray? = null; private var curUV: FloatArray? = null

    private fun buildDrawBar(root: FrameLayout) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(10, 8, 10, 8)
            background = GradientDrawable().apply { setColor(Color.argb(175, 3, 14, 26)); cornerRadius = 30f; setStroke(2, Color.argb(120, 255, 120, 230)) } }
        fun chip(t: String, a: () -> Unit) = TextView(this).apply {
            text = t; gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.rgb(255, 190, 245)); setPadding(22, 16, 22, 16)
            background = GradientDrawable().apply { setColor(Color.argb(60, 200, 60, 180)); cornerRadius = 22f }
            setOnClickListener { SciFiSound.tap(t.hashCode()); a() }
        }.also { row.addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(4, 0, 4, 0) }) }
        for ((k, label) in listOf("free" to "✎ FREE", "line" to "／ LINE", "rect" to "▭ RECT", "circle" to "◯ CIRCLE", "poly" to "⬠ POLY", "lathe" to "⚱ LATHE"))
            toolChips[k] = chip(label) { drawTool = k; clearDraw(); if (k == "lathe" && drawPlane == "floor") drawPlane = "wall"; refreshDraw(); toolTip() }
        outChip = chip("") { drawOut = when (drawOut) { "tube" -> "bar"; "bar" -> "solid"; "solid" -> "wall"; else -> "tube" }; refreshDraw() }
        thickChip = chip("") { thickIdx = (thickIdx + 1) % thicks.size; refreshDraw() }
        heightChip = chip("") { heightIdx = (heightIdx + 1) % heights.size; refreshDraw() }
        planeChip = chip("") { drawPlane = if (drawPlane == "floor") "wall" else "floor"; clearDraw(); refreshDraw() }
        mirrorChip = chip("") { mirror = !mirror; refreshDraw() }
        chip("✓ DONE") { finishPoly(false) }
        chip("⌫ CLEAR") { clearDraw() }
        val sc = android.widget.HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false; visibility = View.GONE }
        drawBar = sc
        root.addView(sc, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply { setMargins(12, 0, 12, 36) })
        refreshDraw()
    }

    private fun refreshDraw() {
        if (!::outChip.isInitialized) return
        for ((k, c) in toolChips) (c.background as GradientDrawable).setColor(if (k == drawTool) Color.argb(210, 220, 60, 190) else Color.argb(60, 200, 60, 180))
        outChip.text = "OUT: " + mapOf("tube" to "TUBE", "bar" to "BAR", "solid" to "SOLID", "wall" to "WALL")[drawOut]
        thickChip.text = "THICK ${fmt(thicks[thickIdx])} mm"
        heightChip.text = "HEIGHT ${fmt(heights[heightIdx])} mm"
        planeChip.text = "ON: ${if (drawPlane == "floor") "FLOOR" else "WALL"}"
        mirrorChip.text = "MIRROR ${if (mirror) "ON" else "OFF"}"
        drawBar.visibility = if (mode == "draw") View.VISIBLE else View.GONE
    }

    private fun toolTip() = toast(when (drawTool) {
        "free" -> "FREE: draw with your finger"
        "line" -> "LINE: drag from start to end"
        "rect" -> "RECT: drag corner to corner"
        "circle" -> "CIRCLE: drag from the centre out"
        "poly" -> "POLY: tap points. Tap the first point to close, or ✓ DONE"
        else -> "LATHE: start on the centre line and draw half of the side shape. It spins into a vase, bottle, knob..."
    })

    private fun clearDraw() { pathUV.clear(); polyUV.clear(); startUV = null; curUV = null; strokePts.clear(); plane = null }

    private fun makePlane(frame: Frame): DPlane {
        if (drawPlane == "floor") return DPlane(floatArrayOf(0f, 0f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f))
        val z = frame.camera.pose.zAxis; var nx = z[0]; var nz = z[2]; val l = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-4f); nx /= l; nz /= l
        return DPlane(floatArrayOf(0f, 0f, 0f), floatArrayOf(nz, 0f, -nx), floatArrayOf(nx, 0f, nz), floatArrayOf(0f, 1f, 0f))
    }

    private fun uvHit(frame: Frame, x: Float, y: Float, pl: DPlane): FloatArray? {
        val r = screenRay(frame, x, y) ?: return null; val so = stageOrigin() ?: return null
        val c = floatArrayOf(so[0] + pl.o[0], so[1] + pl.o[1], so[2] + pl.o[2])
        val den = r[3] * pl.n[0] + r[4] * pl.n[1] + r[5] * pl.n[2]; if (abs(den) < 1e-5f) return null
        val t = ((c[0] - r[0]) * pl.n[0] + (c[1] - r[1]) * pl.n[1] + (c[2] - r[2]) * pl.n[2]) / den; if (t <= 0f || t > 20f) return null
        val d = floatArrayOf(r[0] + r[3] * t - c[0], r[1] + r[4] * t - c[1], r[2] + r[5] * t - c[2])
        return floatArrayOf(d[0] * pl.u[0] + d[1] * pl.u[1] + d[2] * pl.u[2], d[0] * pl.v[0] + d[1] * pl.v[1] + d[2] * pl.v[2])
    }

    /** plane (u, height along normal, v) -> stage coordinates */
    private fun pl3(pl: DPlane, u: Float, h: Float, v: Float) = floatArrayOf(
        pl.o[0] + u * pl.u[0] + h * pl.n[0] + v * pl.v[0], pl.o[1] + u * pl.u[1] + h * pl.n[1] + v * pl.v[1], pl.o[2] + u * pl.u[2] + h * pl.n[2] + v * pl.v[2])

    private fun snapUV(p: FloatArray) = floatArrayOf(snapV(p[0]), snapV(p[1]))

    private fun shapeUV(): List<FloatArray> {
        val a = startUV ?: return emptyList(); val b = curUV ?: return listOf(a)
        return when (drawTool) {
            "line" -> listOf(a, b)
            "rect" -> listOf(a, floatArrayOf(b[0], a[1]), b, floatArrayOf(a[0], b[1]))
            "circle" -> { val r = maxOf(snapV(hypot(b[0] - a[0], b[1] - a[1])), 0.001f)
                (0 until 72).map { val t = 2 * Math.PI * it / 72; floatArrayOf(a[0] + r * kotlin.math.cos(t).toFloat(), a[1] + r * kotlin.math.sin(t).toFloat()) } }
            else -> emptyList()
        }
    }

    private fun preview(uv: List<FloatArray>, closed: Boolean) {
        val pl = plane ?: return
        strokePts.clear(); uv.forEach { strokePts += pl3(pl, it[0], 0.001f, it[1]) }
        if (closed && uv.size > 2) strokePts += pl3(pl, uv[0][0], 0.001f, uv[0][1])
    }

    private fun drawDown(x: Float, y: Float) {
        val frame = lastFrame ?: return
        if (drawTool != "poly" || plane == null) plane = makePlane(frame)
        val uv = uvHit(frame, x, y, plane!!) ?: return
        when (drawTool) {
            "free", "lathe" -> { pathUV.clear(); pathUV += uv; preview(pathUV, false) }
            "line", "rect", "circle" -> { startUV = snapUV(uv); curUV = null }
        }
    }

    private fun drawMove(x: Float, y: Float) {
        val frame = lastFrame ?: return; val pl = plane ?: return
        val uv = uvHit(frame, x, y, pl) ?: return
        when (drawTool) {
            "free", "lathe" -> { val l = pathUV.lastOrNull(); if (l == null || hypot(uv[0] - l[0], uv[1] - l[1]) > 0.002f) { pathUV += uv; preview(pathUV, false) } }
            "line", "rect", "circle" -> if (startUV != null) { curUV = snapUV(uv); preview(shapeUV(), drawTool != "line") }
        }
    }

    private fun drawUp(x: Float, y: Float, tap: Boolean) {
        val frame = lastFrame ?: return
        when (drawTool) {
            "poly" -> if (tap) {
                val pl = plane ?: makePlane(frame).also { plane = it }
                val uv = snapUV(uvHit(frame, x, y, pl) ?: return)
                if (polyUV.size >= 3 && hypot(uv[0] - polyUV[0][0], uv[1] - polyUV[0][1]) < maxOf(0.012f, snap * 1.5f)) { finishPoly(true); return }
                polyUV += uv; preview(polyUV, false); SciFiSound.tap(polyUV.size)
            }
            "free", "lathe" -> {
                if (tap || pathUV.size < 3) { clearDraw(); select(pickObj(x, y)); return }
                val pts = smoothUV(resampleUV(pathUV, 0.003f))
                val closed = drawTool == "free" && hypot(pts.first()[0] - pts.last()[0], pts.first()[1] - pts.last()[1]) < 0.025f && pts.size > 8
                build(if (closed) pts.dropLast(1) else pts, closed)
            }
            else -> {
                if (startUV == null || curUV == null || tap) { clearDraw(); if (tap) select(pickObj(x, y)); return }
                build(shapeUV(), drawTool != "line")
            }
        }
    }

    private fun finishPoly(closedTap: Boolean) {
        if (drawTool != "poly" || polyUV.size < 2) { toast("Tap at least 2 points"); return }
        build(polyUV.toList(), closedTap || (drawOut == "solid" && polyUV.size >= 3))
    }

    /** Turn the drawn line into a 3D object. */
    private fun build(uvIn: List<FloatArray>, closed: Boolean) {
        val pl = plane ?: return
        val th = thicks[thickIdx]; val ht = heights[heightIdx]
        fun one(uv: List<FloatArray>): Mesh? {
            if (drawTool == "lathe") {
                val a = uv.first(); val prof = uv.map { floatArrayOf(abs(it[0] - a[0]), it[1]) }
                val m = Shapes.lathe(prof) ?: return null
                return mapMesh(m) { p -> pl3(pl, a[0] + p[0], p[2], p[1]) } // axis = plane's up (v)
            }
            return when (drawOut) {
                "tube", "bar" -> {
                    val lift = if (drawPlane == "floor") th / 2f else 0f
                    val path = (if (closed) uv + listOf(uv.first()) else uv).map { pl3(pl, it[0], lift, it[1]) }
                    Shapes.tube(path, th / 2f, if (drawOut == "bar") 4 else 16)
                }
                "solid" -> {
                    if (uv.size < 3) return null
                    val m = Shapes.prism(uv, ht) ?: return null
                    mapMesh(m) { p -> pl3(pl, p[0], p[1], p[2]) }
                }
                else -> { // wall: a thick wall following the line
                    val path = resampleUV(if (closed) uv + listOf(uv.first()) else uv, maxOf(th * 2f, 0.005f)).let { if (drawTool == "free") it else (if (closed) uv + listOf(uv.first()) else uv) }
                    val parts = ArrayList<Mesh>()
                    for (i in 0 until path.size - 1) {
                        val a = path[i]; val b = path[i + 1]; val dx = b[0] - a[0]; val dy = b[1] - a[1]; val l = hypot(dx, dy); if (l < 1e-5f) continue
                        val ux = dx / l; val uy = dy / l; val nx = -uy * th / 2f; val ny = ux * th / 2f; val e = th / 2f
                        val a2 = floatArrayOf(a[0] - ux * e, a[1] - uy * e); val b2 = floatArrayOf(b[0] + ux * e, b[1] + uy * e)
                        Shapes.prism(listOf(floatArrayOf(a2[0] + nx, a2[1] + ny), floatArrayOf(b2[0] + nx, b2[1] + ny), floatArrayOf(b2[0] - nx, b2[1] - ny), floatArrayOf(a2[0] - nx, a2[1] - ny)), ht)?.let { parts += it }
                    }
                    if (parts.isEmpty()) null else mapMesh(Shapes.merge(parts)) { p -> pl3(pl, p[0], p[1], p[2]) }
                }
            }
        }
        val meshes = listOfNotNull(one(uvIn), if (mirror) one(uvIn.map { floatArrayOf(-it[0], it[1]) }) else null)
        clearDraw()
        if (meshes.isEmpty() || meshes.all { it.triangles == 0 }) { toast("Could not make a shape from that"); return }
        val (m, c) = Shapes.merge(meshes).centred()
        val name = when { drawTool == "lathe" -> "Lathe"; else -> mapOf("tube" to "Tube", "bar" to "Bar", "solid" to "Solid", "wall" to "Wall")[drawOut] ?: "Shape" }
        addObj(name, m, floatArrayOf(1f, 1f, 1f), c)
    }

    /** Map mesh points through f (positions) and the same linear map for normals. */
    private fun mapMesh(m: Mesh, f: (FloatArray) -> FloatArray): Mesh {
        val p = FloatArray(m.pos.size); val n = FloatArray(m.nor.size)
        val o = f(floatArrayOf(0f, 0f, 0f))
        for (i in 0 until m.pos.size / 3) {
            f(floatArrayOf(m.pos[i * 3], m.pos[i * 3 + 1], m.pos[i * 3 + 2])).copyInto(p, i * 3)
            val q = f(floatArrayOf(m.nor[i * 3], m.nor[i * 3 + 1], m.nor[i * 3 + 2]))
            n[i * 3] = q[0] - o[0]; n[i * 3 + 1] = q[1] - o[1]; n[i * 3 + 2] = q[2] - o[2]
        }
        return Mesh(p, n)
    }

    private fun resampleUV(p: List<FloatArray>, step: Float) = resample(p.map { floatArrayOf(it[0], 0f, it[1]) }, step).map { floatArrayOf(it[0], it[2]) }
    private fun smoothUV(p: List<FloatArray>) = smooth(p.map { floatArrayOf(it[0], 0f, it[1]) }).map { floatArrayOf(it[0], it[2]) }

    // ---- 3D tube in the air (pinch)
    private fun addStrokePoint(p: FloatArray) {
        val last = strokePts.lastOrNull()
        if (last == null || dist(last, p) > 0.003f) strokePts += p
    }

    private fun finishAir() {
        val pts = smooth(resample(strokePts.toList(), 0.004f)); strokePts.clear()
        if (pts.size < 3) return
        val th = thicks[thickIdx]
        val parts = listOfNotNull(Shapes.tube(pts, th / 2f, if (drawOut == "bar") 4 else 16),
            if (mirror) Shapes.tube(pts.map { floatArrayOf(-it[0], it[1], it[2]) }, th / 2f, if (drawOut == "bar") 4 else 16) else null)
        if (parts.isEmpty()) return
        val (m, c) = Shapes.merge(parts).centred()
        addObj("Air tube", m, floatArrayOf(1f, 1f, 1f), c)
    }

    private fun dist(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))

    private fun resample(p: List<FloatArray>, step: Float): List<FloatArray> {
        if (p.size < 2) return p
        val out = arrayListOf(p[0]); var carry = 0f
        for (i in 1 until p.size) {
            val a = p[i - 1]; val b = p[i]; val l = dist(a, b); var t = step - carry
            while (t <= l) { val f = t / l; out += floatArrayOf(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f); t += step }
            carry = l - (t - step)
        }
        if (dist(out.last(), p.last()) > step * 0.3f) out += p.last()
        return out
    }

    private fun smooth(p: List<FloatArray>): List<FloatArray> {
        if (p.size < 5) return p
        return p.indices.map { i -> if (i == 0 || i == p.size - 1) p[i] else {
            val lo = maxOf(0, i - 2); val hi = minOf(p.size - 1, i + 2); val n = hi - lo + 1
            floatArrayOf((lo..hi).sumOf { p[it][0].toDouble() }.toFloat() / n, (lo..hi).sumOf { p[it][1].toDouble() }.toFloat() / n, (lo..hi).sumOf { p[it][2].toDouble() }.toFloat() / n) } }
    }

    // =====================================================================================================
    // Hand (one hand): pinch near an object = grab and move it in 3D; in DRAW, pinch = draw a tube in the air
    // =====================================================================================================

    private var pinched = false; private var grabDist = 0f; private var grabOff = FloatArray(3)

    private fun onHand(pts: List<PointF>?, g: HandGesture) {
        if (pts == null) { overlay.finger = null; if (pinched) endPinch(); return }
        val palm = hypot(pts[0].x - pts[9].x, pts[0].y - pts[9].y).coerceAtLeast(1f)
        val r = hypot(pts[4].x - pts[8].x, pts[4].y - pts[8].y) / palm
        val pp = PointF((pts[4].x + pts[8].x) / 2, (pts[4].y + pts[8].y) / 2)
        overlay.finger = if (r < 0.45f) pp else pts[8]; overlay.pinching = pinched
        val frame = lastFrame ?: return; val o = stageOrigin() ?: return
        if (!pinched && r < 0.28f) {
            pinched = true
            if (mode == "draw") { strokePts.clear(); strokeInAir = true; grabDist = camDist(frame, o, floatArrayOf(0f, 0.05f, 0f)) }
            else {
                val vp = vpMatrix(frame)
                val near = objs.mapNotNull { ob -> project(vp, o[0] + ob.pos[0], o[1] + ob.pos[1], o[2] + ob.pos[2])?.let { ob to hypot(it.x - pp.x, it.y - pp.y) } }
                    .filter { it.second < 220f }.minByOrNull { it.second }?.first
                if (near != null) {
                    select(near); pushUndo()
                    grabDist = camDist(frame, o, near.pos)
                    val hp = rayAt(frame, pp.x, pp.y, grabDist) ?: return
                    grabOff = floatArrayOf(near.pos[0] - hp[0], near.pos[1] - hp[1], near.pos[2] - hp[2])
                } else pinched = false
            }
        } else if (pinched && r > 0.45f) endPinch()
        else if (pinched) {
            val hp = rayAt(frame, pp.x, pp.y, grabDist) ?: return
            if (mode == "draw") addStrokePoint(hp)
            else sel?.let { s ->
                for (k in 0..2) if (axis == -1 || axis == k) {
                    val t = hp[k] + grabOff[k]; s.pos[k] = snapV(s.pos[k] + (t - s.pos[k]) * 0.5f)
                }
                applyT(s)
            }
        }
    }

    private fun endPinch() { pinched = false; overlay.pinching = false; if (mode == "draw" && strokeInAir && strokePts.size >= 3) finishAir() else if (mode == "draw" && strokeInAir) strokePts.clear() }

    private fun camDist(frame: Frame, o: FloatArray, local: FloatArray): Float {
        val c = frame.camera.pose
        return sqrt((o[0] + local[0] - c.tx()).let { it * it } + (o[1] + local[1] - c.ty()).let { it * it } + (o[2] + local[2] - c.tz()).let { it * it }).coerceIn(0.15f, 4f)
    }

    /** Point along the screen ray at a distance, in stage coordinates. */
    private fun rayAt(frame: Frame, x: Float, y: Float, d: Float): FloatArray? {
        val r = screenRay(frame, x, y) ?: return null; val o = stageOrigin() ?: return null
        return floatArrayOf(r[0] + r[3] * d - o[0], r[1] + r[4] * d - o[1], r[2] + r[5] * d - o[2])
    }

    // =====================================================================================================
    // Picking and geometry helpers (stage coordinates = world minus stage origin, no rotation)
    // =====================================================================================================

    private fun toStage(o: Obj, l: FloatArray): FloatArray {
        val r = qRot(o.rot, floatArrayOf(l[0] * o.scl[0], l[1] * o.scl[1], l[2] * o.scl[2]))
        return floatArrayOf(r[0] + o.pos[0], r[1] + o.pos[1], r[2] + o.pos[2])
    }

    private fun pickObj(x: Float, y: Float): Obj? {
        val frame = lastFrame ?: return null; val r = screenRay(frame, x, y) ?: return null; val so = stageOrigin() ?: return null
        var best: Obj? = null; var bestT = Float.MAX_VALUE
        for (o in objs) {
            val inv = qInv(o.rot)
            val p = qRot(inv, floatArrayOf(r[0] - so[0] - o.pos[0], r[1] - so[1] - o.pos[1], r[2] - so[2] - o.pos[2]))
            val d = qRot(inv, floatArrayOf(r[3], r[4], r[5]))
            for (k in 0..2) { val s = o.scl[k].coerceAtLeast(1e-6f); p[k] /= s; d[k] /= s }
            var t0 = -Float.MAX_VALUE; var t1 = Float.MAX_VALUE; var ok = true
            val pad = 0.08f
            for (k in 0..2) {
                val lo = o.mesh.min[k] - pad * o.mesh.size(k).coerceAtLeast(1e-4f); val hi = o.mesh.max[k] + pad * o.mesh.size(k).coerceAtLeast(1e-4f)
                if (abs(d[k]) < 1e-9f) { if (p[k] < lo || p[k] > hi) { ok = false; break } }
                else { var a = (lo - p[k]) / d[k]; var b = (hi - p[k]) / d[k]; if (a > b) { val tt = a; a = b; b = tt }; t0 = maxOf(t0, a); t1 = minOf(t1, b); if (t0 > t1) { ok = false; break } }
            }
            if (ok && t1 > 0 && t0 < bestT) { bestT = t0; best = o }
        }
        return best
    }

    /** Where the screen ray meets the horizontal plane at stage height h (stage coordinates). */
    private fun planeHit(frame: Frame, x: Float, y: Float, h: Float): FloatArray? {
        val r = screenRay(frame, x, y) ?: return null; val o = stageOrigin() ?: return null
        if (abs(r[4]) < 1e-5f) return null
        val t = (o[1] + h - r[1]) / r[4]; if (t <= 0f || t > 20f) return null
        return floatArrayOf(r[0] + r[3] * t - o[0], h, r[2] + r[5] * t - o[2])
    }

    /** Position along a stage axis through p closest to the screen ray. */
    private fun axisParam(frame: Frame, x: Float, y: Float, p: FloatArray, k: Int): Float? {
        val r = screenRay(frame, x, y) ?: return null; val o = stageOrigin() ?: return null
        val a = floatArrayOf(if (k == 0) 1f else 0f, if (k == 1) 1f else 0f, if (k == 2) 1f else 0f)
        val w0 = floatArrayOf(o[0] + p[0] - r[0], o[1] + p[1] - r[1], o[2] + p[2] - r[2])
        val b = a[0] * r[3] + a[1] * r[4] + a[2] * r[5]
        val d = a[0] * w0[0] + a[1] * w0[1] + a[2] * w0[2]; val e = r[3] * w0[0] + r[4] * w0[1] + r[5] * w0[2]
        val den = 1f - b * b; if (den < 1e-4f) return null
        return p[k] + (b * e - d) / den
    }

    private fun surfaceHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = frame.hitTest(x, y)
        return hits.firstOrNull { h -> val t = h.trackable; t is Plane && t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(h.hitPose) && t.type != Plane.Type.VERTICAL }
            ?: hits.firstOrNull { h -> val t = h.trackable; t is DepthPoint || (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL) }
    }

    private fun vpMatrix(frame: Frame): FloatArray {
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16)
        frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.02f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0); return vp
    }

    private fun project(vp: FloatArray, x: Float, y: Float, z: Float): PointF? {
        val o = FloatArray(4); Matrix.multiplyMV(o, 0, vp, 0, floatArrayOf(x, y, z, 1f), 0)
        if (o[3] <= 0.01f) return null
        return PointF((o[0] / o[3] * 0.5f + 0.5f) * sceneView.width, (1f - (o[1] / o[3] * 0.5f + 0.5f)) * sceneView.height)
    }

    private fun screenRay(frame: Frame, x: Float, y: Float): FloatArray? {
        val inv = FloatArray(16); if (!Matrix.invertM(inv, 0, vpMatrix(frame), 0)) return null
        val nx = 2f * x / sceneView.width - 1f; val ny = 1f - 2f * y / sceneView.height
        fun un(z: Float): FloatArray { val o = FloatArray(4); Matrix.multiplyMV(o, 0, inv, 0, floatArrayOf(nx, ny, z, 1f), 0); return floatArrayOf(o[0] / o[3], o[1] / o[3], o[2] / o[3]) }
        val a = un(-1f); val b = un(1f)
        val d = floatArrayOf(b[0] - a[0], b[1] - a[1], b[2] - a[2]); val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
        return floatArrayOf(a[0], a[1], a[2], d[0] / l, d[1] / l, d[2] / l)
    }

    private fun axisQuat(x: Float, y: Float, z: Float, deg: Float): FloatArray {
        val h = Math.toRadians(deg / 2.0); val s = kotlin.math.sin(h).toFloat()
        return floatArrayOf(x * s, y * s, z * s, kotlin.math.cos(h).toFloat())
    }

    private fun qMul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2])
    private fun qInv(q: FloatArray) = floatArrayOf(-q[0], -q[1], -q[2], q[3])
    private fun qRot(q: FloatArray, v: FloatArray): FloatArray {
        val r = qMul(qMul(q, floatArrayOf(v[0], v[1], v[2], 0f)), qInv(q)); return floatArrayOf(r[0], r[1], r[2])
    }

    // =====================================================================================================
    // SAVE (STL / GLB) and OPEN (STL / OBJ)
    // =====================================================================================================

    private fun bakedParts(): List<Exporter.Part> = objs.map { o ->
        val n = o.mesh.pos.size / 3; val p = FloatArray(n * 3); val nn = FloatArray(n * 3)
        for (i in 0 until n) {
            val w = toStage(o, floatArrayOf(o.mesh.pos[i * 3], o.mesh.pos[i * 3 + 1], o.mesh.pos[i * 3 + 2]))
            w.copyInto(p, i * 3)
            val nv = qRot(o.rot, floatArrayOf(o.mesh.nor[i * 3] / o.scl[0], o.mesh.nor[i * 3 + 1] / o.scl[1], o.mesh.nor[i * 3 + 2] / o.scl[2]))
            val l = sqrt(nv[0] * nv[0] + nv[1] * nv[1] + nv[2] * nv[2]).coerceAtLeast(1e-9f)
            nn[i * 3] = nv[0] / l; nn[i * 3 + 1] = nv[1] / l; nn[i * 3 + 2] = nv[2] / l
        }
        val m = mats[o.mat]; Exporter.Part(o.name, p, nn, m.rgb, m.metal, m.rough, m.emissive)
    }

    private fun exportMenu() {
        if (objs.isEmpty()) return toast("Nothing to save yet")
        val opts = arrayOf("STL • 3D print / CNC (mm)", "GLB • AR, Blender, web (with colours)", "Both")
        android.app.AlertDialog.Builder(this).setTitle("Save design to Downloads/3D Universe").setItems(opts) { _, i ->
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
            Thread {
                try {
                    val parts = bakedParts(); val saved = ArrayList<String>()
                    if (i == 0 || i == 2) saved += saveDownload("design_$stamp.stl", Exporter.stl(parts))
                    if (i == 1 || i == 2) saved += saveDownload("design_$stamp.glb", Exporter.glb(parts))
                    runOnUiThread { toast("Saved: ${saved.joinToString(", ")}"); SciFiSound.open() }
                } catch (e: Exception) { Log.e(TAG, "save", e); runOnUiThread { toast("Save failed: ${e.message}") } }
            }.start()
        }.show()
    }

    private fun saveDownload(name: String, data: ByteArray): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/3D Universe")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw java.io.IOException("cannot create file")
            contentResolver.openOutputStream(uri)!!.use { it.write(data) }
            return "Download/3D Universe/$name"
        }
        val f = java.io.File(getExternalFilesDir(null), name); f.writeBytes(data); return f.path
    }

    private fun importFile(uri: Uri) {
        if (stage == null) return toast("First tap a floor or table to set your stage")
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "model"
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw java.io.IOException("cannot read")
                val pn = MeshImport.parseMesh(name, bytes)
                runOnUiThread {
                    if (pn == null) { toast("Open STL or OBJ to edit. GLB editing comes in a later stage"); return@runOnUiThread }
                    var mesh = Mesh(pn.first, pn.second)
                    val big = maxOf(mesh.size(0), mesh.size(1), mesh.size(2))
                    val unit = if (big > 5f) 0.001f else 1f                       // STL in mm -> metres
                    // files are usually Z-up: turn to Y-up
                    val p = FloatArray(mesh.pos.size); val n = FloatArray(mesh.nor.size)
                    for (i in 0 until mesh.pos.size / 3) {
                        p[i * 3] = mesh.pos[i * 3] * unit; p[i * 3 + 1] = mesh.pos[i * 3 + 2] * unit; p[i * 3 + 2] = -mesh.pos[i * 3 + 1] * unit
                        n[i * 3] = mesh.nor[i * 3]; n[i * 3 + 1] = mesh.nor[i * 3 + 2]; n[i * 3 + 2] = -mesh.nor[i * 3 + 1]
                    }
                    mesh = Mesh(p, n).centred().first
                    addObj(name.substringBeforeLast('.'), mesh, floatArrayOf(1f, 1f, 1f))
                    sel?.let { s -> s.pos[1] = -mesh.min[1]; applyT(s) }
                    toast("$name: ${fmt(mesh.size(0))} × ${fmt(mesh.size(1))} × ${fmt(mesh.size(2))} mm")
                }
            } catch (e: Exception) { Log.e(TAG, "open", e); runOnUiThread { toast("Can't open $name") } }
        }.start()
    }

    // =====================================================================================================
    // Misc
    // =====================================================================================================

    private inner class Repeat(private val a: () -> Unit) : View.OnTouchListener {
        private val r = object : Runnable { override fun run() { a(); main.postDelayed(this, 60) } }
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { a(); main.postDelayed(r, 350) }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> main.removeCallbacks(r) }
            return true
        }
    }

    private fun installCrashLogger() {
        val file = java.io.File(filesDir, "last_crash.txt")
        if (file.exists()) {
            val t = file.readText(); file.delete()
            android.app.AlertDialog.Builder(this).setTitle("3D Universe closed last time").setMessage("Send this to Claude:\n\n" + t.take(3000))
                .setPositiveButton("Copy") { _, _ -> (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("crash", t)) }
                .setNegativeButton("Close", null).show()
        }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e -> try { file.writeText("thread=${th.name}\n" + Log.getStackTraceString(e)) } catch (_: Exception) {}; prev?.uncaughtException(th, e) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() { hands?.close(); super.onDestroy() }

    companion object { private const val TAG = "3DU" }
}
