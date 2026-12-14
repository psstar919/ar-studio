package com.pacificsystems.universe3d.ar

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import rikka.shizuku.Shizuku
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * Real installed apps inside 3D Universe.
 *  - Each app runs on its own private virtual screen that 3D Universe owns (the picture goes into AR).
 *  - Shizuku (free) gives the "shell" rights needed to start an app on that screen and send touches / text to it.
 *  - Banking / payment / trading apps are never offered.
 */
object AppBridge {
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val TAG = "AppBridge"

    fun installed(ctx: Context) = try { ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0); true } catch (_: Exception) { false }
    fun running() = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
    fun granted() = try { running() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
    fun request(code: Int) = try { Shizuku.requestPermission(code) } catch (e: Throwable) { Log.w(TAG, "request", e) }

    // ---- blocked: banking, payments, wallets, trading, loans
    private val blocked = listOf("bank", "upi", "pay", "wallet", "finance", "money", "loan", "credit", "card", "trading", "trade", "stock",
        "invest", "mutual", "crypto", "binance", "wazirx", "coin", "zerodha", "kite", "groww", "upstox", "angel", "dhan", "paisa", "paytm",
        "phonepe", "bhim", "sbi", "yono", "hdfc", "icici", "axis", "kotak", "idfc", "indusind", "pnb", "canara", "baroda", "federal",
        "rbl", "yesbank", "aubank", "bajaj", "cred", "mobikwik", "freecharge", "slice", "fi.money", "jupiter", "niyo", "navi", "insurance",
        "policybazaar", "lic", "tax", "itr", "authenticator", "authy", "otp", "password", "vault", "1password", "bitwarden", "lastpass")

    fun isBlocked(pkg: String, label: String): Boolean {
        val p = pkg.lowercase(); val l = label.lowercase()
        return blocked.any { p.contains(it) || Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(l) }
    }

    data class AppEntry(val label: String, val pkg: String, val cls: String)

    private val favourites = listOf("com.whatsapp", "com.whatsapp.w4b", "com.google.android.youtube", "com.instagram.android", "com.facebook.katana",
        "com.snapchat.android", "com.twitter.android", "com.linkedin.android", "org.telegram.messenger", "com.spotify.music",
        "com.facebook.orca", "com.pinterest", "com.reddit.frontpage", "com.google.android.apps.maps", "com.android.chrome")

    fun listApps(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val all = pm.queryIntentActivities(q, 0).mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            if (ai.packageName == ctx.packageName || ai.packageName == SHIZUKU_PKG) return@mapNotNull null
            val label = ri.loadLabel(pm)?.toString() ?: ai.packageName
            if (isBlocked(ai.packageName, label)) null else AppEntry(label, ai.packageName, ai.name)
        }.distinctBy { it.pkg }
        return all.sortedWith(compareBy({ favourites.indexOf(it.pkg).let { i -> if (i < 0) 999 else i } }, { it.label.lowercase() }))
    }

    // ---- one long-lived shell (runs as the shell user through Shizuku); commands run in order
    private val exec = Executors.newSingleThreadExecutor()
    private var proc: Process? = null
    private var out: OutputStream? = null
    var onError: ((String) -> Unit)? = null

    fun sh(cmd: String) = exec.execute {
        try {
            ensure()
            out!!.write((cmd + "\n").toByteArray()); out!!.flush()
            Log.i(TAG, "sh: $cmd")
        } catch (e: Throwable) {
            Log.w(TAG, "sh failed: $cmd", e); proc = null; out = null
            onError?.invoke("Apps link error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun alive(p: Process?) = p != null && try { p.exitValue(); false } catch (_: IllegalThreadStateException) { true }

    private fun ensure() {
        if (alive(proc) && out != null) return
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh"), null, null) as Process
        proc = p; out = p.outputStream
        Thread { try { p.inputStream.bufferedReader().forEachLine { Log.i(TAG, "out: $it") } } catch (_: Exception) {} }.start()
        Thread {
            try { p.errorStream.bufferedReader().forEachLine { Log.w(TAG, "err: $it")
                if (it.contains("Error", true) || it.contains("Exception") || it.contains("denied", true)) onError?.invoke(it.take(160)) } } catch (_: Exception) {}
        }.start()
    }

    // ---- actions on an app's screen
    fun launch(displayId: Int, e: AppEntry) {
        if (isBlocked(e.pkg, e.label)) return
        sh("am start --display $displayId --windowingMode 1 -f 0x18000000 -n ${e.pkg}/${e.cls}")
    }
    fun tap(d: Int, x: Int, y: Int) = sh("input -d $d tap $x $y")
    fun swipe(d: Int, x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) = sh("input -d $d swipe $x1 $y1 $x2 $y2 $ms")
    fun key(d: Int, code: Int) = sh("input -d $d keyevent $code")
    fun text(d: Int, s: String) {
        if (s.isEmpty()) return
        val safe = s.replace("'", "'\\''").replace(" ", "%s")
        sh("input -d $d text '$safe'")
    }

    fun close() { try { out?.close(); proc?.destroy() } catch (_: Exception) {}; proc = null; out = null }
}
