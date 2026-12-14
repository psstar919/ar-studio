package com.pacificsystems.universe3d.ar

import android.Manifest
import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.Surface
import android.view.TextureView
import rikka.shizuku.Shizuku
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Direction
import io.github.sceneview.math.Position
import io.github.sceneview.math.Scale
import io.github.sceneview.math.Size
import io.github.sceneview.node.ImageNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.node.Node
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * 3D Universe v2 — Step 1
 *  Intro -> camera world -> show palm(s): calibrate + link -> circular palm menu.
 *  3D VIEWER: open any 3D model (GLB, GLTF, STL, OBJ), video or photo from your files and place it anywhere.
 *  VISION: scan the room around you in 3D (depth + point cloud).
 *  Placed things are locked to the real world. Move / rotate 360 / scale with hand or touch. Lock to keep them fixed.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var sceneView: ARSceneView
    private lateinit var palmLink: PalmLinkView
    private lateinit var vision: VisionView
    private lateinit var hint: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var lockBtn: TextView
    private lateinit var mediaHost: FrameLayout
    private var hands: HandTracker? = null
    private val main = Handler(Looper.getMainLooper())

    private class Item(val anchorNode: AnchorNode, val node: Node, val kind: String, val wM: Float = 0f, val hM: Float = 0f,
                       val player: MediaPlayer? = null, val shot: Bitmap? = null, val tv: android.view.TextureView? = null) {
        var locked = false
    }
    private val items = mutableListOf<Item>()
    private var selected: Item? = null
    private var lastFrame: Frame? = null
    private var pendingFile: Pair<String, Uri>? = null      // picked, waiting for you to choose where
    private var visionOn = false
    private var depthOn = true
    private lateinit var synth: SynthBank
    private lateinit var music: MusicView
    private lateinit var keyboard: HoloKeyboardView
    private lateinit var joystick: JoystickView
    private var pendingHolo: String? = null
    private var noteText = ""
    private var timerRunning = false; private var timerStart = 0L; private var timerAccum = 0L

    // ---- real apps inside (through Shizuku)
    private class AppWin(val entry: AppBridge.AppEntry, val tv: TextureView, val frame: Bitmap, val canvas: Canvas) {
        var vd: VirtualDisplay? = null; var displayId = -1; var typed = ""
    }
    private val appWins = LinkedHashMap<Item, AppWin>()
    private var pendingApp: AppBridge.AppEntry? = null
    private var focusedApp: Item? = null
    private var appTouch: Item? = null; private var appDownUV = floatArrayOf(0f, 0f)
    private var appBar = false; private var barU = 0f
    private val APP_W = 600; private val APP_H = 1200; private val APP_BAR = 84; private val APP_DPI = 260
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, r ->
        main.post { if (r == PackageManager.PERMISSION_GRANTED) chooseApp() else toast("Shizuku permission is needed for APPS") }
    }

    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) setup() else { toast("Camera permission is needed"); finish() }
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { onFilePicked(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) setup()
        else camPerm.launch(Manifest.permission.CAMERA)
    }

    private fun setup() {
        try { setupInner() } catch (e: Throwable) {
            Log.e(TAG, "setup failed", e)
            setContentView(android.widget.ScrollView(this).apply { addView(TextView(this@MainActivity).apply {
                setTextColor(Color.WHITE); setPadding(40, 120, 40, 40); text = "3D Universe could not start. Send this to Claude:\n\n" + Log.getStackTraceString(e).take(2500) }) })
        }
    }

    // =====================================================================================================
    // UI
    // =====================================================================================================

    private fun setupInner() {
        val root = FrameLayout(this)
        mediaHost = FrameLayout(this)                       // hidden players for videos (behind the AR view)
        root.addView(mediaHost, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        sceneView = ARSceneView(this)
        root.addView(sceneView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        vision = VisionView(this).apply { visibility = View.GONE }
        root.addView(vision, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val touchLayer = View(this).apply { setOnTouchListener { _, e -> try { onTouch(e) } catch (ex: Exception) { Log.e(TAG, "touch", ex); true } } }
        root.addView(touchLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        synth = SynthBank(this)
        music = MusicView(this, synth) { music.visibility = View.GONE }.apply { visibility = View.GONE }
        root.addView(music, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        joystick = JoystickView(this).apply { visibility = View.GONE }
        root.addView(joystick, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        keyboard = HoloKeyboardView(this) { k -> onKey(k) }
        root.addView(keyboard, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (_: Throwable) {}
        AppBridge.onError = { msg -> main.post { toast(msg) } }

        palmLink = PalmLinkView(this) { b -> onMenuButton(b) }
        root.addView(palmLink, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        hint = TextView(this).apply {
            setTextColor(Color.rgb(130, 235, 255)); textSize = 15f; gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 0f, Color.BLACK); setPadding(30, 80, 30, 20)
        }
        root.addView(hint, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.argb(160, 2, 16, 26)); setPadding(10, 6, 10, 6)
            visibility = View.GONE
        }
        fun btn(t: String, repeat: Boolean = true, a: () -> Unit) = TextView(this).apply {
            text = t; textSize = 22f; setTextColor(Color.rgb(130, 235, 255)); setPadding(26, 14, 26, 14)
            if (repeat) setOnTouchListener(Repeat(a)) else setOnClickListener { a() }
        }.also { toolbar.addView(it) }
        btn("⟲") { rotate(0f, 10f) }; btn("⟳") { rotate(0f, -10f) }
        btn("⤒") { rotate(-10f, 0f) }; btn("⤓") { rotate(10f, 0f) }
        btn("－") { scale(0.94f) }; btn("＋") { scale(1.06f) }
        lockBtn = btn("🔓", repeat = false) { toggleLock() }
        btn("🗑", repeat = false) { removeSelected() }
        root.addView(toolbar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(0, 0, 0, 40) })

        val intro = IntroView(this) { }
        root.addView(intro, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        intro.postDelayed({ root.removeView(intro) }, 3300)
        setContentView(root)

        configureAr()
        hands = HandTracker(this) { pts, g -> runOnUiThread { try { onHand(pts, g) } catch (e: Exception) { Log.e(TAG, "hand", e) } } }
        startRefresh()
    }

    private fun configureAr() = with(sceneView) {
        planeRenderer.isEnabled = true
        planeRenderer.isVisible = false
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
    // Per frame
    // =====================================================================================================

    private var frameNo = 0
    private fun onFrame(frame: Frame) {
        lastFrame = frame; frameNo++
        sceneView.cameraStream?.let { if (it.isDepthOcclusionEnabled != depthOn) it.isDepthOcclusionEnabled = depthOn }
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        hint.text = when {
            !tracking -> "Move the phone slowly to scan the room"
            pendingFile != null || pendingHolo != null || pendingApp != null -> "Tap where to put it  •  on a surface, or empty space = in the air"
            gameMode == "gravity" -> "GRAVITY: tap to throw orbs"
            gameMode == "blocks" -> "BUILDER: tap a surface to build, tap a block to stack on it"
            gameMode == "race" -> "RACER: drive with the stick, hold BOOST"
            gameMode == "ttt" -> if (board == null) "LOGIC: tap a table to place the board" else "LOGIC: tap a square. You are X"
            !palmLink.linked -> ""
            else -> ""
        }
        hands?.let { h ->
            if (h.isReady) {
                val o = FloatArray(6)
                frame.transformCoordinates2d(Coordinates2d.IMAGE_NORMALIZED, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), Coordinates2d.VIEW, o)
                h.origin = PointF(o[0], o[1]); h.axisX = PointF(o[2] - o[0], o[3] - o[1]); h.axisY = PointF(o[4] - o[0], o[5] - o[1])
                try { h.submit(frame.acquireCameraImage()) } catch (_: Exception) {}
            }
        }
        if (visionOn && tracking && frameNo % 3 == 0) scanDepth(frame)
    }

    // =====================================================================================================
    // Palm menu buttons
    // =====================================================================================================

    private fun onMenuButton(b: String) {
        when (b) {
            "3D VIEWER" -> pickFile.launch(arrayOf("*/*"))
            "VISION" -> toggleVision()
            "MUSIC" -> music.visibility = if (music.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            "GAMES" -> chooseGame()
            "HOLO" -> chooseHolo()
            "KEYBOARD" -> { if (keyboard.isOpen) keyboard.close() else { keyboard.open(); if (keyboard.preview.isEmpty()) keyboard.preview = noteText } }
            "SETTINGS" -> settings()
            "APPS" -> openApps()
            "CLOSE" -> {}
        }
    }

    // =====================================================================================================
    // VISION: 3D scan of the surroundings
    // =====================================================================================================

    private fun toggleVision() {
        visionOn = !visionOn
        vision.visibility = if (visionOn) View.VISIBLE else View.GONE
        if (!visionOn) vision.clear()
        toast(if (visionOn) "Vision scan ON: move the phone around the room" else "Vision scan OFF")
    }

    private var depthBmp: Bitmap? = null; private var depthPx = IntArray(0)
    private fun scanDepth(frame: Frame) {
        val img = try { frame.acquireDepthImage16Bits() } catch (e: Exception) { return }
        try {
            val w = img.width; val h = img.height
            val plane = img.planes[0]; val buf = plane.buffer.order(ByteOrder.LITTLE_ENDIAN); val rs = plane.rowStride
            if (depthPx.size != w * h) { depthPx = IntArray(w * h); depthBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
            val intr = frame.camera.textureIntrinsics
            val fl = intr.focalLength; val pp = intr.principalPoint; val dims = intr.imageDimensions
            val sx = w.toFloat() / dims[0]; val sy = h.toFloat() / dims[1]
            val fx = fl[0] * sx; val fy = fl[1] * sy; val cx = pp[0] * sx; val cy = pp[1] * sy
            val pose = frame.camera.pose
            val p = FloatArray(3); val out = FloatArray(3)
            for (v in 0 until h) for (u in 0 until w) {
                val mm = buf.getShort(v * rs + u * 2).toInt() and 0xFFFF
                val d = mm / 1000f
                val col = heat(d)
                depthPx[v * w + u] = if (mm == 0) 0 else col
                // add every 6th pixel to the 3D cloud
                if (mm in 200..6000 && u % 6 == 0 && v % 6 == 0) {
                    p[0] = (u - cx) / fx * d; p[1] = -(v - cy) / fy * d; p[2] = -d
                    pose.transformPoint(p, 0, out, 0)
                    vision.addPoint(out[0], out[1], out[2], col)
                }
            }
            depthBmp!!.setPixels(depthPx, 0, w, 0, 0, w, h)
            val o = FloatArray(6)
            frame.transformCoordinates2d(Coordinates2d.TEXTURE_NORMALIZED, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f), Coordinates2d.VIEW, o)
            vision.depthMatrix.setPolyToPoly(floatArrayOf(0f, 0f, w.toFloat(), 0f, 0f, h.toFloat()), 0, o, 0, 3)
            vision.depthBitmap = depthBmp
            val view = FloatArray(16); val proj = FloatArray(16)
            frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
            Matrix.multiplyMM(vision.vp, 0, proj, 0, view, 0); vision.hasVp = true
        } finally { img.close() }
    }

    /** near = red/orange, mid = green/cyan, far = blue/violet */
    private fun heat(d: Float): Int {
        val t = ((d - 0.3f) / 4f).coerceIn(0f, 1f)
        val r = (255 * (1 - t) * (1 - t)).toInt(); val g = (255 * 4 * t * (1 - t)).toInt(); val b = (255 * sqrt(t)).toInt()
        return Color.argb(200, r, g.coerceAtMost(255), b)
    }

    // =====================================================================================================
    // 3D VIEWER: open any file and place it
    // =====================================================================================================

    private fun onFilePicked(uri: Uri) {
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "file"
        pendingFile = name to uri
        sceneView.planeRenderer.isVisible = true
        toast("$name ready: tap where you want it")
    }

    private fun placePending(x: Float, y: Float) {
        val (name, uri) = pendingFile ?: return
        val frame = lastFrame ?: return; val session = sceneView.session ?: return
        val hit = surfaceHit(frame, x, y)
        val pose = hit?.let { h ->
            val n = h.hitPose.yAxis
            if (abs(n[1]) < 0.5f) uprightPose(h.hitPose.translation, n)                                   // wall: stand flat on it
            else Pose.makeTranslation(h.hitPose.tx(), h.hitPose.ty(), h.hitPose.tz())                     // floor / table
        } ?: run {                                                                                         // empty space: 1 m in front, in the air
            val ray = screenRay(frame, x, y) ?: return
            val pos = floatArrayOf(ray[0] + ray[3], ray[1] + ray[4], ray[2] + ray[5])
            uprightPose(pos, floatArrayOf(-ray[3], 0f, -ray[5]))
        }
        val anchor = try { session.createAnchor(pose) } catch (e: Exception) { toast("Could not place here"); return }
        val an = AnchorNode(sceneView.engine, anchor).apply {
            visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED); isEditable = false; isPositionEditable = false
        }
        sceneView.addChildNode(an)
        val lower = name.lowercase()
        val mime = contentResolver.getType(uri) ?: ""
        val item = try {
            when {
                mime.startsWith("video") || lower.matches(Regex(".*\\.(mp4|mkv|webm|mov|3gp)$")) -> makeVideo(an, uri)
                mime.startsWith("image") || lower.matches(Regex(".*\\.(png|jpe?g|webp|bmp|gif)$")) -> makeImage(an, uri)
                else -> makeModel(an, name, uri)
            }
        } catch (e: Exception) { Log.e(TAG, "open file", e); null }
        if (item == null) { sceneView.removeChildNode(an); anchor.detach(); toast("Can't open $name"); return }
        items += item; select(item)
        pendingFile = null
        sceneView.planeRenderer.isVisible = false
        SciFiSound.tap(2)
    }

    private fun makeModel(an: AnchorNode, name: String, uri: Uri): Item? {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val glb = MeshImport.toGlb(name, bytes) ?: return null
        val buf = ByteBuffer.allocateDirect(glb.size).order(ByteOrder.nativeOrder()).put(glb).also { it.rewind() }
        val inst = sceneView.modelLoader.createModelInstance(buf)
        val node = ModelNode(modelInstance = inst, scaleToUnits = 0.35f, centerOrigin = Position(0f, -1f, 0f)).apply { isEditable = false }
        an.addChildNode(node)
        return Item(an, node, "model")
    }

    private fun makeImage(an: AnchorNode, uri: Uri): Item? {
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val wM = 0.6f; val hM = wM * bmp.height / bmp.width
        val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = bmp, size = Size(wM, hM),
            center = Position(0f, hM / 2f, 0.01f), normal = Direction(z = 1f)).apply { isEditable = false }
        an.addChildNode(node)
        return Item(an, node, "image", wM, hM)
    }

    private fun makeVideo(an: AnchorNode, uri: Uri): Item? {
        val w = 960; val h = 540
        val tv = android.view.TextureView(this).apply { layoutParams = FrameLayout.LayoutParams(w, h) }
        mediaHost.addView(tv)
        val player = MediaPlayer().apply {
            setDataSource(this@MainActivity, uri); isLooping = true
            setOnPreparedListener { it.start() }
            setOnErrorListener { _, what, _ -> toast("Video error $what"); true }
        }
        tv.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, a: Int, b: Int) { player.setSurface(android.view.Surface(st)); player.prepareAsync() }
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, a: Int, b: Int) {}
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
        val shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val wM = 0.9f; val hM = 0.506f
        val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = shot, size = Size(wM, hM),
            center = Position(0f, hM / 2f, 0.01f), normal = Direction(z = 1f)).apply { isEditable = false }
        an.addChildNode(node)
        return Item(an, node, "video", wM, hM, player, shot, tv)
    }

    private var frameTick = 0
    /** Copies video frames onto their screens. */
    private fun startRefresh() {
        main.post(object : Runnable {
            override fun run() {
                for (it in items) if (it.tv != null && it.shot != null) try { it.tv.getBitmap(it.shot); (it.node as ImageNode).bitmap = it.shot } catch (_: Exception) {}
                for ((it, w) in appWins) if (w.vd != null && w.tv.isAvailable) try {
                    w.tv.getBitmap(w.frame); w.canvas.drawBitmap(w.frame, 0f, APP_BAR.toFloat(), null); (it.node as ImageNode).bitmap = it.shot!!
                } catch (_: Exception) {}
                if (frameTick++ % 6 == 0) for (it in items) if (it.kind.startsWith("holo:") && it.shot != null) try {
                    when (it.kind) {
                        "holo:clock" -> HoloDraw.clock(it.shot); "holo:calendar" -> HoloDraw.calendar(it.shot)
                        "holo:note" -> HoloDraw.note(it.shot, noteText)
                        "holo:timer" -> HoloDraw.timer(it.shot, timerAccum + if (timerRunning) SystemClock.uptimeMillis() - timerStart else 0L, timerRunning)
                    }
                    (it.node as ImageNode).bitmap = it.shot
                } catch (_: Exception) {}
                try { gameTick(0.04f) } catch (e: Exception) { Log.w(TAG, "game", e) }
                main.postDelayed(this, 40)
            }
        })
    }

    /** Where a tap lands: on a wall (upright), on a floor/table, or in the air 1 m away. */
    private fun poseAt(x: Float, y: Float, dist: Float = 1f): Pose? {
        val frame = lastFrame ?: return null
        val hit = surfaceHit(frame, x, y)
        return hit?.let { h -> val n = h.hitPose.yAxis
            if (abs(n[1]) < 0.5f) uprightPose(h.hitPose.translation, n) else Pose.makeTranslation(h.hitPose.tx(), h.hitPose.ty(), h.hitPose.tz()) }
            ?: run { val r = screenRay(frame, x, y) ?: return null
                uprightPose(floatArrayOf(r[0] + r[3] * dist, r[1] + r[4] * dist, r[2] + r[5] * dist), floatArrayOf(-r[3], 0f, -r[5])) }
    }

    private fun anchorAt(pose: Pose): AnchorNode? {
        val a = try { sceneView.session?.createAnchor(pose) } catch (e: Exception) { null } ?: return null
        return AnchorNode(sceneView.engine, a).apply { visibleTrackingStates = setOf(TrackingState.TRACKING, TrackingState.PAUSED); isEditable = false; isPositionEditable = false }
            .also { sceneView.addChildNode(it) }
    }

    private fun glbBuffer(b: ByteArray) = ByteBuffer.allocateDirect(b.size).order(ByteOrder.nativeOrder()).put(b).also { it.rewind() }

    // =====================================================================================================
    // APPS: your real installed apps as floating screens (social, video, chat; never banking)
    // =====================================================================================================

    private fun openApps() {
        when {
            AppBridge.granted() -> chooseApp()
            AppBridge.running() -> AppBridge.request(77)
            else -> shizukuSetup()
        }
    }

    private fun shizukuSetup() {
        val has = AppBridge.installed(this)
        val msg = """To open your real apps (WhatsApp, YouTube, Instagram...) inside 3D Universe, a free helper app called Shizuku is needed. One-time setup:

1. Install Shizuku from Play Store.
2. Settings > About phone > Software information > tap Build number 7 times.
3. Settings > Developer options > turn ON Wireless debugging.
4. Open Shizuku > Start (via Wireless debugging) > Pairing, and follow its steps.
5. Come back here and press APPS again, then tap Allow.

After a phone restart, open Shizuku and press Start again."""
        android.app.AlertDialog.Builder(this).setTitle("APPS: one-time setup").setMessage(msg)
            .setPositiveButton(if (has) "Open Shizuku" else "Get Shizuku") { _, _ ->
                try {
                    if (has) startActivity(packageManager.getLaunchIntentForPackage(AppBridge.SHIZUKU_PKG))
                    else try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${AppBridge.SHIZUKU_PKG}"))) }
                    catch (_: Exception) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${AppBridge.SHIZUKU_PKG}"))) }
                } catch (e: Exception) { toast("Could not open: ${e.message}") }
            }
            .setNegativeButton("Later", null).show()
    }

    private fun chooseApp() {
        val apps = AppBridge.listApps(this)
        if (apps.isEmpty()) { toast("No apps found"); return }
        android.app.AlertDialog.Builder(this).setTitle("Open an app in 3D").setItems(apps.map { it.label }.toTypedArray()) { _, i ->
            pendingApp = apps[i]; sceneView.planeRenderer.isVisible = true; toast("Tap where to put ${apps[i].label}")
        }.show()
    }

    private fun barFrac() = APP_BAR.toFloat() / (APP_H + APP_BAR)

    private fun drawBar(c: Canvas, label: String) {
        val w = APP_W.toFloat(); val b = APP_BAR.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w, 0f, Color.rgb(8, 30, 60), Color.rgb(45, 12, 80), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, b, p); p.shader = null
        p.color = Color.rgb(80, 225, 255); p.strokeWidth = 4f; c.drawLine(0f, b - 2f, w, b - 2f, p)
        p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true; p.textSize = 46f
        c.drawText("◀", w * 0.075f, b * 0.7f, p)
        c.drawText("⌨", w * 0.775f, b * 0.7f, p)
        p.color = Color.rgb(255, 90, 120); c.drawText("✕", w * 0.925f, b * 0.7f, p)
        p.color = Color.WHITE; p.textSize = 32f; c.drawText(label.take(18), w * 0.43f, b * 0.64f, p)
    }

    private fun placeApp(x: Float, y: Float) {
        val e = pendingApp ?: return
        val an = anchorAt(poseAt(x, y) ?: return) ?: run { toast("Could not place here"); return }
        val tv = TextureView(this).apply { layoutParams = FrameLayout.LayoutParams(APP_W, APP_H) }
        val frame = Bitmap.createBitmap(APP_W, APP_H, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(5, 10, 20)) }
        val shot = Bitmap.createBitmap(APP_W, APP_H + APP_BAR, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(shot); drawBar(canvas, e.label); canvas.drawBitmap(frame, 0f, APP_BAR.toFloat(), null)
        val hM = 0.8f; val wM = hM * APP_W / (APP_H + APP_BAR)
        val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = shot, size = Size(wM, hM),
            center = Position(0f, hM / 2f, 0.01f), normal = Direction(z = 1f)).apply { isEditable = false }
        an.addChildNode(node)
        val item = Item(an, node, "app", wM, hM, shot = shot)
        val win = AppWin(e, tv, frame, canvas)
        appWins[item] = win; items += item; select(item); focusedApp = item
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, a: Int, b: Int) {
                if (win.vd != null) return
                st.setDefaultBufferSize(APP_W, APP_H)
                val dm = getSystemService(DisplayManager::class.java)
                val surface = Surface(st)
                val vd = try { dm.createVirtualDisplay("3DU-${e.label}", APP_W, APP_H, APP_DPI, surface, 8 or 64 or 256) }
                catch (ex: Exception) { Log.w(TAG, "vd flags", ex); try { dm.createVirtualDisplay("3DU-${e.label}", APP_W, APP_H, APP_DPI, surface, 8) } catch (ex2: Exception) { null } }
                if (vd == null) { toast("Could not make a screen for ${e.label}"); return }
                win.vd = vd; win.displayId = vd.display.displayId
                AppBridge.launch(win.displayId, e)
            }
            override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, a: Int, b: Int) {}
            override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture) = false
            override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
        }
        mediaHost.addView(tv)
        pendingApp = null; sceneView.planeRenderer.isVisible = false; SciFiSound.open()
    }

    /** Screen point -> (u, v) on an upright panel item (0..1, v from the top). */
    private fun panelUV(it: Item, x: Float, y: Float): FloatArray? {
        val frame = lastFrame ?: return null; val r = screenRay(frame, x, y) ?: return null
        val n = it.node; val q = n.worldQuaternion; val qp = Pose(floatArrayOf(0f, 0f, 0f), floatArrayOf(q.x, q.y, q.z, q.w))
        val nz = qp.zAxis; val ax = qp.xAxis; val ay = qp.yAxis; val o = n.worldPosition; val s = n.scale.x.coerceAtLeast(0.01f)
        val den = r[3] * nz[0] + r[4] * nz[1] + r[5] * nz[2]; if (abs(den) < 1e-6f) return null
        val t = ((o.x - r[0]) * nz[0] + (o.y - r[1]) * nz[1] + (o.z - r[2]) * nz[2]) / den; if (t <= 0f) return null
        val hx = r[0] + r[3] * t - o.x; val hy = r[1] + r[4] * t - o.y; val hz = r[2] + r[5] * t - o.z
        val u = (hx * ax[0] + hy * ax[1] + hz * ax[2]) / s / it.wM + 0.5f
        val v = 1f - (hx * ay[0] + hy * ay[1] + hz * ay[2]) / s / it.hM
        return floatArrayOf(u, v)
    }

    private fun appHit(x: Float, y: Float): Pair<Item, FloatArray>? {
        val cam = lastFrame?.camera?.pose ?: return null
        return appWins.keys.mapNotNull { it -> panelUV(it, x, y)?.takeIf { uv -> uv[0] in 0f..1f && uv[1] in 0f..1f }?.let { uv -> it to uv } }
            .minByOrNull { (it, _) -> val w = it.node.worldPosition; (w.x - cam.tx()).let { d -> d * d } + (w.y - cam.ty()).let { d -> d * d } + (w.z - cam.tz()).let { d -> d * d } }
    }

    private fun appPx(uv: FloatArray): IntArray {
        val bf = barFrac()
        return intArrayOf((uv[0].coerceIn(0f, 1f) * APP_W).toInt().coerceIn(0, APP_W - 1),
            (((uv[1] - bf) / (1f - bf)).coerceIn(0f, 1f) * APP_H).toInt().coerceIn(0, APP_H - 1))
    }

    /** Your finger on the app screen becomes a real tap / scroll / long-press inside the app. */
    private fun appGesture(it: Item, e: MotionEvent) {
        val w = appWins[it] ?: return; if (w.displayId < 0) return
        val a = appPx(appDownUV); val b = appPx(panelUV(it, e.x, e.y) ?: appDownUV)
        val moved = hypot(e.x - downX, e.y - downY); val dur = e.eventTime - downT
        when {
            moved < 25f && dur < 500 -> AppBridge.tap(w.displayId, a[0], a[1])
            moved < 25f -> AppBridge.swipe(w.displayId, a[0], a[1], a[0], a[1], dur.coerceAtLeast(700))
            else -> AppBridge.swipe(w.displayId, a[0], a[1], b[0], b[1], dur.coerceIn(80, 700))
        }
    }

    private fun barAction(it: Item, u: Float) {
        val w = appWins[it] ?: return
        when {
            u < 0.15f -> if (w.displayId >= 0) { AppBridge.key(w.displayId, 4); SciFiSound.tap(1) }
            u in 0.70f..0.85f -> { focusedApp = it; keyboard.open(); keyboard.preview = "→ ${w.entry.label}" }
            u > 0.85f -> { select(it); removeSelected(); SciFiSound.close() }
        }
    }

    // =====================================================================================================
    // HOLO tools: clock, timer, note, calendar
    // =====================================================================================================

    private fun chooseHolo() {
        val kinds = arrayOf("Clock", "Timer", "Note", "Calendar")
        android.app.AlertDialog.Builder(this).setTitle("Holo tools").setItems(kinds) { _, i ->
            pendingHolo = kinds[i].lowercase(); sceneView.planeRenderer.isVisible = true; toast("Tap where to put the ${kinds[i]}")
        }.show()
    }

    private fun placeHolo(x: Float, y: Float) {
        val kind = pendingHolo ?: return
        val an = anchorAt(poseAt(x, y) ?: return) ?: return
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = bmp, size = Size(0.35f, 0.35f),
            center = Position(0f, 0.18f, 0.01f), normal = Direction(z = 1f)).apply { isEditable = false }
        an.addChildNode(node)
        val item = Item(an, node, "holo:$kind", 0.35f, 0.35f, shot = bmp)
        items += item; select(item); pendingHolo = null; sceneView.planeRenderer.isVisible = false; SciFiSound.tap(4)
    }

    private fun toggleTimer() {
        if (timerRunning) { timerAccum += SystemClock.uptimeMillis() - timerStart; timerRunning = false } else { timerStart = SystemClock.uptimeMillis(); timerRunning = true }
        SciFiSound.tap(1)
    }

    // =====================================================================================================
    // KEYBOARD: one-hand sci-fi keyboard; text goes into your Holo Note
    // =====================================================================================================

    private val flushTyped = Runnable { for (w in appWins.values) flushText(w) }
    private fun flushText(w: AppWin) { if (w.typed.isNotEmpty() && w.displayId >= 0) { AppBridge.text(w.displayId, w.typed); w.typed = "" } }

    private fun onKey(k: String) {
        val w = focusedApp?.let { appWins[it] }
        if (w != null && w.displayId >= 0) {
            when (k) {
                "\b" -> { flushText(w); AppBridge.key(w.displayId, 67) }
                "\n" -> { flushText(w); AppBridge.key(w.displayId, 66) }
                else -> { w.typed += k; main.removeCallbacks(flushTyped); main.postDelayed(flushTyped, 350) }
            }
            keyboard.preview = "→ ${w.entry.label}"
            return
        }
        noteText = when (k) { "\b" -> noteText.dropLast(1); "\n" -> "$noteText "; else -> noteText + k }
        keyboard.preview = noteText
        if (items.none { it.kind == "holo:note" }) {
            val frame = lastFrame ?: return
            val c = floatArrayOf(sceneView.width / 2f, sceneView.height * 0.3f)
            pendingHolo = "note"; placeHolo(c[0], c[1])
        }
    }

    // =====================================================================================================
    // SETTINGS
    // =====================================================================================================

    private fun settings() {
        val opts = arrayOf("Hand in front (depth): ${if (depthOn) "ON" else "OFF"}", "Show hand points: ${if (palmLink.showPoints) "ON" else "OFF"}",
            "Clear 3D scan", "Remove everything placed", "Stop game")
        android.app.AlertDialog.Builder(this).setTitle("Settings").setItems(opts) { _, i ->
            when (i) {
                0 -> { depthOn = !depthOn; toast("Depth ${if (depthOn) "ON" else "OFF"}") }
                1 -> palmLink.showPoints = !palmLink.showPoints
                2 -> vision.clear()
                3 -> { while (items.isNotEmpty()) { select(items.last()); removeSelected() }; stopGame() }
                4 -> stopGame()
            }
        }.show()
    }

    // =====================================================================================================
    // GAMES: gravity orbs, block builder, racer, logic (tic-tac-toe)
    // =====================================================================================================

    private var gameMode: String? = null
    private class Ball(val node: Node, val p: FloatArray, val v: FloatArray)
    private val balls = mutableListOf<Ball>()
    private val blocks = mutableListOf<Node>()
    private var car: Node? = null; private val carPos = FloatArray(3); private var carYaw = 0f; private var carSpeed = 0f
    private var board: ImageNode? = null; private var boardBmp: Bitmap? = null; private val cells = IntArray(9); private var boardStatus = "Your turn"
    private val neonColors = listOf(floatArrayOf(0.3f, 0.9f, 1f), floatArrayOf(0.7f, 0.4f, 1f), floatArrayOf(1f, 0.4f, 0.6f), floatArrayOf(0.4f, 1f, 0.5f), floatArrayOf(1f, 0.8f, 0.3f))
    private var colorIdx = 0

    private fun chooseGame() {
        val games = arrayOf("Gravity Orbs", "Block Builder (engineering)", "Holo Racer", "Logic: Tic-Tac-Toe", "Stop game")
        android.app.AlertDialog.Builder(this).setTitle("AR Games").setItems(games) { _, i ->
            stopGame()
            gameMode = when (i) { 0 -> "gravity"; 1 -> "blocks"; 2 -> "race"; 3 -> "ttt"; else -> null }
            if (gameMode == "race") startRace()
            if (gameMode == "blocks" || gameMode == "ttt") sceneView.planeRenderer.isVisible = true
        }.show()
    }

    private fun stopGame() {
        balls.forEach { sceneView.removeChildNode(it.node); it.node.destroy() }; balls.clear()
        blocks.forEach { b -> (b.parent as? AnchorNode)?.let { sceneView.removeChildNode(it); try { it.anchor.detach() } catch (_: Exception) {} } }; blocks.clear()
        car?.let { sceneView.removeChildNode(it); it.destroy() }; car = null
        board?.let { b -> (b.parent as? AnchorNode)?.let { sceneView.removeChildNode(it); try { it.anchor.detach() } catch (_: Exception) {} } }; board = null
        joystick.visibility = View.GONE; gameMode = null; sceneView.planeRenderer.isVisible = false
    }

    private fun floorY(): Float {
        val planes = sceneView.session?.getAllTrackables(Plane::class.java)?.filter { it.trackingState == TrackingState.TRACKING && it.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
        val cam = lastFrame?.camera?.pose
        return planes?.minByOrNull { it.centerPose.ty() }?.centerPose?.ty() ?: ((cam?.ty() ?: 0f) - 1.3f)
    }

    private fun gameTap(x: Float, y: Float) {
        when (gameMode) {
            "gravity" -> throwOrb(x, y)
            "blocks" -> placeBlock(x, y)
            "ttt" -> boardTap(x, y)
        }
    }

    private fun throwOrb(x: Float, y: Float) {
        val frame = lastFrame ?: return; val r = screenRay(frame, x, y) ?: return
        val inst = sceneView.modelLoader.createModelInstance(glbBuffer(MeshImport.sphereGlb(0.05f, neonColors[colorIdx++ % neonColors.size], emissive = true)))
        val node = ModelNode(modelInstance = inst, scaleToUnits = null).apply { isEditable = false }
        sceneView.addChildNode(node)
        val p = floatArrayOf(r[0] + r[3] * 0.3f, r[1] + r[4] * 0.3f, r[2] + r[5] * 0.3f)
        val v = floatArrayOf(r[3] * 3.2f, r[4] * 3.2f + 1.5f, r[5] * 3.2f)
        balls += Ball(node, p, v); SciFiSound.tap(colorIdx)
        if (balls.size > 30) balls.removeAt(0).let { sceneView.removeChildNode(it.node); it.node.destroy() }
    }

    private fun placeBlock(x: Float, y: Float) {
        val size = 0.1f
        val frame = lastFrame ?: return; val vp = vpMatrix(frame)
        val onTop = blocks.mapNotNull { b -> project(vp, b.worldPosition)?.let { b to hypot(it.x - x, it.y - y) } }.filter { it.second < 70f }.minByOrNull { it.second }?.first
        val pose = if (onTop != null) { val w = onTop.worldPosition; Pose.makeTranslation(w.x, w.y + size, w.z) }
        else { val h = surfaceHit(frame, x, y) ?: return; val t = h.hitPose
            Pose.makeTranslation(Math.round(t.tx() / size) * size, t.ty() + size / 2f, Math.round(t.tz() / size) * size) }
        val an = anchorAt(pose) ?: return
        val inst = sceneView.modelLoader.createModelInstance(glbBuffer(MeshImport.boxGlb(size * 0.98f, size * 0.98f, size * 0.98f, neonColors[colorIdx++ % neonColors.size], 0.3f, 0.3f, emissive = true)))
        val node = ModelNode(modelInstance = inst, scaleToUnits = null).apply { isEditable = false }
        an.addChildNode(node); blocks += node; SciFiSound.tap(blocks.size)
    }

    private fun startRace() {
        val frame = lastFrame ?: run { toast("Look at the floor first"); return }
        val cam = frame.camera.pose; val f = cam.zAxis
        carPos[0] = cam.tx() - f[0] * 1.2f; carPos[2] = cam.tz() - f[2] * 1.2f; carPos[1] = floorY()
        carYaw = Math.toDegrees(kotlin.math.atan2(-f[0].toDouble(), -f[2].toDouble())).toFloat(); carSpeed = 0f
        val root = Node(sceneView.engine)
        fun part(b: ByteArray, x: Float, y: Float, z: Float) { val n = ModelNode(modelInstance = sceneView.modelLoader.createModelInstance(glbBuffer(b)), scaleToUnits = null).apply { position = Position(x, y, z); isEditable = false }; root.addChildNode(n) }
        part(MeshImport.boxGlb(0.16f, 0.05f, 0.32f, floatArrayOf(0.1f, 0.8f, 1f), 0.6f, 0.2f, emissive = true), 0f, 0.05f, 0f)
        part(MeshImport.boxGlb(0.12f, 0.04f, 0.12f, floatArrayOf(0.1f, 0.1f, 0.2f), 0.2f, 0.1f), 0f, 0.095f, 0.02f)
        for ((wx, wz) in listOf(-0.085f to 0.1f, 0.085f to 0.1f, -0.085f to -0.1f, 0.085f to -0.1f))
            part(MeshImport.boxGlb(0.03f, 0.05f, 0.05f, floatArrayOf(0.05f, 0.05f, 0.05f), 0f, 0.8f), wx, 0.025f, wz)
        sceneView.addChildNode(root); car = root; joystick.visibility = View.VISIBLE
    }

    private fun gameTick(dt: Float) {
        if (gameMode == "gravity" && balls.isNotEmpty()) {
            val fy = floorY(); val r = 0.05f
            for (b in balls) {
                b.v[1] -= 9.8f * dt
                for (k in 0..2) b.p[k] += b.v[k] * dt
                if (b.p[1] - r < fy) { b.p[1] = fy + r; b.v[1] = -b.v[1] * 0.62f; b.v[0] *= 0.92f; b.v[2] *= 0.92f
                    if (abs(b.v[1]) > 0.6f) SciFiSound.tap(2) }
            }
            for (i in balls.indices) for (j in i + 1 until balls.size) {            // orb collisions
                val a = balls[i]; val c = balls[j]
                val dx = c.p[0] - a.p[0]; val dy = c.p[1] - a.p[1]; val dz = c.p[2] - a.p[2]; val d = sqrt(dx * dx + dy * dy + dz * dz)
                if (d in 1e-4f..(2 * r)) { val nx = dx / d; val ny = dy / d; val nz = dz / d; val push = (2 * r - d) / 2
                    a.p[0] -= nx * push; a.p[1] -= ny * push; a.p[2] -= nz * push; c.p[0] += nx * push; c.p[1] += ny * push; c.p[2] += nz * push
                    val rel = (c.v[0] - a.v[0]) * nx + (c.v[1] - a.v[1]) * ny + (c.v[2] - a.v[2]) * nz
                    if (rel < 0) { a.v[0] += rel * nx; a.v[1] += rel * ny; a.v[2] += rel * nz; c.v[0] -= rel * nx; c.v[1] -= rel * ny; c.v[2] -= rel * nz } }
            }
            for (b in balls) b.node.worldPosition = Position(b.p[0], b.p[1], b.p[2])
        }
        if (gameMode == "race") car?.let { c ->
            val target = joystick.throttle * (if (joystick.boost) 2.4f else 1.2f)
            carSpeed += (target - carSpeed) * 0.08f
            carYaw -= joystick.steer * carSpeed * 110f * dt
            val a = Math.toRadians(carYaw.toDouble())
            carPos[0] += (-kotlin.math.sin(a) * carSpeed * dt).toFloat(); carPos[2] += (-kotlin.math.cos(a) * carSpeed * dt).toFloat()
            carPos[1] += (floorY() - carPos[1]) * 0.1f
            c.worldPosition = Position(carPos[0], carPos[1], carPos[2])
            c.worldRotation = io.github.sceneview.math.Rotation(0f, carYaw, 0f)
        }
    }

    // ---- logic game
    private fun boardTap(x: Float, y: Float) {
        val b = board
        if (b == null) {
            val frame = lastFrame ?: return; val h = surfaceHit(frame, x, y) ?: run { toast("Tap a table or the floor"); return }
            val an = anchorAt(Pose.makeTranslation(h.hitPose.tx(), h.hitPose.ty() + 0.005f, h.hitPose.tz())) ?: return
            val bmp = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            cells.fill(0); boardStatus = "Your turn: you are X"; HoloDraw.board(bmp, cells, boardStatus)
            val node = ImageNode(materialLoader = sceneView.materialLoader, bitmap = bmp, size = Size(0.4f, 0.4f), center = Position(), normal = Direction(z = 1f)).apply {
                rotation = io.github.sceneview.math.Rotation(x = -90f); isEditable = false }
            an.addChildNode(node); board = node; boardBmp = bmp; sceneView.planeRenderer.isVisible = false
            return
        }
        val uv = boardUV(b, x, y) ?: return
        if (uv[0] !in 0f..1f || uv[1] !in 0f..1f) return
        val m = 0.12f; val cx = ((uv[0] - m) / (1 - 2 * m) * 3).toInt(); val cy = ((uv[1] - m) / (1 - 2 * m) * 3).toInt()
        if (cx !in 0..2 || cy !in 0..2) return
        if (winner(cells) != 0 || cells.none { it == 0 }) { cells.fill(0); boardStatus = "New game: you are X"; redrawBoard(); return }
        val i = cy * 3 + cx; if (cells[i] != 0) return
        cells[i] = 1; SciFiSound.tap(i)
        if (winner(cells) == 0 && cells.any { it == 0 }) { cells[bestMove(cells)] = 2 }
        boardStatus = when (winner(cells)) { 1 -> "YOU WIN!  tap to play again"; 2 -> "AI WINS  tap to play again"; else -> if (cells.none { it == 0 }) "DRAW  tap to play again" else "Your turn" }
        redrawBoard()
    }
    private fun redrawBoard() { val bmp = boardBmp ?: return; HoloDraw.board(bmp, cells, boardStatus); board?.bitmap = bmp }
    private val lines = arrayOf(intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8), intArrayOf(0, 4, 8), intArrayOf(2, 4, 6))
    private fun winner(c: IntArray): Int { for (l in lines) if (c[l[0]] != 0 && c[l[0]] == c[l[1]] && c[l[1]] == c[l[2]]) return c[l[0]]; return 0 }
    private fun bestMove(c: IntArray): Int {
        fun mm(turn: Int): Int { val w = winner(c); if (w == 2) return 1; if (w == 1) return -1; if (c.none { it == 0 }) return 0
            var best = if (turn == 2) -2 else 2
            for (i in 0 until 9) if (c[i] == 0) { c[i] = turn; val v = mm(3 - turn); c[i] = 0; best = if (turn == 2) maxOf(best, v) else minOf(best, v) }
            return best }
        var bi = c.indexOfFirst { it == 0 }; var bv = -2
        for (i in 0 until 9) if (c[i] == 0) { c[i] = 2; val v = mm(1); c[i] = 0; if (v > bv) { bv = v; bi = i } }
        return bi
    }
    /** Screen point -> (u, v) on the flat board. */
    private fun boardUV(n: Node, x: Float, y: Float): FloatArray? {
        val frame = lastFrame ?: return null; val r = screenRay(frame, x, y) ?: return null
        val q = n.worldQuaternion; val qp = Pose(floatArrayOf(0f, 0f, 0f), floatArrayOf(q.x, q.y, q.z, q.w))
        val nz = qp.zAxis; val ax = qp.xAxis; val ay = qp.yAxis; val c = n.worldPosition
        val den = r[3] * nz[0] + r[4] * nz[1] + r[5] * nz[2]; if (abs(den) < 1e-6f) return null
        val t = ((c.x - r[0]) * nz[0] + (c.y - r[1]) * nz[1] + (c.z - r[2]) * nz[2]) / den
        val hx = r[0] + r[3] * t - c.x; val hy = r[1] + r[4] * t - c.y; val hz = r[2] + r[5] * t - c.z
        return floatArrayOf((hx * ax[0] + hy * ax[1] + hz * ax[2]) / 0.4f + 0.5f, 0.5f - (hx * ay[0] + hy * ay[1] + hz * ay[2]) / 0.4f)
    }

    // =====================================================================================================
    // Select / rotate / scale / lock / delete
    // =====================================================================================================

    private fun select(i: Item?) {
        selected = i
        toolbar.visibility = if (i != null) View.VISIBLE else View.GONE
        lockBtn.text = if (i?.locked == true) "🔒" else "🔓"
    }

    private fun rotate(pitchDeg: Float, yawDeg: Float) {
        val n = selected?.node ?: return; if (selected!!.locked) return
        val q = n.worldQuaternion
        val dq = if (yawDeg != 0f) axisQuat(0f, 1f, 0f, yawDeg) else {
            val cam = lastFrame?.camera?.pose ?: return; val x = cam.xAxis; axisQuat(x[0], x[1], x[2], pitchDeg)
        }
        val r = qMul(dq, floatArrayOf(q.x, q.y, q.z, q.w))
        n.worldQuaternion = dev.romainguy.kotlin.math.Quaternion(r[0], r[1], r[2], r[3])
    }

    private fun scale(f: Float) {
        val n = selected?.node ?: return; if (selected!!.locked) return
        n.scale = Scale((n.scale.x * f).coerceIn(0.05f, 40f))
    }

    private fun toggleLock() {
        val s = selected ?: return
        s.locked = !s.locked; lockBtn.text = if (s.locked) "🔒" else "🔓"
        toast(if (s.locked) "Locked in place" else "Unlocked: you can move it again")
    }

    private fun removeSelected() {
        val s = selected ?: return
        s.player?.release(); s.tv?.let { mediaHost.removeView(it) }
        appWins.remove(s)?.let { w -> try { w.vd?.release() } catch (_: Exception) {}; mediaHost.removeView(w.tv) }
        if (focusedApp == s) focusedApp = null
        sceneView.removeChildNode(s.anchorNode); try { s.anchorNode.anchor.detach() } catch (_: Exception) {}
        s.anchorNode.destroy(); items.remove(s); select(items.lastOrNull())
    }

    // =====================================================================================================
    // Touch: tap = place / select, 1 finger = move, 2 fingers = scale + turn
    // =====================================================================================================

    private var downX = 0f; private var downY = 0f; private var downT = 0L; private var multi = false
    private var dragging: Item? = null; private var span0 = 0f; private var ang0 = 0f

    private fun onTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downT = e.eventTime; multi = false
                if (pendingFile == null && pendingHolo == null && pendingApp == null && gameMode == null) appHit(e.x, e.y)?.let { (it, uv) ->
                    select(it); focusedApp = it
                    if (uv[1] < barFrac()) { appBar = true; barU = uv[0]; if (barU in 0.15f..0.70f && !it.locked) beginMove(it) }
                    else { appTouch = it; appDownUV = uv }
                    return true
                }
                if (pendingFile == null && pendingHolo == null && gameMode == null) pick(e.x, e.y)?.let { select(it); if (!it.locked) beginMove(it) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { multi = true; appTouch = null; appBar = false; endMove(); span0 = span(e); ang0 = angle(e) }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2 && selected?.locked == false) {
                    val sp = span(e); val an = angle(e)
                    if (span0 > 10f) scale(sp / span0)
                    rotate(0f, -(an - ang0)); span0 = sp; ang0 = an
                } else if (dragging != null && hypot(e.x - downX, e.y - downY) > 12f) moveTo(e.x, e.y)
            }
            MotionEvent.ACTION_POINTER_UP -> span0 = 0f
            MotionEvent.ACTION_UP -> {
                val tap = !multi && hypot(e.x - downX, e.y - downY) < 25f && e.eventTime - downT < 400
                appTouch?.let { it -> appTouch = null; appGesture(it, e); return true }
                if (appBar) { appBar = false; endMove(); if (tap) selected?.let { barAction(it, barU) }; return true }
                endMove()
                if (tap) {
                    when {
                        pendingFile != null -> placePending(e.x, e.y)
                        pendingHolo != null -> placeHolo(e.x, e.y)
                        pendingApp != null -> placeApp(e.x, e.y)
                        gameMode != null -> gameTap(e.x, e.y)
                        else -> { val it = pick(e.x, e.y); if (it == null) select(null) else { if (it.kind != "app") focusedApp = null; if (it.kind == "holo:timer") toggleTimer() } }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> { endMove(); appTouch = null; appBar = false }
        }
        return true
    }

    private fun span(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
    private fun angle(e: MotionEvent) = Math.toDegrees(kotlin.math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()

    // ---- moving: on surfaces when you point at one, otherwise in the air at the same distance
    private var moveDist = 1f; private var moveHit: HitResult? = null
    private fun beginMove(i: Item) {
        dragging = i; moveHit = null
        lastFrame?.camera?.pose?.let { c -> val w = i.node.worldPosition; moveDist = sqrt((w.x - c.tx()).let { it * it } + (w.y - c.ty()).let { it * it } + (w.z - c.tz()).let { it * it }).coerceIn(0.3f, 5f) }
    }

    private fun moveTo(x: Float, y: Float) {
        val i = dragging ?: return; val frame = lastFrame ?: return
        val hit = surfaceHit(frame, x, y)?.takeIf { it.distance < moveDist + 0.5f }
        val target = if (hit != null) { moveHit = hit; floatArrayOf(hit.hitPose.tx(), hit.hitPose.ty(), hit.hitPose.tz()) }
        else { moveHit = null; val r = screenRay(frame, x, y) ?: return; floatArrayOf(r[0] + r[3] * moveDist, r[1] + r[4] * moveDist, r[2] + r[5] * moveDist) }
        val c = i.node.worldPosition; val k = 0.4f
        i.node.worldPosition = Position(c.x + (target[0] - c.x) * k, c.y + (target[1] - c.y) * k, c.z + (target[2] - c.z) * k)
    }

    /** Lock the new spot to the real world with a fresh anchor. */
    private fun endMove() {
        val i = dragging ?: return; dragging = null
        val session = sceneView.session ?: return
        val w = i.node.worldPosition; val q = i.node.worldQuaternion
        val a = try { session.createAnchor(Pose(floatArrayOf(w.x, w.y, w.z), floatArrayOf(0f, 0f, 0f, 1f))) } catch (e: Exception) { return }
        val old = i.anchorNode.anchor
        i.anchorNode.anchor = a; try { old.detach() } catch (_: Exception) {}
        i.node.position = Position(); i.node.worldQuaternion = q
    }

    private fun pick(x: Float, y: Float, maxPx: Float = 200f): Item? {
        val frame = lastFrame ?: return null
        val vp = vpMatrix(frame)
        return items.mapNotNull { it to (project(vp, it.node.worldPosition) ?: return@mapNotNull null) }
            .map { (it, p) -> it to hypot(p.x - x, p.y - y) }.filter { it.second < maxPx }.minByOrNull { it.second }?.first
    }

    // =====================================================================================================
    // Hands: palm menu + pinch to grab / move / turn 360
    // =====================================================================================================

    private val kbPinch = booleanArrayOf(false, false)
    private var holding = false; private var grabHandQ: FloatArray? = null; private var grabObjQ: FloatArray? = null

    private fun onHand(pts: List<PointF>?, g: HandGesture) {
        val h = hands
        palmLink.update(pts, g, h?.secondHand)
        if (pts == null) { if (holding) { holding = false; endMove() }; return }
        val handsNow = listOfNotNull(pts, h?.secondHand)
        if (music.visibility == View.VISIBLE) {
            handsNow.forEachIndexed { idx, hp -> val ps0 = hypot(hp[0].x - hp[9].x, hp[0].y - hp[9].y).coerceAtLeast(1f)
                music.air(idx, hp[8], hypot(hp[4].x - hp[8].x, hp[4].y - hp[8].y) / ps0 < 0.28f) }
            return
        }
        if (keyboard.isOpen) {
            var hover: PointF? = null
            handsNow.forEachIndexed { idx, hp -> val ps0 = hypot(hp[0].x - hp[9].x, hp[0].y - hp[9].y).coerceAtLeast(1f)
                val r = hypot(hp[4].x - hp[8].x, hp[4].y - hp[8].y) / ps0
                if (keyboard.contains(hp[8].x, hp[8].y) && hover == null) hover = hp[8]
                if (!kbPinch[idx] && r < 0.28f) { kbPinch[idx] = true; keyboard.airPress(PointF((hp[4].x + hp[8].x) / 2, (hp[4].y + hp[8].y) / 2)) }
                else if (kbPinch[idx] && r > 0.45f) kbPinch[idx] = false }
            keyboard.hoverAt(hover)
            if (hover != null) return
        }
        val ps = hypot(pts[0].x - pts[9].x, pts[0].y - pts[9].y).coerceAtLeast(1f)
        val pinch = hypot(pts[4].x - pts[8].x, pts[4].y - pts[8].y) / ps
        val pp = PointF((pts[4].x + pts[8].x) / 2f, (pts[4].y + pts[8].y) / 2f)
        if (!holding && pinch < 0.30f) {
            pick(pp.x, pp.y, 260f)?.takeIf { !it.locked }?.let { holding = true; select(it); beginMove(it); grabHandQ = null }
        } else if (holding && pinch > 0.50f) { holding = false; endMove() }
        if (holding) {
            moveTo(pp.x, pp.y)
            val i = dragging ?: return
            val world = h?.mainWorld; val cam = lastFrame?.camera?.pose
            if (world != null && cam != null) handWorldQuat(world, cam)?.let { hq ->
                if (grabHandQ == null) { grabHandQ = hq; val q = i.node.worldQuaternion; grabObjQ = floatArrayOf(q.x, q.y, q.z, q.w) }
                val target = qMul(qMul(hq, qInv(grabHandQ!!)), grabObjQ!!)
                val q = i.node.worldQuaternion
                val s = qSlerp(floatArrayOf(q.x, q.y, q.z, q.w), target, 0.35f)
                i.node.worldQuaternion = dev.romainguy.kotlin.math.Quaternion(s[0], s[1], s[2], s[3])
            }
        }
    }

    // =====================================================================================================
    // Geometry helpers
    // =====================================================================================================

    private fun surfaceHit(frame: Frame, x: Float, y: Float): HitResult? {
        val hits = frame.hitTest(x, y)
        return hits.firstOrNull { h -> val t = h.trackable; t is Plane && t.trackingState == TrackingState.TRACKING && t.isPoseInPolygon(h.hitPose) }
            ?: hits.firstOrNull { h -> val t = h.trackable; t is DepthPoint || (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL) }
    }

    private fun vpMatrix(frame: Frame): FloatArray {
        val view = FloatArray(16); val proj = FloatArray(16); val vp = FloatArray(16)
        frame.camera.getViewMatrix(view, 0); frame.camera.getProjectionMatrix(proj, 0, 0.05f, 50f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0); return vp
    }

    private fun project(vp: FloatArray, w: Position): PointF? {
        val o = FloatArray(4); Matrix.multiplyMV(o, 0, vp, 0, floatArrayOf(w.x, w.y, w.z, 1f), 0)
        if (o[3] <= 0f) return null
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

    /** Pose whose Z = normal (horizontal part) and Y = world up. */
    private fun uprightPose(pos: FloatArray, n: FloatArray): Pose {
        var nx = n[0]; var nz = n[2]; val l = sqrt(nx * nx + nz * nz).coerceAtLeast(1e-4f); nx /= l; nz /= l
        return Pose(pos, quatFromBasis(nz, 0f, -nx, 0f, 1f, 0f, nx, 0f, nz))
    }

    private fun axisQuat(x: Float, y: Float, z: Float, deg: Float): FloatArray {
        val h = Math.toRadians(deg / 2.0); val s = kotlin.math.sin(h).toFloat()
        return floatArrayOf(x * s, y * s, z * s, kotlin.math.cos(h).toFloat())
    }

    private fun qMul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2])
    private fun qInv(q: FloatArray) = floatArrayOf(-q[0], -q[1], -q[2], q[3])
    private fun qSlerp(a: FloatArray, bIn: FloatArray, t: Float): FloatArray {
        var b = bIn; if (a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3] < 0) b = FloatArray(4) { -bIn[it] }
        val r = FloatArray(4) { a[it] + (b[it] - a[it]) * t }; val l = sqrt(r.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(4) { r[it] / l }
    }

    private fun handWorldQuat(w: List<FloatArray>, cam: Pose): FloatArray? {
        fun v(i: Int) = floatArrayOf(w[i][0], -w[i][1], -w[i][2])
        val p0 = v(0); val p5 = v(5); val p9 = v(9); val p17 = v(17)
        var y = floatArrayOf(p9[0] - p0[0], p9[1] - p0[1], p9[2] - p0[2]); val yl = sqrt(y.sumOf { (it * it).toDouble() }).toFloat(); if (yl < 1e-5f) return null
        y = FloatArray(3) { y[it] / yl }
        var x = floatArrayOf(p17[0] - p5[0], p17[1] - p5[1], p17[2] - p5[2]); val d = x[0] * y[0] + x[1] * y[1] + x[2] * y[2]
        x = FloatArray(3) { x[it] - y[it] * d }; val xl = sqrt(x.sumOf { (it * it).toDouble() }).toFloat(); if (xl < 1e-5f) return null
        x = FloatArray(3) { x[it] / xl }
        val z = floatArrayOf(x[1] * y[2] - x[2] * y[1], x[2] * y[0] - x[0] * y[2], x[0] * y[1] - x[1] * y[0])
        return qMul(cam.rotationQuaternion, quatFromBasis(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2]))
    }

    /** Quaternion from basis columns X, Y, Z. */
    private fun quatFromBasis(m00: Float, m10: Float, m20: Float, m01: Float, m11: Float, m21: Float, m02: Float, m12: Float, m22: Float): FloatArray {
        val tr = m00 + m11 + m22
        return if (tr > 0) { val s = sqrt(tr + 1f) * 2f; floatArrayOf((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s) }
        else if (m00 > m11 && m00 > m22) { val s = sqrt(1f + m00 - m11 - m22) * 2f; floatArrayOf(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s) }
        else if (m11 > m22) { val s = sqrt(1f + m11 - m00 - m22) * 2f; floatArrayOf((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s) }
        else { val s = sqrt(1f + m22 - m00 - m11) * 2f; floatArrayOf((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s) }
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

    override fun onDestroy() { hands?.close(); appWins.values.forEach { try { it.vd?.release() } catch (_: Exception) {} }; AppBridge.close(); try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (_: Throwable) {}; if (::synth.isInitialized) synth.release(); items.forEach { it.player?.release() }; super.onDestroy() }

    companion object { private const val TAG = "3DU" }
}
