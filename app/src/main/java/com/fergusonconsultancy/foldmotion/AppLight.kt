package com.fergusonconsultancy.foldmotion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import java.util.concurrent.ConcurrentHashMap

/**
 * Soglia ("threshold", 13 Dec 2026): Travaso's liquid takes the colour of the app the screen
 * opens onto, so unfolding looks like going into that app, not a flourish before it.
 *
 * Which app: Fold Taskbar's accessibility service already follows the app in front and tells
 * Fold Motion each time it changes ([FRONT_APP]). Without the Taskbar, Usage access is asked
 * for and the last app resumed is read from UsageStatsManager. On the home screen the liquid
 * keeps your wallpaper's colours.
 *
 * Which colour: the app's own icon, drawn small, its most vivid hue averaged. Worked out once
 * per app, the moment the app comes to the front, so it is ready before the hinge moves.
 */
object AppLight {
    /** Sent by Fold Taskbar when the app in front changes: extras "package", "home". */
    const val FRONT_APP = "com.cerniera.FRONT_APP"
    /** Sent to Fold Taskbar when Fold Motion starts, asking for the app in front now. */
    const val ASK_FRONT = "com.cerniera.ASK_FRONT_APP"
    const val TASKBAR = "com.fergusonconsultancy.foldtaskbar"

    /** The app in front as last reported, and whether it is a home screen. */
    @Volatile var front: String? = null
        private set
    @Volatile var frontIsHome = false
        private set
    /** The last app in front that was neither a home screen nor Fold Motion: the settings preview. */
    @Volatile var lastApp: String? = null
        private set
    /** Whether Fold Taskbar has spoken since this process started. */
    @Volatile var heardTaskbar = false
        private set

    private val cache = ConcurrentHashMap<String, Pair<Int, Int>>()
    /** A neutral icon (black and white, grey): an ivory light with a touch of champagne, so the liquid still reads. */
    private val NEUTRAL = android.graphics.Color.rgb(234, 226, 210) to android.graphics.Color.rgb(255, 252, 246)

    val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val pkg = i.getStringExtra("package")?.takeIf { it.isNotBlank() } ?: return
            heard(c.applicationContext, pkg, i.getBooleanExtra("home", false))
        }
    }

    fun ask(c: Context) = runCatching { c.sendBroadcast(Intent(ASK_FRONT).setPackage(TASKBAR)) }

    private fun heard(c: Context, pkg: String, home: Boolean) {
        heardTaskbar = true
        val changed = pkg != front
        front = pkg; frontIsHome = home
        if (!home && pkg != c.packageName) lastApp = pkg
        // Worked out now, off the main thread, so the colour is waiting when the hinge moves
        if (changed && !home && !cache.containsKey(pkg)) Thread { colours(c, pkg) }.start()
    }

    /**
     * The glow and core for the app in front, or null for "use your colours" (the home screen, or
     * no app known). [preview] (settings) uses the last app you had open instead.
     */
    fun light(c: Context, preview: Boolean = false): Pair<Int, Int>? {
        val pkg = if (preview) (lastApp ?: usageFront(c)) else {
            if (heardTaskbar) { if (frontIsHome) return null; front } else usageFront(c)
        } ?: return null
        if (pkg in homes(c)) return null
        val out = colours(c, pkg)
        EventLog.add(c, "Soglia: light from ${label(c, pkg)}${if (heardTaskbar) " (Fold Taskbar)" else " (Usage access)"}${if (out === NEUTRAL) ", neutral" else ""}")
        return out
    }

    /** The app's display name, for the log and the settings line. */
    fun label(c: Context, pkg: String): String = runCatching {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun homes(c: Context): Set<String> = runCatching {
        c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    private fun colours(c: Context, pkg: String): Pair<Int, Int> = cache.getOrPut(pkg) {
        val px = runCatching { iconPixels(c, pkg) }.getOrNull()
        val vivid = px?.let { pick(it) }
        if (vivid == null) NEUTRAL else lightFrom(vivid)
    }

    /** The icon drawn at 48 px, inside its circle (the corners are the launcher's mask, not the app's colour). */
    private fun iconPixels(c: Context, pkg: String): IntArray {
        val d = c.packageManager.getApplicationIcon(pkg)
        val n = 48
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, n, n)
        d.draw(Canvas(bmp))
        val px = IntArray(n * n)
        bmp.getPixels(px, 0, n, 0, 0, n, n)
        bmp.recycle()
        val r2 = (n / 2f) * (n / 2f) * 0.9f
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x - n / 2f + 0.5f; val dy = y - n / 2f + 0.5f
            if (dx * dx + dy * dy > r2) px[y * n + x] = 0
        }
        return px
    }

    /**
     * The icon's colour, or null when it has none worth carrying (black and white, grey).
     * Pixels are weighed by how vivid they are (saturation × brightness); hues gather in 24
     * buckets of 15°; the heaviest bucket and its two neighbours are averaged. Pure: no Android.
     */
    fun pick(px: IntArray): Int? {
        val weight = FloatArray(24); val rs = FloatArray(24); val gs = FloatArray(24); val bs = FloatArray(24)
        var opaque = 0; var vividSum = 0f
        val hsv = FloatArray(3)
        for (p in px) {
            if ((p ushr 24) < 200) continue
            opaque++
            val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
            hsv(r, g, b, hsv)
            val w = hsv[1] * hsv[2]
            vividSum += w
            if (hsv[1] < 0.2f || hsv[2] < 0.2f) continue
            val k = ((hsv[0] / 15f).toInt()).coerceIn(0, 23)
            weight[k] += w; rs[k] += r * w; gs[k] += g * w; bs[k] += b * w
        }
        if (opaque < 40 || vividSum / opaque < 0.10f) return null
        var best = 0
        for (k in 1 until 24) if (weight[k] > weight[best]) best = k
        if (weight[best] <= 0f) return null
        var w = 0f; var r = 0f; var g = 0f; var b = 0f
        for (k in intArrayOf((best + 23) % 24, best, (best + 1) % 24)) { w += weight[k]; r += rs[k]; g += gs[k]; b += bs[k] }
        return (0xFF shl 24) or ((r / w).toInt().coerceIn(0, 255) shl 16) or ((g / w).toInt().coerceIn(0, 255) shl 8) or (b / w).toInt().coerceIn(0, 255)
    }

    /**
     * Light, not paint, as the theme's rim: the app's hue kept as it is (it is the app's identity,
     * so not warmed), saturation held between 0.30 and 0.72, brightness at least 0.88; the core a
     * near-white tinted by it, the one highlight.
     */
    fun lightFrom(colour: Int): Pair<Int, Int> {
        val hsv = FloatArray(3)
        hsv((colour shr 16) and 255, (colour shr 8) and 255, colour and 255, hsv)
        hsv[1] = hsv[1].coerceIn(0.30f, 0.72f)
        hsv[2] = hsv[2].coerceAtLeast(0.88f)
        val glow = android.graphics.Color.HSVToColor(hsv)
        val core = android.graphics.Color.rgb(
            255 - (255 - android.graphics.Color.red(glow)) / 5,
            255 - (255 - android.graphics.Color.green(glow)) / 5,
            255 - (255 - android.graphics.Color.blue(glow)) / 5)
        return glow to core
    }

    private fun hsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val max = maxOf(rf, gf, bf); val min = minOf(rf, gf, bf); val d = max - min
        val h = when {
            d == 0f -> 0f
            max == rf -> 60f * (((gf - bf) / d) % 6f)
            max == gf -> 60f * ((bf - rf) / d + 2f)
            else -> 60f * ((rf - gf) / d + 4f)
        }
        out[0] = (h + 360f) % 360f
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }

    // ---- Usage access: the fallback without Fold Taskbar ---------------------------------

    fun usageAllowed(c: Context): Boolean = runCatching {
        val ops = c.getSystemService(android.app.AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.packageName) ==
            android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** The last app resumed in the past half hour, other than Fold Motion; null without Usage access. */
    private fun usageFront(c: Context): String? {
        if (!usageAllowed(c)) return null
        return runCatching {
            val usm = c.getSystemService(android.app.usage.UsageStatsManager::class.java)
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 30 * 60_000L, now)
            val e = android.app.usage.UsageEvents.Event()
            var last: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED && e.packageName != c.packageName) last = e.packageName
            }
            last
        }.getOrNull()
    }

    /** Whether Fold Taskbar is installed at all (it may still be switched off). */
    fun taskbarInstalled(c: Context) = runCatching { c.packageManager.getPackageInfo(TASKBAR, 0); true }.getOrDefault(false)
}
