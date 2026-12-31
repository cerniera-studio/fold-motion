package com.fergusonconsultancy.foldmotion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.Display
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Closing: De Stijl, One Plane in Visconti green on the main screen, with
 * haptic ticks timed to the light. The moment One UI switches to the cover,
 * the overlay is cleared so the cover arrives untouched.
 *
 * Opening: Crease Split, played as a reveal on the main screen. When the
 * hinge reports 90 degrees on the cover, the overlay goes black at once
 * (ARMED), so the main screen is already covered when it lights. After One UI
 * switches, the reveal starts at once (REVEALING). Timers that do not rely
 * on Android's frame signal guarantee the overlay is gone on time.
 *
 * Trigger: Android's hinge sensor, which on the Fold8 Ultra only reports
 * 0, 90 and 180 degrees.
 */
class FoldMotionService : Service(), SensorEventListener {

    private enum class Phase { IDLE, PLAYING, HOLDING, FADING, ARMED, WAITING_PANEL, AWAIT_UNLOCK, REVEALING, COVER_POUR }

    private lateinit var sensorManager: SensorManager
    private var hingeSensor: Sensor? = null
    private var hingeSensorPlain: Sensor? = null
    /** True while the hinge sensors are registered, so waking the screen doesn't register them twice. */
    private var listening = false

    private lateinit var windowManager: WindowManager
    private var windowContext: Context? = null
    /** Fold Motion's own window, beneath the lock screen. */
    private var own: Glass? = null
    /** The window in use: [own], or Chiavistello's above the lock screen. Always [own] at rest. */
    private var glass: Glass? = null
    private val overlay: FoldOverlayView? get() = glass?.view
    private var display: Display? = null

    /** Black waiting past the cover's edges, so the main screen is covered as it arrives (Job 8). */
    private val curtain by lazy { Curtain(this) }
    /** Our own black has been drawn over the main screen, and the curtain is about to come down. */
    private var handingOver = false
    /** Counts the hand-overs, so proof that comes late never brings down a later curtain. */
    private var handOverId = 0
    private var lastCoverAt = 0L
    /** When the main screen was first seen lit during this opening; 0 while it is dark. */
    private var litAt = 0L
    private var litFrames = 0
    /** This opening is drawn above the lock screen, over which no touch may ever be held up. */
    private var overLocked = false
    private val curtainDown = Runnable { handingOver = false; if (notifiedInner || innerShowingNow()) curtain.lower() }
    /** The main screen is showing, nothing is playing and the curtain is still there: it must never stay. */
    private val curtainCheck = Runnable {
        if (curtain.up && phase == Phase.IDLE && innerShowingNow()) {
            EventLog.add(this, "Curtain found on the main screen with nothing playing: taken down")
            curtain.lower()
        }
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) {
            if (id != Display.DEFAULT_DISPLAY || !curtain.up || !innerShowingNow()) return
            mainHandler.removeCallbacks(curtainCheck)
            mainHandler.postDelayed(curtainCheck, MotionConfig.CURTAIN_CHECK_MS)
        }
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    private var lastAngle = -1f
    private var lastStepAt = 0L
    private var currentInner = false

    private var phase = Phase.IDLE
    private var phaseAt = 0L
    private var playMs = MotionConfig.EFFECT_MS.toFloat()
    private var revealMs = MotionConfig.REVEAL_MS.toFloat()
    private var switchedAt = 0L
    private var fadeFrom = 1f
    private var ticking = false

    private val haptics by lazy { Haptics(this) }

    /** Scatto: how slowly the last close and open were made (0 a flick, 1 slow), from Concentrato's reading. */
    private var closeSlowness = 0.5f
    private var openSlowness = 0.5f

    /** Scatto: how many ms before the climax each sequence must start, so its climax lands on the light's (21 Nov). */
    private var closeLead = 0
    private var releaseLead = 0

    /** Scatto: the close was felt for this fold (by the light's climax, or by the switch when nothing played). */
    private var closeFelt = false

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** If Android has delivered no frames shortly after a run starts, say so in the log. */
    private val frameCheck = Runnable {
        if (phase == Phase.PLAYING && stats.result() == null) {
            EventLog.add(this, "WARNING: Android delivered no animation frames in ${FRAME_CHECK_MS}ms")
        }
    }

    /**
     * Hard stops that do not depend on Android's frame signal. On 14 Oct the
     * frame signal stalled for 5 to 10 seconds after the switch to the main
     * screen, which left it dimmed; these clear the overlay on time regardless.
     */
    private val revealDeadline = Runnable {
        if (phase == Phase.REVEALING) {
            EventLog.add(this, "Reveal deadline: frames stalled after ${overlay?.drawCount ?: 0} drawn, screen cleared")
            finish()
        }
    }
    private val armDeadline = Runnable {
        if (phase == Phase.ARMED) {
            EventLog.add(this, "No switch to the main screen within ${MotionConfig.ARM_TIMEOUT_MS}ms: cover cleared")
            finish()
        }
    }

    /**
     * Chiavistello: One UI switched to the main screen before the phone had woken. The glass is
     * already black above the lock screen; the reveal waits for the screen, so the light isn't
     * spent on dark glass. Timed on the clock that runs through sleep: a phone that stays asleep
     * and is woken later must not find it still waiting.
     */
    private var wakeFrom = 0L
    private val wakeCheck = object : Runnable {
        override fun run() {
            if (phase != Phase.ARMED || wakeFrom == 0L) return
            val waited = SystemClock.elapsedRealtime() - wakeFrom
            when {
                waited > MotionConfig.ARM_TIMEOUT_MS -> {
                    EventLog.add(this@FoldMotionService, "Opened, but the phone stayed asleep: cleared")
                    finish()
                }
                isInteractive() -> { wakeFrom = 0L; startReveal() }
                else -> mainHandler.postDelayed(this, MotionConfig.WAKE_CHECK_MS)
            }
        }
    }

    private var firstRevealFrameLogged = false
    private var releaseDone = false
    private var touchDone = false
    /** Opening onto the lock screen: give up if it is not unlocked within this window. */
    private val unlockDeadline = Runnable {
        if (phase == Phase.AWAIT_UNLOCK) {
            EventLog.add(this, "Still locked after ${MotionConfig.UNLOCK_WAIT_MS}ms: reveal skipped")
            finish()
        }
    }
    private var lastOpenStepAt = 0L
    private var lastInnerSwitchAt = 0L

    // The closing plan: build-up until finaleAt, then the finale from finaleFromP to black
    private var finaleAt = 0f
    private var finaleMs = MotionConfig.FINALE_MS.toFloat()
    private var finaleFromP = MotionConfig.BUILD_END

    /** How long the build-up was planned to take; finaleAt moves, this does not. */
    private var buildMs = 1f

    /**
     * A slow close (26 Nov 2026): the plan is made from how fast this owner usually closes, so
     * a slower close used to finish, hold black, time out, fade back and then play again when
     * the hinge finally reported shut. Now, if the build-up runs out before the hinge has
     * reported closed, the effect waits for it: the build-up keeps going, ever more slowly
     * towards contact, and the finale plays the moment the hinge says shut. True from then
     * until the hinge reports, or the wait gives up (the phone held part-folded).
     */
    private var awaitingHinge = false
    private var hingeShut = false
    private var waitFrom = 0L
    private val hingeTurn = HingeTurn()

    /**
     * Flex Mode (23 Dec 2026): this fold's close was given back because the phone is held
     * half-folded. Until it opens or shuts, nothing plays again: a late 90 degree report or a
     * shift of the hinge is not a new close. Shutting it from here plays the finale alone.
     */
    private var restingHalf = false
        set(v) { field = v; if (v) restAt = SystemClock.uptimeMillis() }
    private var restAt = 0L
    private var flatSince = 0L

    /**
     * Opened flat since coming to rest, and for longer than a blip. A flat posture from before the
     * rest doesn't count: Android can report half-opened late, after the screen was given back,
     * which played the close over again (found on the emulated foldable, 23 Dec 2026).
     */
    private fun flatSinceRest(now: Long) = flatSince > restAt && now - flatSince >= MotionConfig.FLAT_BLIP_MS

    /** A close must never outlive this, even if Android's frame signal stalls. */
    private val closeDeadline = Runnable {
        if (phase == Phase.PLAYING || phase == Phase.HOLDING || phase == Phase.FADING) {
            EventLog.add(this, "Close deadline: frames stalled, screen cleared")
            restingHalf = true
            finish()
        }
    }

    /**
     * Ritorno, the return (31 Dec 2026): when a close was shut whose light has not yet reached the
     * cover, because the cover was dark. If it lights within [MotionConfig.RETURN_WAIT_MS], the light
     * still arrives; later than that the fold is over, and waking the phone is only waking the phone.
     * On the clock that runs through sleep. 0 when nothing is owed.
     */
    private var returnFrom = 0L
    private fun returnDue() = returnFrom != 0L && SystemClock.elapsedRealtime() - returnFrom <= MotionConfig.RETURN_WAIT_MS

    /** The light on the cover must never outlast its time, least of all over the lock screen. */
    private val coverDeadline = Runnable {
        if (phase == Phase.COVER_POUR) {
            EventLog.add(this, "Cover deadline: frames stalled, cover cleared")
            finish()
        }
    }

    /** What the cover settled to once shut: read a moment later, as Android can lock just after the switch. */
    private var sleptBefore = 0L
    /** Time spent asleep since the phone started: one clock runs through sleep, the other stops. */
    private fun slept() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()
    private val countShut = Runnable {
        if (notifiedInner) return@Runnable
        // Asleep in between: the cover had gone dark, even if it is lit by the time this runs
        val dark = !isInteractive() || slept() - sleptBefore > MotionConfig.SHUT_LOOK_MS
        Status.countClosing(this, dark, lockedNow())
    }

    /** Half-folded and held: the screen goes back to the app. */
    private fun rest(from: Float) {
        awaitingHinge = false
        restingHalf = true
        fadeFrom = from
        enter(Phase.FADING)
    }

    /** Closing progress at t ms into the effect, following the plan. */
    private fun planP(t: Float): Float =
        if (t < finaleAt) {
            // Drawn in by magnetic attraction: unhurried, then a strengthening pull, then contact
            if (awaitingHinge) {
                // Waiting for the hinge (27 Nov 2026): continue from where the build-up ended,
                // never stepping back. Travaso's column keeps sinking towards the crease, ever
                // more slowly, so the motion keeps pace with a slow hand; the lamp effects hold
                // at the build-up's end, short of their contact
                val since = (t - buildMs).coerceAtLeast(0f)
                if (MotionConfig.CLOSING_EFFECT == MotionConfig.Effect.TRAVASO)
                    MotionConfig.BUILD_END + (MotionConfig.TRAVASO_CREEP_P - MotionConfig.BUILD_END) *
                        (1f - kotlin.math.exp(-since / (MotionConfig.TRAVASO_CREEP_MS * animScale().coerceAtLeast(0.01f))))
                else MotionConfig.BUILD_END
            } else MotionConfig.BUILD_END * FoldMath.magnetIn(FoldMath.clamp(t / buildMs.coerceAtLeast(1f)))
        } else {
            val u = FoldMath.clamp((t - finaleAt) / finaleMs)
            // The finale settles rather than stops: smoothstep, so it eases out to black
            finaleFromP + (1f - finaleFromP) * FoldMath.smooth(u)
        }

    // Fold posture from Jetpack WindowManager. FLAT to HALF_OPENED is the moment a close
    // begins, well before the coarse hinge sensor reports 90 degrees, and on fast closes
    // the hinge sensor sometimes reported only after One UI had already switched (16 Oct).
    private var postureFlat: Boolean? = null
    private var postureTracker: androidx.window.java.layout.WindowInfoTrackerCallbackAdapter? = null
    private val postureListener = androidx.core.util.Consumer<androidx.window.layout.WindowLayoutInfo> { info ->
        onPosture(info)
    }
    /** When the reveal began waiting for the main screen to report it is lit. */
    private var panelWaitFrom = 0L
    private var panelLit = false

    companion object {
        /** True while the service is alive in this process; shown on the home screen. */
        @Volatile var running = false

        /** Idle window size in pixels: present, so the app keeps its frame signal, but invisible. */
        private const val IDLE_SIZE = 1

        /** The transitions that carry on onto the cover after a close. */
        private val COVER_EFFECTS = setOf(
            MotionConfig.Effect.TRAVASO, MotionConfig.Effect.FANALE,
            MotionConfig.Effect.FANALE_REVERSE, MotionConfig.Effect.CIRCUITO
        )
        private const val FRAME_CHECK_MS = 250L
    }
    private var tickDone = false
    private var clickDone = false

    /** When the current close's effect started, for learning the switch timing. */
    private var playStartAt = 0L
    private val stats = FrameStats()

    /** Screen state as last reported by One UI's switch notifications; used only to detect switches. */
    private var notifiedInner = false

    private val frameCallback = Choreographer.FrameCallback { t -> onFrame(t) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                // The hinge sensor stays registered while the screen is off: opening a sleeping
                // phone is exactly when the 0 to 90 degree step matters most. It reports only
                // on change (three positions), so the cost is negligible.
                Intent.ACTION_SCREEN_OFF -> {
                    Ambient.stop(sensorManager)
                    // Shut, and dark before the light could cross: owed, if the cover lights straight away
                    if (!isInteractive() && (phase == Phase.PLAYING || phase == Phase.HOLDING || (phase == Phase.COVER_POUR && !panelLit)) &&
                        MotionConfig.CLOSING_EFFECT in COVER_EFFECTS) returnFrom = SystemClock.elapsedRealtime()
                    // Heard late, after the phone has woken again, it must not cut an opening short
                    if (phase != Phase.ARMED && phase != Phase.AWAIT_UNLOCK && !isInteractive()) finish()
                    EventLog.add(context, "Screen off (still listening for the hinge)")
                }
                Intent.ACTION_SCREEN_ON -> {
                    startListening()
                    if (phase == Phase.IDLE) setCurtain()
                    Ambient.start(sensorManager)
                    EventLog.add(context, "Screen on")
                    if (phase == Phase.IDLE && !notifiedInner && returnDue()) startCoverPour(woken = true)
                }
                Intent.ACTION_USER_PRESENT -> {
                    if (phase == Phase.AWAIT_UNLOCK) {
                        EventLog.add(context, "Unlocked: reveal starts now")
                        mainHandler.removeCallbacks(unlockDeadline)
                        switchedAt = SystemClock.uptimeMillis()
                        startReveal(afterUnlock = true)
                    }
                }
            }
        }
    }

    /** One UI switching between cover and inner screens. */
    private val displayCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(config: Configuration) {
            val inner = FoldMath.isInnerShape(config.screenWidthDp.toFloat(), config.screenHeightDp.toFloat())
            if (inner == notifiedInner) {
                // Turned while it opens: the light is drawn to the screen's new shape
                if (inner && phase == Phase.REVEALING) fitToMain()
                // A lock screen stands upright whichever way the page beneath was turned
                if (!inner && phase == Phase.COVER_POUR) fitToCover()
                return
            }
            notifiedInner = inner
            currentInner = inner
            val now = SystemClock.uptimeMillis()

            // Travaso: a close that played on the inner screen carries on onto the cover
            // Every transition carries on onto the cover (27 Nov 2026), as Travaso does
            // So does one shut from Flex Mode, whose light had already left the main screen
            val pourDue = !inner && MotionConfig.CLOSING_EFFECT in COVER_EFFECTS && animScale() > 0f &&
                (phase == Phase.PLAYING || phase == Phase.HOLDING || restingHalf || returnDue())
            restingHalf = false
            if (!inner) {
                // Scatto: a close with no transition (or one cut short before its climax) is still felt
                if (!closeFelt && isInteractive()) {
                    closeFelt = true
                    haptics.click(if (phase == Phase.PLAYING) closeSlowness else 0.5f)
                    EventLog.add(this@FoldMotionService, "Scatto: close felt at the switch")
                }
                // Closed: learn from this close, and record how the run went
                if (playStartAt != 0L && (phase == Phase.PLAYING || phase == Phase.HOLDING)) {
                    Timing.record(this@FoldMotionService, now - playStartAt)
                    if (phase == Phase.PLAYING) {
                        saveRun((elapsed() / playMs * 100f).roundToInt().coerceIn(0, 99))
                    }
                }
            } else if (isInteractive() && phase != Phase.ARMED && !catchUpDue()) {
                // Opened without a reveal: a low settle as the inner screen arrives
                haptics.settle(0.5f)
            }

            playStartAt = 0L
            if (inner) closeFelt = false
            EventLog.add(this@FoldMotionService, if (inner) "One UI switched to the inner screen" + (if (curtain.up) ", already covered" else ", not covered beforehand") else "One UI switched to the cover")
            recordSwitch(inner)
            if (inner && !curtain.up && animScale() > 0f) Status.uncleanOpening(this@FoldMotionService,
                "no black was waiting (${phase.name.lowercase()}, ${if (lastCoverAt > 0L) "${now - lastCoverAt}ms after closing" else "first opening"})")
            if (!inner) {
                lastCoverAt = now
                sleptBefore = slept()
                mainHandler.removeCallbacks(countShut)
                mainHandler.postDelayed(countShut, MotionConfig.SHUT_LOOK_MS)
            } else returnFrom = 0L
            if (inner) Status.countOpening(this@FoldMotionService, lockedNow())
            if (inner) { lastInnerSwitchAt = now; noteMain() }
            // Opened again while the light was still crossing the cover: that light is over, and this
            // is an opening like any other (until 27 Dec 2026 it was skipped, and the page just appeared)
            if (inner && phase == Phase.COVER_POUR) {
                EventLog.add(this@FoldMotionService, "Opened again during the cover's arrival")
                overlay?.coverPour = false
                overlay?.clearAll()
                mainHandler.removeCallbacks(coverDeadline)
                phase = Phase.IDLE
                setActiveWindow(false)
                glass = own
            }
            if (inner && phase == Phase.ARMED) {
                // Reveal straight away; no waiting on the panel, which stalled on 14 Oct
                switchedAt = now
                if (glass?.overLock == true && !isInteractive()) awaitWake() else startReveal()
                return
            }
            // Asleep, and the switch came before the hinge reported: cover the lock screen while the
            // glass is still dark, and open onto it as it lights
            if (inner && MotionConfig.CATCH_UP_REVEAL && phase == Phase.IDLE && !isInteractive() && animScale() > 0f && lockGlass() != null) {
                EventLog.add(this@FoldMotionService, "Opened asleep, before the hinge reported: covered, waiting to wake")
                switchedAt = now
                glass = openingGlass()
                overlay?.mode = FoldOverlayView.Mode.OPEN
                overlay?.show(1f)
                enter(Phase.ARMED)
                awaitWake()
                return
            }
            if (inner && catchUpDue()) {
                // One UI switched before the hinge sensor reported the opening (seen on
                // 15 Oct: the switch arrived first, the 0 to 90 degree step after it).
                // Cover and reveal now rather than skip the effect.
                EventLog.add(this@FoldMotionService, "Switch came before the hinge reported opening: catch-up reveal")
                switchedAt = now
                glass = openingGlass()
                overlay?.mode = FoldOverlayView.Mode.OPEN
                overlay?.show(1f)
                enter(Phase.ARMED)
                startReveal()
                return
            }
            // The curtain waits from the moment the cover shows, not once its light has finished
            // and before it begins, so a quick reopening finds it there
            if (pourDue) { setCurtain(); startCoverPour(); return }
            // Otherwise the arriving screen is always clean
            finish()
        }

        @Deprecated("Required override")
        override fun onLowMemory() = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        MotionConfig.apply(this)
        startAsForeground()
        running = true
        Status.mark(this, Status.STARTED)
        HealJob.schedule(this)
        installCrashRecorder()

        if (!Settings.canDrawOverlays(this)) {
            EventLog.add(this, "Service stopped: display over other apps not allowed")
            stopSelf(); return
        }

        sensorManager = getSystemService(SensorManager::class.java)
        // Both variants of the hinge sensor. The wake-up variant alone may not be
        // delivered to an app in the background on some phones; listening to both
        // and ignoring duplicates costs nothing.
        hingeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE, true)
        hingeSensorPlain = sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE, false)
        if (hingeSensor == null && hingeSensorPlain == null) {
            hingeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)
        }
        if (hingeSensor == null && hingeSensorPlain == null) {
            EventLog.add(this, "Service stopped: no hinge sensor")
            stopSelf(); return
        }
        EventLog.add(
            this,
            "Service started (hinge sensors: wake-up ${if (hingeSensor != null) "yes" else "no"}, " +
                "plain ${if (hingeSensorPlain != null) "yes" else "no"})"
        )

        addOverlay()
        startListening()
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, mainHandler)
        LockLight.onChange = { gone -> if (gone != null) curtain.lowerFrom(gone); setCurtain() }
        noteMain()
        setCurtain()
        // The room's light, read while the screen is on so a reading is ready when a fold begins
        Ambient.start(sensorManager)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        // Soglia (13 Dec 2026): Fold Taskbar says which app is in front, so Travaso can take its colour.
        // Exported because it comes from another app; what it carries is only a package name.
        val front = IntentFilter(AppLight.FRONT_APP)
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(AppLight.receiver, front, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(AppLight.receiver, front)
        AppLight.ask(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        EventLog.add(this, "Service stopped")
        running = false
        getSharedPreferences("fold_motion", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(choiceListener)
        stopListening()
        if (::sensorManager.isInitialized) Ambient.stop(sensorManager)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        mainHandler.removeCallbacks(curtainDown)
        mainHandler.removeCallbacks(curtainCheck)
        mainHandler.removeCallbacks(countShut)
        mainHandler.removeCallbacks(coverDeadline)
        curtain.lower()
        LockLight.onChange = null
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(AppLight.receiver) }
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        windowContext?.let { runCatching { it.unregisterComponentCallbacks(displayCallbacks) } }
        runCatching { postureTracker?.removeWindowLayoutInfoListener(postureListener) }
        own?.let { g -> runCatching { g.windows.removeView(g.view) } }
        own = null
        glass = null
        super.onDestroy()
    }

    /**
     * Reads the shape of the screen actually showing right now, rather than
     * relying only on One UI's switch notifications, which can be missed (for
     * example when the phone closes as the screen locks). A missed one used to
     * leave the app thinking the cover was showing, so closing never triggered.
     */
    private fun innerShowingNow(): Boolean = runCatching {
        val b = windowManager.currentWindowMetrics.bounds
        FoldMath.isInnerShape(b.width().toFloat(), b.height().toFloat())
    }.getOrDefault(currentInner)

    // region Overlay window

    private fun addOverlay() {
        // One logical display follows whichever panel is active
        val d = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        display = d
        val ctx = createWindowContext(d, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        windowContext = ctx
        windowManager = ctx.getSystemService(WindowManager::class.java)

        // Starts as an invisible 1x1 pixel. It is never hidden: an app with nothing
        // visible on screen stops receiving Android's frame signal (vsync), which
        // is why the effect never ticked while another app was in front.
        val params = WindowManager.LayoutParams(
            IDLE_SIZE,
            IDLE_SIZE,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = MotionConfig.IDLE_WINDOW_ALPHA
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "FoldMotionOverlay"
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = 0
            y = 0
        }

        val config = ctx.resources.configuration
        currentInner = FoldMath.isInnerShape(config.screenWidthDp.toFloat(), config.screenHeightDp.toFloat())
        notifiedInner = currentInner
        ctx.registerComponentCallbacks(displayCallbacks)
        runCatching {
            val tracker = androidx.window.java.layout.WindowInfoTrackerCallbackAdapter(
                androidx.window.layout.WindowInfoTracker.getOrCreate(ctx)
            )
            tracker.addWindowLayoutInfoListener(ctx, mainExecutor, postureListener)
            postureTracker = tracker
        }.onFailure { EventLog.add(this, "Fold posture unavailable: ${it.javaClass.simpleName}") }

        val view = FoldOverlayView(ctx).also {
            it.visibility = View.VISIBLE
            windowManager.addView(it, params)
        }
        own = Glass(view, windowManager, params, overLock = false)
        glass = own
    }

    private fun lockedNow(): Boolean = runCatching {
        getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    }.getOrDefault(false)

    /** Chiavistello's pane above the lock screen, when it is wanted and Android has allowed it. */
    private fun lockGlass(): Glass? = if (MotionConfig.overLock(this)) LockLight.glass else null

    /** Where an opening starting now is drawn: above the lock screen when it is showing, or about to. */
    /**
     * With the access, that is every opening (27 Dec 2026), not only those onto the lock screen: some
     * apps (Android's Settings is one) hide every ordinary overlay, so over them the page came with no light.
     */
    private fun openingGlass(): Glass? {
        val above = lockGlass()
        overLocked = above != null && (lockedNow() || !isInteractive())
        return above ?: own
    }

    /** The main screen's real size and crease, for the light to be drawn to. */
    private fun fitToMain() {
        runCatching {
            val b = windowManager.currentWindowMetrics.bounds
            overlay?.setContentSize(b.width(), b.height())
            overlay?.creaseAcross = creaseRunsAcross()
        }
    }

    /**
     * The curtain waits whenever the cover is showing, above the lock screen if Fold Motion may
     * draw there, and is never left on the main screen.
     */
    private fun setCurtain() {
        mainHandler.removeCallbacks(curtainDown)
        handingOver = false
        handOverId++
        val on = lockGlass() ?: own
        if (!running || on == null || animScale() <= 0f || notifiedInner || innerShowingNow()) { curtain.lower(); return }
        val b = runCatching { windowManager.maximumWindowMetrics.bounds }.getOrNull() ?: return
        curtain.raise(on, minOf(b.width(), b.height()), mainLong())
    }

    /** The main screen's long side, noted each time it shows; until then, longer than any. */
    private fun mainLong(): Int = getSharedPreferences("fold_motion", MODE_PRIVATE).getInt("main_long", MotionConfig.OVERSIZE_MIN_PX)

    private fun noteMain() {
        val b = runCatching { windowManager.maximumWindowMetrics.bounds }.getOrNull() ?: return
        if (!FoldMath.isInnerShape(b.width().toFloat(), b.height().toFloat())) return
        val long = maxOf(b.width(), b.height())
        val prefs = getSharedPreferences("fold_motion", MODE_PRIVATE)
        if (prefs.getInt("main_long", 0) != long) prefs.edit().putInt("main_long", long).apply()
    }

    /**
     * The main screen has arrived behind the curtain, and is lit. The curtain comes down only on
     * Android's word that a frame of our own black is on the display. Drawn is not enough: while it
     * changes screens Android may hold a drawn frame back until every other window is ready.
     */
    private fun handOver(view: View) {
        if (!curtain.up || handingOver || !notifiedInner || view.width <= IDLE_SIZE) return
        // Nothing is drawn while the display is off
        if (display?.state != Display.STATE_ON) return
        val root = view.rootSurfaceControl ?: return
        val id = ++handOverId
        val shown = android.view.SurfaceControl.Transaction().addTransactionCommittedListener(mainExecutor) {
            if (id == handOverId && handingOver) mainHandler.postDelayed(curtainDown, MotionConfig.CURTAIN_HANDOVER_MS)
        }
        handingOver = root.applyTransactionOnDraw(shown)
        view.invalidate()
    }

    private fun awaitWake() {
        mainHandler.removeCallbacks(armDeadline)
        mainHandler.removeCallbacks(wakeCheck)
        wakeFrom = SystemClock.elapsedRealtime()
        mainHandler.post(wakeCheck)
    }

    /**
     * While an effect is on screen: full screen, full opacity so black is truly
     * black, and the panel's top refresh rate so the sweep is smooth. Between
     * effects: an invisible 1x1 pixel at 80% opacity, which costs nothing to
     * composite but keeps the app on Android's frame schedule.
     */
    private fun setActiveWindow(active: Boolean, touchThrough: Boolean = false) {
        val g = glass ?: return
        val view = g.view
        val params = g.params
        // Covering the screen means not letting touches through (27 Nov 2026): Android caps an
        // overlay that has FLAG_NOT_TOUCHABLE at 80% opacity, whatever alpha it asks for (AOSP
        // "Cap alpha to max if SAW + FLAG_NOT_TOUCHABLE"), which left every effect's black
        // see-through. So while an effect covers the screen the window takes touches, briefly,
        // and is drawn fully opaque; touch-through returns with the 80% alpha at the opening's
        // climax (rule 5), between effects, and for the light-only cover arrival
        // Above the lock screen (Chiavistello) Android trusts the window: it is opaque and still
        // lets every touch through, so the lock is never held up, not even while it is covered
        val through = touchThrough || overlay?.coverPour == true || (g.overLock && overLocked)
        // It is solid at rest too: the size and the opacity can reach the glass apart, and for some
        // 50ms the page showed faintly through black at 80% (27 Dec 2026, seen frame by frame)
        val alpha = if (g.overLock || (active && !through)) 1f else MotionConfig.IDLE_WINDOW_ALPHA
        val flags = if (active && !through) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val hz = if (active) display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f else 0f
        // Opening uses a fixed square larger than either panel, so the window is not
        // resized when One UI switches screens. A resize means a new, empty buffer
        // until the next frame is drawn, which is when content could show through.
        val size = when {
            !active -> IDLE_SIZE
            // The cover pour keeps the window it closed with: a resize at the switch means an
            // empty buffer until the next frame, when the cover's content could show
            overlay?.coverPour == true -> WindowManager.LayoutParams.MATCH_PARENT
            overlay?.mode == FoldOverlayView.Mode.OPEN -> oversize()
            else -> WindowManager.LayoutParams.MATCH_PARENT
        }
        if (params.alpha == alpha && params.preferredRefreshRate == hz && params.width == size && params.flags == flags) return
        params.alpha = alpha
        params.flags = flags
        params.preferredRefreshRate = hz
        params.width = size
        params.height = size
        runCatching { g.windows.updateViewLayout(view, params) }
    }

    /** The longest side of any panel this display can show, so one window covers both screens. */
    private fun oversize(): Int {
        val modes = display?.supportedModes?.maxOfOrNull { maxOf(it.physicalWidth, it.physicalHeight) } ?: 0
        val now = runCatching {
            val b = windowManager.maximumWindowMetrics.bounds
            maxOf(b.width(), b.height())
        }.getOrDefault(0)
        return maxOf(modes, now, MotionConfig.OVERSIZE_MIN_PX)
    }

    // endregion

    // region Hinge sensor

    /**
     * The sensors stay registered while the screen is off, so on screen-on this is usually a
     * no-op. Registering an already-registered listener makes Android answer false, which used
     * to be logged as a failure even though the hinge was being heard all along.
     */
    private fun startListening() {
        if (listening) return
        val a = hingeSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } ?: false
        val b = hingeSensorPlain?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } ?: false
        listening = a || b
        if (!listening) EventLog.add(this, "Could not register for hinge events")
    }

    /** Records the reason if the service ever crashes, then lets Android handle it as normal. */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashRecorder) return
        Thread.setDefaultUncaughtExceptionHandler(CrashRecorder(applicationContext, previous))
    }

    private class CrashRecorder(
        val context: Context,
        val next: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                val where = e.stackTrace.firstOrNull { it.className.contains("foldmotion") }
                EventLog.add(context, "CRASH ${e.javaClass.simpleName}: ${e.message} at ${where?.fileName}:${where?.lineNumber}")
                // apply() is asynchronous; give it a moment to reach disk before the process dies
                Thread.sleep(150)
            }
            next?.uncaughtException(t, e)
        }
    }

    private fun stopListening() {
        if (::sensorManager.isInitialized) sensorManager.unregisterListener(this)
        listening = false
        finish()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val angle = event.values[0]
        val previous = lastAngle
        lastAngle = angle
        if (previous < 0f || abs(angle - previous) < MotionConfig.MOVE_THRESHOLD_DEG) return
        val now = SystemClock.uptimeMillis()
        lastStepAt = now

        // Watchdog: nothing should ever run this long. If a sequence got stuck,
        // clear it, otherwise it would silently block every fold after it.
        if (phase != Phase.IDLE && now - phaseAt > MotionConfig.WATCHDOG_MS) finish()

        // Resync which screen is showing while nothing is playing
        val innerNow = innerShowingNow()
        if (phase == Phase.IDLE) currentInner = innerNow

        val closing = angle < previous
        val scale = animScale()
        // The hinge can bounce (180 to 90 to 180) as the phone settles open; a "close"
        // straight after an opening step is that bounce, not a real close
        val bounce = closing && now - lastOpenStepAt < MotionConfig.BOUNCE_GUARD_MS
        if (!closing) lastOpenStepAt = now

        // Record what was seen and decided, for the home screen log
        // Held half-folded: only opening right up or shutting ends it
        if (restingHalf && ((!closing && angle >= 150f) ||
                (postureFlat == true && flatSinceRest(now)))) restingHalf = false
        val held = restingHalf && closing && angle > 1f
        val step = "Hinge ${previous.roundToInt()}° to ${angle.roundToInt()}°"
        val decision = when {
            !closing && phase == Phase.ARMED -> "still opening, cover already blacked out"
            !closing && innerNow -> "opening, main screen already showing"
            !closing && phase != Phase.IDLE -> "opening, another effect is running"
            !closing && scale <= 0f -> "opening, but animations are off in Developer options: skipped"
            !closing -> "opening on the cover: ARMED, reveal to follow"
            phase == Phase.ARMED -> "closed again before the switch: cover cleared"
            !innerNow -> "closing, but the cover is showing: skipped"
            bounce -> "hinge bounced while opening: ignored"
            held -> "held half-folded: ignored"
            phase != Phase.IDLE -> "still closing, effect already playing"
            scale <= 0f -> "closing, but animations are off in Developer options: skipped"
            restingHalf -> "shut from half-folded: finale PLAYED"
            else -> "closing on the inner screen: PLAYED"
        }
        EventLog.add(this, "$step, $decision")

        when {
            // Opening from the cover: black out now, so the main screen is covered when it lights
            phase == Phase.IDLE && !innerNow && !closing && scale > 0f -> {
                glass = openingGlass()
                overlay?.mode = FoldOverlayView.Mode.OPEN
                overlay?.show(1f)
                enter(Phase.ARMED)
                mainHandler.removeCallbacks(armDeadline)
                mainHandler.postDelayed(armDeadline, MotionConfig.ARM_TIMEOUT_MS)
            }
            // Changed their mind and closed again while still on the cover
            phase == Phase.ARMED && closing -> finish()
            // Closing the inner screen
            phase == Phase.IDLE && innerNow && closing && !bounce && !held -> startClose(now, scale, fromHalf = restingHalf)
            // The hinge says closed while still building up (a quicker close than usual, or a slow
            // one the effect has been waiting for): straight to the finale from wherever it is
            phase == Phase.PLAYING && closing && angle <= 1f && elapsed() < finaleAt -> {
                val t = elapsed()
                hingeShut = true
                finaleFromP = planP(t)
                val waited = awaitingHinge
                awaitingHinge = false
                finaleAt = t
                playMs = finaleAt + finaleMs
                EventLog.add(this, if (waited) "Hinge reported closed ${t.roundToInt()}ms in, after a slow close: finale now"
                    else "Hinge reported closed ${t.roundToInt()}ms in: straight to the finale")
            }
            phase == Phase.PLAYING && closing && angle <= 1f -> hingeShut = true
            // Opened back up mid-fold: let the blades go
            (phase == Phase.PLAYING || phase == Phase.HOLDING) && currentInner && !closing -> {
                // Eased back but not opened right up: held half-folded, so don't play again
                if (angle < 150f) restingHalf = true
                fadeFrom = currentProgress()
                enter(Phase.FADING)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // endregion

    // region Animation

    /** Developer options > Animator duration scale. 0 means animations off. */
    /** Opening noticed by the switch alone: phone last seen closed, nothing playing, animations on. */
    private fun catchUpDue(): Boolean =
        MotionConfig.CATCH_UP_REVEAL && phase == Phase.IDLE &&
            isInteractive() && animScale() > 0f

    private fun animScale(): Float = runCatching {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

    private fun elapsed() = (SystemClock.uptimeMillis() - phaseAt).toFloat()

    private fun currentProgress(): Float = when (phase) {
        Phase.PLAYING -> planP(elapsed())
        Phase.HOLDING -> 1f
        else -> 0f
    }

    /** When the cover was blacked out for an opening: the start of Concentrato's speed reading. */
    private var armedAt = 0L

    /**
     * Tells Fold Taskbar (25 Oct 2026) when an opening covers the screen and when the screen is
     * whole again, so the bar makes its entrance as the reveal ends rather than appearing over
     * it. A plain broadcast to that one app; it carries nothing but the phase.
     */
    private fun tellTaskbar(phase: String) {
        runCatching {
            sendBroadcast(android.content.Intent("com.fergusonconsultancy.foldmotion.REVEAL")
                .setPackage("com.fergusonconsultancy.foldtaskbar").putExtra("phase", phase))
        }
    }

    private fun enter(next: Phase) {
        if (next == Phase.ARMED) { armedAt = SystemClock.uptimeMillis(); tellTaskbar("covering") }
        if (animScale() <= 0f) { finish(); return }
        phase = next
        phaseAt = SystemClock.uptimeMillis()
        setActiveWindow(true)
        if (next == Phase.PLAYING) {
            mainHandler.removeCallbacks(frameCheck)
            mainHandler.postDelayed(frameCheck, FRAME_CHECK_MS)
            mainHandler.removeCallbacks(closeDeadline)
            mainHandler.postDelayed(closeDeadline, MotionConfig.CLOSE_DEADLINE_MS)
            hingeTurn.start(sensorManager)
        } else hingeTurn.stop(sensorManager)
        if (!ticking) {
            ticking = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    /** Diagnostics (27 Nov 2026): the window's real state, for when the black fails to cover. */
    private fun logWindow(label: String) {
        val v = overlay ?: return
        val params = glass?.params ?: return
        val loc = IntArray(2).also { runCatching { v.getLocationOnScreen(it) } }
        val touch = when {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0 -> "opaque"
            glass?.overLock == true -> "touch-through, above the lock"
            else -> "touch-through (Android caps at 80%)"
        }
        EventLog.add(this, "Window $label: alpha ${"%.2f".format(params.alpha)} $touch, view ${v.width}x${v.height} at ${loc[0]},${loc[1]}, " +
            "shown ${v.isShown}, attached ${v.isAttachedToWindow}, display ${v.display?.displayId ?: -1} state ${v.display?.state ?: -1}")
    }

    /**
     * The second vessel (27 Nov 2026): once a close has switched to the cover, its light comes back
     * out of the hinge and crosses it.
     *
     * Ritorno (31 Dec 2026): onto a locked cover too. The lock screen lies above every ordinary
     * overlay, so with Chiavistello's access the light is drawn in the pane above it, whether the
     * cover is locked or not: Android can lock it a moment after the switch, half-way through the
     * light. It is light alone, never black, so the clock is readable under it from first to last,
     * and no touch is held. Without the access, only an unlocked cover, as before.
     */
    private fun startCoverPour(woken: Boolean = false) {
        val locked = lockedNow()
        val above = lockGlass()
        if (!isInteractive()) {
            // Never lit for its own sake: a dark cover stays dark, but if it is just about to light, wait
            if (!returnDue()) returnFrom = SystemClock.elapsedRealtime()
            EventLog.add(this, "Cover dark: the light waits ${MotionConfig.RETURN_WAIT_MS}ms for it")
            finish()
            return
        }
        returnFrom = 0L
        if (locked && above == null) {
            EventLog.add(this, "Cover locked, and drawing over it isn't allowed: no arrival")
            finish()
            return
        }
        if (above != null && glass !== above) {
            // The close's black goes with the pane it was drawn in; the cover arrives untouched
            overlay?.clearAll()
            setActiveWindow(false)
            glass = above
        }
        val v = overlay ?: run { finish(); return }
        v.creaseAcross = false
        v.coverPour = true
        v.mode = FoldOverlayView.Mode.OPEN
        // The pane may not be the one the close was drawn in: the same light, by the same hour, as full
        v.brightness = MotionConfig.closeBrightness(this)
        v.density = density(closeSlowness)
        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { hr -> v.setLight(hr, Ambient.darkness(this, hr)) }
        val where = fitToCover()
        v.show(1f)
        val lamp = MotionConfig.CLOSING_EFFECT != MotionConfig.Effect.TRAVASO
        revealMs = (if (lamp) MotionConfig.COVER_LAMP_MS else MotionConfig.COVER_POUR_MS) * animScale().coerceAtLeast(0.01f)
        EventLog.add(this, "Cover arrival (${MotionConfig.CLOSING_EFFECT.name.lowercase()}) from the $where" +
            (if (locked) ", over the lock screen" else "") + if (woken) ", as the cover woke" else "")
        stats.reset()
        panelLit = false
        // Woken: the glass is already lit, so there is nothing to wait for
        panelWaitFrom = SystemClock.uptimeMillis() - if (woken) MotionConfig.COVER_SETTLE_MS else 0L
        enter(Phase.COVER_POUR)
        mainHandler.removeCallbacks(coverDeadline)
        mainHandler.postDelayed(coverDeadline, MotionConfig.COVER_SETTLE_MS + revealMs.toLong() + MotionConfig.COVER_GRACE_MS)
        logWindow("at the cover pour")
        mainHandler.postDelayed({ if (phase == Phase.COVER_POUR) logWindow("during the hold") }, 150)
    }

    /**
     * The cover as it is held now, for the light to be drawn to, and which edge the hinge is on.
     * Read again as the light starts and whenever the cover turns: shut sideways, the page is still
     * turned at the switch, and the lock screen that follows stands upright.
     */
    private fun fitToCover(): String {
        val v = overlay ?: return ""
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION")
        val size = android.graphics.Point().also { display.getRealSize(it) }
        // Closed like a book, the spine is on the cover's left; turned, it moves with the turn
        val edge = when (display.rotation) {
            android.view.Surface.ROTATION_90 -> 3
            android.view.Surface.ROTATION_180 -> 2
            android.view.Surface.ROTATION_270 -> 1
            else -> 0
        }
        v.coverHingeEdge = edge
        v.setContentSize(size.x, size.y)
        return "${listOf("left", "top", "right", "bottom")[edge]} edge, ${size.x}x${size.y}"
    }

    private fun startClose(now: Long, scale: Float, fromHalf: Boolean = false) {
        restingHalf = false
        returnFrom = 0L
        MotionConfig.resolveRim(this)
        overlay?.mode = FoldOverlayView.Mode.CLOSE
        overlay?.creaseAcross = creaseRunsAcross()
        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { hr -> overlay?.setLight(hr, Ambient.darkness(this, hr)) }
        // Planned backwards from when this owner's closes usually switch to the cover:
        // the finale always gets its full length and lands just before the switch
        val predicted = Timing.predictedSwitchMs(this)
        // Speed (set in the app) shortens or lengthens the plan; the switch still caps it
        val speed = MotionConfig.closeSpeed(this).coerceIn(MotionConfig.SPEED_MIN, MotionConfig.SPEED_MAX)
        overlay?.brightness = MotionConfig.closeBrightness(this)
        // Shut from Flex Mode the phone is all but closed: the shortest build-up, then the finale
        val plan = Plan.make(if (fromHalf) 0f else predicted, scale / speed, MotionConfig.finaleMsFor(MotionConfig.CLOSING_EFFECT))
        finaleAt = plan.buildMs
        buildMs = plan.buildMs
        awaitingHinge = false
        hingeShut = lastAngle in 0f..1f
        finaleMs = plan.finaleMs
        // Concentrato: less time to build means a faster close, so fewer details
        val full = (MotionConfig.EFFECT_MS - MotionConfig.FINALE_MS).toFloat() * scale.coerceAtLeast(0.01f)
        closeSlowness = FoldMath.clamp((finaleAt - 60f) / (full - 60f).coerceAtLeast(1f))
        closeLead = haptics.closeLead(closeSlowness)
        overlay?.density = density(closeSlowness)
        finaleFromP = MotionConfig.BUILD_END
        playMs = finaleAt + finaleMs
        EventLog.add(
            this,
            "Closing planned: build-up ${finaleAt.roundToInt()}ms, finale ${finaleMs.roundToInt()}ms" +
                (predicted?.let { ", switch expected at ${it.roundToInt()}ms" } ?: ", still learning your switch timing")
        )
        // A close shut from Flex Mode says nothing of how long this owner's closes take
        playStartAt = if (fromHalf) 0L else now
        stats.reset()
        overlay?.drawCount = 0
        tickDone = false
        clickDone = false
        closeFelt = false
        Status.mark(this, Status.PLAYED)
        enter(Phase.PLAYING)
    }

    /** Fold posture changed. Starts the closing effect the moment the main screen leaves flat. */
    /** From the hinge (FoldingFeature) when it has reported; otherwise from the screen's rotation. */
    private var creaseAcross: Boolean? = null

    private fun creaseRunsAcross(): Boolean = creaseAcross ?: runCatching {
        val r = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY).rotation
        r == android.view.Surface.ROTATION_90 || r == android.view.Surface.ROTATION_270
    }.getOrDefault(false)

    private fun onPosture(info: androidx.window.layout.WindowLayoutInfo) {
        val fold = info.displayFeatures.firstOrNull { it is androidx.window.layout.FoldingFeature }
            as? androidx.window.layout.FoldingFeature
        val flat = fold?.state == androidx.window.layout.FoldingFeature.State.FLAT
        val half = fold?.state == androidx.window.layout.FoldingFeature.State.HALF_OPENED
        val was = postureFlat
        if (flat && was != true) flatSince = SystemClock.uptimeMillis()
        postureFlat = if (fold == null) null else flat
        // The hinge says which way the crease runs on the screen as it is held now
        if (fold != null) creaseAcross = fold.orientation == androidx.window.layout.FoldingFeature.Orientation.HORIZONTAL
        // A slow close the effect was waiting on, opened flat again: give the screen back now.
        // Only when the hinge agrees (27 Nov 2026): mid-fold, One UI can report flat for a moment,
        // which faded the effect away while the phone was still closing
        if (flat && was == false && phase == Phase.PLAYING && awaitingHinge && lastAngle >= 150f) {
            awaitingHinge = false
            EventLog.add(this, "Opened flat again during a slow close: screen given back")
            fadeFrom = currentProgress()
            enter(Phase.FADING)
            return
        }
        if (was != true || !half) return
        val now = SystemClock.uptimeMillis()
        val scale = animScale()
        val decision = when {
            phase != Phase.IDLE -> "an effect is already running"
            restingHalf && !flatSinceRest(now) -> "still held half-folded: ignored"
            now - lastOpenStepAt < MotionConfig.BOUNCE_GUARD_MS || now - lastInnerSwitchAt < MotionConfig.BOUNCE_GUARD_MS ->
                "just opened, settling: ignored"
            !innerShowingNow() -> "cover is showing: skipped"
            scale <= 0f -> "animations are off: skipped"
            else -> null
        }
        if (decision != null) { EventLog.add(this, "Fold started (posture), $decision"); return }
        EventLog.add(this, "Fold started (posture): PLAYED")
        startClose(now, scale)
    }

    private fun startReveal(afterUnlock: Boolean = false) {
        MotionConfig.resolveRim(this)
        mainHandler.removeCallbacks(armDeadline)
        java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { hr -> overlay?.setLight(hr, Ambient.darkness(this, hr)) }
        // The lock screen sits above every app overlay, so a reveal played now would be
        // hidden behind it. Hold the cover and play the reveal the moment it unlocks.
        // Chiavistello (26 Dec 2026): with Accessibility access the light lies above the lock
        // screen instead, and plays at once
        val locked = lockedNow()
        if (!afterUnlock && locked && glass?.overLock != true) lockGlass()?.let { above ->
            // Locked since the cover was blacked out: the black moves up before it leaves below
            val below = glass
            glass = above
            overLocked = true
            above.view.mode = FoldOverlayView.Mode.OPEN
            above.view.show(1f)
            setActiveWindow(true)
            glass = below
            overlay?.clearAll()
            setActiveWindow(false)
            glass = above
        }
        if (!afterUnlock && locked && glass?.overLock != true) {
            tellTaskbar("covering")
            phase = Phase.AWAIT_UNLOCK
            phaseAt = SystemClock.uptimeMillis()
            overlay?.show(1f)
            mainHandler.removeCallbacks(unlockDeadline)
            mainHandler.postDelayed(unlockDeadline, MotionConfig.UNLOCK_WAIT_MS)
            EventLog.add(this, "Opened onto the lock screen: reveal waits for unlock")
            return
        }
        revealMs = MotionConfig.REVEAL_MS * animScale().coerceAtLeast(0.01f) /
            MotionConfig.openSpeed(this).coerceIn(MotionConfig.SPEED_MIN, MotionConfig.SPEED_MAX)
        overlay?.brightness = MotionConfig.openBrightness(this)
        // Concentrato: how fast the phone was opened, from the hinge passing 90 degrees to the switch
        val openMs = switchedAt - armedAt
        overlay?.density = if (armedAt <= 0L || openMs < 30L) density(0.6f)
            else density(FoldMath.clamp((openMs - MotionConfig.OPEN_FAST_MS).toFloat() / (MotionConfig.OPEN_SLOW_MS - MotionConfig.OPEN_FAST_MS)))
        openSlowness = if (armedAt <= 0L || openMs < 30L) 0.5f
            else FoldMath.clamp((openMs - MotionConfig.OPEN_FAST_MS).toFloat() / (MotionConfig.OPEN_SLOW_MS - MotionConfig.OPEN_FAST_MS))
        EventLog.add(this, "Concentrato: opened in ${openMs}ms, detail ${((overlay?.density ?: 1f) * 100).roundToInt()}%")
        stats.reset()
        overlay?.drawCount = 0
        firstRevealFrameLogged = false
        releaseDone = false
        touchDone = false
        MotionConfig.apply(this)
        if (isInteractive()) haptics.settle(openSlowness)
        releaseLead = haptics.releaseLead(openSlowness)
        Status.mark(this, Status.PLAYED)
        enter(Phase.REVEALING)
        // Ask for a frame now, in case the switch dropped the pending one
        overlay?.show(1f)
        // Draw the reveal against the main screen's real size, not the oversized window
        fitToMain()
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().postFrameCallback(frameCallback)
        ticking = true
        mainHandler.removeCallbacks(revealDeadline)
        mainHandler.postDelayed(revealDeadline, revealMs.toLong() + MotionConfig.REVEAL_GRACE_MS +
            MotionConfig.DARK_WAIT_MAX_MS + 3 * MotionConfig.CURTAIN_PROOF_MAX_MS)
        val where = when { glass?.overLock != true -> ""; locked -> " over the lock screen"; else -> " above, already unlocked" }
        EventLog.add(this, "Revealing$where (display state ${display?.state ?: -1})")
    }

    /** Maps slowness (0 fast, 1 slow) to how much detail the transition keeps. */
    private fun density(slowness: Float): Float =
        if (!MotionConfig.concentrato(this)) 1f
        else MotionConfig.DENSITY_FLOOR + (1f - MotionConfig.DENSITY_FLOOR) * FoldMath.smooth(slowness)

    private fun saveRun(completedPercent: Int) {
        val r = stats.result()
        r?.let { Status.saveRun(this, it, playMs.roundToInt(), completedPercent) }
        logOverlayCheck(r?.frames ?: 0)
    }

    /**
     * Records whether Android actually showed the overlay during the run:
     * attached to a window, the window visible, and how many frames the view
     * really drew against how many the animation asked for.
     */
    private fun logOverlayCheck(framesRequested: Int) {
        val v = overlay ?: run { EventLog.add(this, "Overlay check: no overlay view"); return }
        val win = when (v.windowVisibility) {
            View.VISIBLE -> "visible"
            View.INVISIBLE -> "INVISIBLE"
            else -> "GONE"
        }
        EventLog.add(
            this,
            "Overlay check: attached ${if (v.isAttachedToWindow) "yes" else "NO"}, window $win, " +
                "size ${v.width}x${v.height}, drew ${v.drawCount} of $framesRequested frames"
        )
    }

    private fun isInteractive(): Boolean =
        getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun onFrame(frameTimeNanos: Long) {
        val view = overlay ?: run { ticking = false; return }
        val scale = animScale().coerceAtLeast(0.01f)
        val t = elapsed()
        handOver(view)

        when (phase) {
            Phase.IDLE -> { finish(); return }
            Phase.PLAYING -> {
                // The build-up has run its planned course but the hinge has not reported shut:
                // a slower close than usual, so wait for it rather than finish early
                if (!awaitingHinge && !hingeShut && t >= finaleAt && finaleAt == buildMs && lastAngle > 1f && currentInner) {
                    awaitingHinge = true
                    waitFrom = SystemClock.uptimeMillis()
                    finaleAt = Float.MAX_VALUE
                    EventLog.add(this, "Slower close than usual: waiting for the hinge (${lastAngle.roundToInt()}°)")
                    logWindow("as the wait begins")
                }
                // Held half-folded rather than closing (Flex Mode): give the screen back
                if (awaitingHinge) {
                    val stopped = hingeTurn.stopped()
                    val waited = SystemClock.uptimeMillis() - waitFrom
                    val why = when {
                        stopped == true -> "the phone has stopped half-folded"
                        stopped == null && waited > MotionConfig.BLIND_WAIT_MS -> "no gyroscope reading, taken as half-folded"
                        t > MotionConfig.SLOW_CLOSE_WAIT_MS -> "still moving but not shut"
                        else -> null
                    }
                    if (why != null) {
                        EventLog.add(this, "Flex Mode ${t.roundToInt()}ms in, $why (${hingeTurn.describe()}): screen given back")
                        rest(planP(t))
                        Choreographer.getInstance().postFrameCallback(frameCallback)
                        return
                    }
                }
                val p = planP(t)
                val k = if (t >= finaleAt + finaleMs) 1f else 0f
                view.show(p)
                stats.onFrame(frameTimeNanos)
                // Haptics timed to the light: tick as the blades start, click on the pulse
                if (!tickDone && p >= MotionConfig.TICK_AT) { tickDone = true; if (!closeFelt) haptics.tick(closeSlowness) }
                val clickP = when (MotionConfig.CLOSING_EFFECT) {
                    MotionConfig.Effect.FANALE, MotionConfig.Effect.CIRCUITO, MotionConfig.Effect.FANALE_REVERSE, MotionConfig.Effect.LAMP_GLASS -> MotionConfig.FANALE_CONTACT_P
                    MotionConfig.Effect.TRAVASO -> MotionConfig.TRAVASO_CONTACT_P
                    else -> MotionConfig.CLICK_AT
                }
                // Started closeLead ms early, so a sequence's climax (not its first hit) lands on contact;
                // what follows the climax must fit in the finale, the light's last moment
                if (!clickDone && !awaitingHinge && planP(t + closeLead) >= clickP) {
                    clickDone = true
                    if (!closeFelt) { closeFelt = true; haptics.click(closeSlowness, finaleMs.roundToInt()) }
                }
                if (k >= 1f) {
                    saveRun(100)
                    enter(Phase.HOLDING)
                }
            }
            Phase.HOLDING -> {
                // Blades shut and black until One UI switches to the cover
                view.show(1f)
                if (t > MotionConfig.HOLD_TIMEOUT_MS * scale) rest(1f)
            }
            Phase.ARMED, Phase.WAITING_PANEL, Phase.AWAIT_UNLOCK -> {
                // Cover held black until One UI switches; armDeadline clears it if it never does
                view.show(1f)
            }
            Phase.REVEALING -> {
                if (!firstRevealFrameLogged) {
                    firstRevealFrameLogged = true
                    val lag = SystemClock.uptimeMillis() - switchedAt
                    if (lag > 100) EventLog.add(this, "First reveal frame ${lag}ms after the switch")
                    panelWaitFrom = SystemClock.uptimeMillis()
                    panelLit = false
                    litAt = 0L
                    litFrames = 0
                }
                if (!panelLit) {
                    // Hold black until the main screen reports it is lit, so the reveal is
                    // not spent on a panel that is still powering up (capped, never stuck)
                    val nowMs = SystemClock.uptimeMillis()
                    val waited = nowMs - panelWaitFrom
                    val lit = display?.state == Display.STATE_ON
                    if (lit && litAt == 0L) litAt = nowMs
                    // and until the curtain is down, or the light would begin behind it
                    if (lit) litFrames++
                    val late = if (litAt > 0L) nowMs - litAt >= MotionConfig.CURTAIN_PROOF_MAX_MS && litFrames > MotionConfig.CURTAIN_PROOF_FRAMES else waited >= MotionConfig.DARK_WAIT_MAX_MS
                    if ((lit && !curtain.up) || late) {
                        val proven = !curtain.up
                        curtain.lower()
                        if (!proven || !lit) Status.uncleanOpening(this, if (lit) "our black not confirmed in time" else "the main screen was still dark after ${waited}ms")
                        panelLit = true
                        EventLog.add(this, (if (litAt > 0L) "Main screen lit after ${litAt - panelWaitFrom}ms" else "Main screen still dark after ${waited}ms") +
                            ", reveal starts at ${waited}ms" + if (proven) "" else ", our black NOT confirmed")
                        phaseAt = SystemClock.uptimeMillis()
                        // The light's time is counted from here, so its deadline is too
                        mainHandler.removeCallbacks(revealDeadline)
                        mainHandler.postDelayed(revealDeadline, revealMs.toLong() + MotionConfig.REVEAL_GRACE_MS)
                    } else {
                        view.show(1f)
                        Choreographer.getInstance().postFrameCallback(frameCallback)
                        return
                    }
                }
                val k = FoldMath.clamp(elapsed() / revealMs)
                view.show(1f - FoldMath.glide(k))
                stats.onFrame(frameTimeNanos)
                val opening = MotionConfig.OPENING_EFFECT
                val clickAt = when (opening) {
                    MotionConfig.Effect.SIGNATURE -> MotionConfig.SIGNATURE_BREAK_T
                    MotionConfig.Effect.FRAME_OF_LIGHT, MotionConfig.Effect.LIT_GLASS, MotionConfig.Effect.LAMP_GLASS -> MotionConfig.FRAME_SEAT_T
                    MotionConfig.Effect.FANALE -> MotionConfig.FANALE_LIGHTS_T
                    MotionConfig.Effect.TRAVASO -> MotionConfig.TRAVASO_SEAT_T
                    MotionConfig.Effect.FANALE_REVERSE -> MotionConfig.FANALE_REVERSE_CLICK_T
                    MotionConfig.Effect.CIRCUITO -> MotionConfig.CIRCUITO_MEET_T
                    else -> 2f
                }
                // Charter rule 5: touch comes back the moment the content is complete. At the
                // idle opacity Android lets taps through; the last of the effect slides away under them.
                val touchAt = when (opening) {
                    MotionConfig.Effect.FRAME_OF_LIGHT, MotionConfig.Effect.LIT_GLASS, MotionConfig.Effect.LAMP_GLASS -> MotionConfig.FRAME_SEAT_T
                    MotionConfig.Effect.FANALE -> MotionConfig.FANALE_TOUCH_T
                    MotionConfig.Effect.TRAVASO -> MotionConfig.TRAVASO_SEAT_T
                    MotionConfig.Effect.FANALE_REVERSE -> MotionConfig.FANALE_REVERSE_TOUCH_T
                    MotionConfig.Effect.CIRCUITO -> MotionConfig.CIRCUITO_TOUCH_T
                    else -> 2f
                }
                // k is real time: the effects draw on unglide(glide(k)), which is k
                // Started releaseLead ms early so the climax lands on the light's; nothing may follow it
                // once touch is back (Travaso: touch returns on the climax, so nothing follows at all)
                if (!releaseDone && (elapsed() + releaseLead) / revealMs >= clickAt) {
                    releaseDone = true
                    haptics.release(openSlowness, ((touchAt - clickAt) * revealMs).roundToInt().coerceAtLeast(0))
                }
                if (!touchDone && k >= touchAt) { touchDone = true; setActiveWindow(true, touchThrough = true); tellTaskbar("revealed") }
                if (k >= 1f) {
                    val r = stats.result()
                    EventLog.add(
                        this,
                        "Reveal done: drew ${view.drawCount} of ${r?.frames ?: 0} frames" +
                            (r?.let { ", ${it.fps}fps, ${it.dropped} dropped" } ?: "")
                    )
                    finish(); return
                }
            }
            Phase.COVER_POUR -> {
                if (!panelLit) {
                    // Hold black until the cover reports it is lit (27 Nov 2026): started at the
                    // switch, the pour was spent on a panel still powering up, and only its last
                    // stretch, light in the corners, was ever seen. Capped, never stuck
                    val waited = SystemClock.uptimeMillis() - panelWaitFrom
                    // Both panels are one display to Android, already "on" from the inner screen,
                    // so its state says nothing about the cover glass: wait a fixed settle instead
                    if (waited >= MotionConfig.COVER_SETTLE_MS) {
                        panelLit = true
                        EventLog.add(this, "Cover held ${waited}ms to light, arrival starts at the ${fitToCover()}")
                        phaseAt = SystemClock.uptimeMillis()
                        mainHandler.removeCallbacks(coverDeadline)
                        mainHandler.postDelayed(coverDeadline, revealMs.toLong() + MotionConfig.COVER_GRACE_MS)
                    } else {
                        view.show(1f)
                        Choreographer.getInstance().postFrameCallback(frameCallback)
                        return
                    }
                }
                val k = FoldMath.clamp(elapsed() / revealMs)
                // Android holds an ordinary overlay to 80% here and the pane above the lock to none:
                // matched, so the cover's light is as strong as it has always been
                view.show(1f - FoldMath.glide(k), if (glass?.overLock == true) MotionConfig.IDLE_WINDOW_ALPHA else 1f)
                stats.onFrame(frameTimeNanos)
                if (k >= 1f) {
                    val r = stats.result()
                    if (glass?.overLock == true && lockedNow()) Status.countReturn(this)
                    EventLog.add(this, "Cover arrival done" + (r?.let { ", ${it.fps}fps, ${it.dropped} dropped" } ?: ""))
                    finish(); return
                }
            }
            Phase.FADING -> {
                val k = FoldMath.clamp(t / (MotionConfig.FADE_MS * scale))
                view.show(fadeFrom, 1f - FoldMath.glide(k))
                if (k >= 1f) { finish(); return }
            }
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun finish() {
        if (phase != Phase.IDLE) tellTaskbar("revealed")
        phase = Phase.IDLE
        ticking = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        mainHandler.removeCallbacks(frameCheck)
        mainHandler.removeCallbacks(closeDeadline)
        if (::sensorManager.isInitialized) hingeTurn.stop(sensorManager)
        mainHandler.removeCallbacks(revealDeadline)
        mainHandler.removeCallbacks(armDeadline)
        mainHandler.removeCallbacks(unlockDeadline)
        mainHandler.removeCallbacks(wakeCheck)
        mainHandler.removeCallbacks(coverDeadline)
        wakeFrom = 0L
        overlay?.coverPour = false
        overlay?.clearAll()
        setActiveWindow(false)
        glass = own
        setCurtain()
    }

    private fun recordSwitch(toInner: Boolean) {
        val dir = if (toInner) "opening" else "closing"
        val ms = if (lastStepAt == 0L) -1L else SystemClock.uptimeMillis() - lastStepAt
        getSharedPreferences("fold_motion", MODE_PRIVATE).edit()
            .putFloat("switch_${dir}_deg", lastAngle)
            .putLong("switch_${dir}_ms", ms)
            .apply()
    }

    // endregion

    // region Foreground notification

    private val notificationChannel = "fold_motion"
    private var notificationText = ""

    /** Kept as a field: SharedPreferences holds its listeners weakly. */
    private val choiceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshNotification() }

    /** What the notification says: the opening and closing actually chosen, read fresh each time. */
    private fun describeChoice(): String {
        val open = MotionConfig.opening(this).label
        val close = MotionConfig.closing(this).label
        return if (open == close) "$open, opening and closing" else "$open opening, $close closing"
    }

    private fun buildNotification(text: String): Notification =
        Notification.Builder(this, notificationChannel)
            .setSmallIcon(android.R.drawable.ic_menu_rotate)
            .setContentTitle("Fold Motion is running")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun startAsForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(notificationChannel, "Fold Motion", NotificationManager.IMPORTANCE_LOW)
        )
        notificationText = describeChoice()
        val notification = buildNotification(notificationText)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
        getSharedPreferences("fold_motion", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(choiceListener)
    }

    /** Re-posts the notification only when the chosen effects have actually changed. */
    private fun refreshNotification() {
        val text = describeChoice()
        if (text == notificationText) return
        notificationText = text
        getSystemService(NotificationManager::class.java).notify(1, buildNotification(text))
    }

    // endregion
}
