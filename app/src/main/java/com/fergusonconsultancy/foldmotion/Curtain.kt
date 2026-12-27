package com.fergusonconsultancy.foldmotion

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * The curtain (Job 8, 27 Dec 2026): the main screen is black before anything of it is seen.
 *
 * When One UI switches screens before the hinge has reported, Fold Motion hears of the opening only
 * once the page is already showing, and its own window still has to grow and draw. However quick that
 * is, it is too late. So four black leaves wait just outside the cover's edges, already drawn. Each
 * hangs from one corner of the display, set in from it by the cover's short side on both axes:
 *
 *  - On the cover, whichever way round it is held, that puts all four past its edge: nothing is
 *    seen, and no touch can land on them.
 *  - On the main screen, at least twice as wide and as tall as the cover's short side, the same four
 *    places overlap to cover it whole.
 *
 * Android places windows itself as it changes screens, so the leaves arrive with the main screen and
 * wait for nothing from this app. [FoldMotionService] takes them down once its own black is drawn.
 */
class Curtain(private val service: Context) {

    private var host: Glass? = null
    private var leaves: List<View> = emptyList()

    val up get() = leaves.isNotEmpty()

    /** Hangs the leaves around the cover. [short] is its short side, [long] the main screen's long one. */
    fun raise(on: Glass, short: Int, long: Int) {
        if (up && host === on) return
        lower()
        if (short <= 0 || long <= short) return
        val hung = ArrayList<View>(4)
        runCatching {
            for (gravity in CORNERS) {
                val leaf = View(on.view.context).apply {
                    setBackgroundColor(Color.BLACK)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                on.windows.addView(leaf, params(on, gravity, short, long - short))
                hung += leaf
            }
        }.onFailure { EventLog.add(service, "Curtain unavailable: ${it.javaClass.simpleName}") }
        host = on
        leaves = hung
        if (hung.size < CORNERS.size) lower()
    }

    fun lower() {
        val from = host
        leaves.forEach { leaf -> runCatching { from?.windows?.removeViewImmediate(leaf) } }
        leaves = emptyList()
        host = null
    }

    /** The window these hang in is going (Accessibility access switched off). */
    fun lowerFrom(glass: Glass) { if (host === glass) lower() }

    private fun params(on: Glass, corner: Int, inset: Int, size: Int) = WindowManager.LayoutParams(
        size, size, on.params.type,
        // Android draws an app's overlay fully black only if it takes touches; above the lock
        // screen the window is trusted, so there it lets them through (see setActiveWindow)
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (on.overLock) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
        PixelFormat.OPAQUE
    ).apply {
        gravity = corner
        x = inset
        y = inset
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "FoldMotionCurtain"
        // In place at once, not sliding there from where it hung on the cover
        if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
    }

    private companion object {
        val CORNERS = intArrayOf(
            Gravity.TOP or Gravity.LEFT, Gravity.TOP or Gravity.RIGHT,
            Gravity.BOTTOM or Gravity.LEFT, Gravity.BOTTOM or Gravity.RIGHT
        )
    }
}
