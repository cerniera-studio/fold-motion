package com.fergusonconsultancy.foldmotion

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * A window the light is drawn in. There are two: Fold Motion's own, which Android keeps beneath the
 * lock screen, and Chiavistello's, which lies above it. Only one is ever in use at a time.
 */
class Glass(
    val view: FoldOverlayView,
    val windows: WindowManager,
    val params: WindowManager.LayoutParams,
    /** Lies above the lock screen: trusted by Android, so it can be opaque and still let every touch through. */
    val overLock: Boolean
)

/**
 * Chiavistello, the latch (26 Dec 2026): the opening on the lock screen; and Ritorno, the return
 * (31 Dec 2026): a close's light finishing on a locked cover.
 *
 * Android draws the lock screen above every ordinary overlay, and hides it (clock, notifications and
 * all) while a "show when locked" screen is in front. The one window an app may lay over the lock
 * screen as it stands is an accessibility service's, so that is all this service is: a pane of glass,
 * one invisible pixel until a fold needs it. It asks for no events, cannot read the screen,
 * and never takes a touch, so a swipe, a PIN or a fingerprint carries on beneath the light.
 * [FoldMotionService] decides when it is used and plays the same light on it as anywhere else.
 */
class LockLight : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        remove()
        runCatching {
            val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            val ctx = createWindowContext(display, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
            val windows = ctx.getSystemService(WindowManager::class.java)
            val params = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                // Trusted here, so always solid: at rest it draws nothing, and its black never fades in
                alpha = 1f
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                title = "FoldMotionLockLight"
                gravity = Gravity.TOP or Gravity.START
            }
            val view = FoldOverlayView(ctx).apply {
                visibility = View.VISIBLE
                // Light, not content: a screen reader has nothing to say about it
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            windows.addView(view, params)
            glass = Glass(view, windows, params, overLock = true)
            onChange?.invoke(null)
            EventLog.add(this, "Lock screen access on: folds can play over the lock screen")
        }.onFailure { EventLog.add(this, "Lock screen window unavailable: ${it.javaClass.simpleName}") }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        remove()
        super.onDestroy()
    }

    private fun remove() {
        val g = glass ?: return
        glass = null
        onChange?.invoke(g)
        runCatching { g.windows.removeViewImmediate(g.view) }
    }

    companion object {
        /** The pane above the lock screen, while Android has the service connected. Main thread only. */
        var glass: Glass? = null
            private set

        /** Told when the pane comes, or (with the pane itself) goes, so the curtain can follow. Main thread only. */
        var onChange: ((gone: Glass?) -> Unit)? = null

        fun component(context: Context) = ComponentName(context, LockLight::class.java)

        /** Switched on in Android's Accessibility settings, whether or not Android has it running. */
        fun allowed(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':').any { ComponentName.unflattenFromString(it) == component(context) }
    }
}
