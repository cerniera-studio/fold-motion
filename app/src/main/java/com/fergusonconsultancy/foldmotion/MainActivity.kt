package com.fergusonconsultancy.foldmotion

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.cerniera.kit.*

/**
 * Fold Motion's settings, rebuilt to Bellezza Necessaria (23 Oct 2026). The transition itself
 * is the first thing on the page, playing live on a stage whose controls stay hidden until you
 * touch it. Then the style, the options that belong to it (only when they apply), what the
 * phone must allow, one main action, and How it works folded under the stage.
 */
class MainActivity : Activity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var hingeSensor: Sensor? = null
    private lateinit var screen: Screen
    private lateinit var stage: Stage
    private lateinit var presets: Chips
    private lateinit var presetDetail: TextView
    private lateinit var openingChips: Chips
    private lateinit var openingDetail: TextView
    private lateinit var closingChips: Chips
    private lateinit var closingDetail: TextView
    private lateinit var rimBlock: LinearLayout
    private lateinit var rimDetail: TextView
    private lateinit var overlayRow: Row
    private lateinit var overlayValue: TextView
    private lateinit var backgroundValue: TextView
    private lateinit var lockValue: TextView
    private lateinit var lockRow: Row
    private lateinit var lockSwitch: Row
    private lateinit var actionSlot: LinearLayout
    private lateinit var diagnostics: TextView
    private lateinit var logText: TextView

    /** One column or two panes, as built. */
    private var builtWide: Boolean? = null

    /**
     * Resizing a pop-up or split-screen window doesn't rebuild the activity, so it would keep the
     * layout it was built with (seen in the windows test, 19 Nov 2026). Rebuild when the window
     * crosses between one column and two panes; the settings keep their place (fm_settings).
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val was = builtWide ?: return
        if (Panes.wideFor(newConfig) != was) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Fold Motion keeps Visconti (night) in either light: the stage's lamps are judged against it
        Kit.dark = true
        if (Crash.show(this, "Fold Motion")) return
        // Debug builds only, for the studio site's pictures (4 Dec 2026): the chosen style's opening held
        // full screen over a sample home screen, as the phone shows it on the main screen
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            intent?.getStringExtra("showcase")?.toFloatOrNull()?.let { showcase(it); return }
        // For the emulator walk-through: Scatto's character and strength, set before the card is built
        intent?.getStringExtra("character")?.let { n -> Haptics.Character.entries.find { it.name == n }?.let { Haptics.setCharacter(this, it) } }
        intent?.getStringExtra("strength")?.let { n -> Haptics.Strength.entries.find { it.name == n }?.let { Haptics.setStrength(this, it) } }
        intent?.getStringExtra("matched")?.let { Haptics.setMatched(this, it == "true") }
        intent?.getStringExtra("sound")?.let { n -> Suono.Level.entries.find { it.name == n }?.let { Suono.setLevel(this, it) } }
        window.statusBarColor = Kit.GROUND
        window.navigationBarColor = Kit.GROUND
        MotionConfig.apply(this)
        sensorManager = getSystemService(SensorManager::class.java)
        hingeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)

        screen = Screen(this, "Fold Motion", "Galaxy Z Fold 8 Ultra")
        val panes = Panes(this, screen)
        builtWide = panes.wide

        // ---- The stage: the transition, live, with its light and the one main action beneath,
        // in view at rest in every shape (a pane of its own when the screen is wide)
        stage = Stage(this)
        panes.add(stage)
        // The light the stage plays in: the room as the sensor reads it, or each stage to compare
        val lights = listOf<Float?>(null, 0.05f, 0.5f, 0.95f)
        panes.add(Segmented(this, listOf("Room", "Daylight", "Dusk", "Dark"), 0) { i ->
            stage.light = lights[i]; stage.play(open = true)
        }, px(12))
        actionSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panes.add(actionSlot, px(18))
        val root = panes.build()

        // ---- How it works (30 Nov 2026): folded, first under the stage. The design notes and the
        // app's notes from the doctrine card, together; the doctrine itself now lives on the site only.
        screen.add(notesCard("How it works", "Each transition, fold speed and the room's light", DESIGN_NOTES + DOCTRINE_NOTES), px(22))

        // ---- Access: first, as in every Cerniera app (29 Nov 2026)
        screen.section("Access", Tier.ACCESS)
        overlayValue = endValue("")
        backgroundValue = endValue("")
        overlayRow = Row(this, "Display over other apps", "Needed to draw the transition", overlayValue) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        val backgroundRow = Row(this, "Run in the background", "Stops Android putting it to sleep", backgroundValue) {
            runCatching {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
        // Chiavistello (26 Dec 2026): the one access that reaches over the lock screen
        lockValue = endValue("")
        lockRow = Row(this, "Draw over the lock screen", "Accessibility access, used only to draw the light", lockValue) { askLock() }
        screen.add(Card(this).apply { row(overlayRow); row(backgroundRow); row(lockRow) })

        // ---- Presets: a matched opening and closing in one tap
        screen.section("Transition", Tier.APP)
        val styles = MotionConfig.Style.entries
        presets = Chips(this, styles.map { it.label }, styles.indexOf(MotionConfig.matchingStyle(this))) { i ->
            MotionConfig.setStyle(this, styles[i])
            openingChips.select(MotionConfig.Opening.entries.indexOf(MotionConfig.opening(this)))
            closingChips.select(MotionConfig.Closing.entries.indexOf(MotionConfig.closing(this)))
            describe(); showRim(); stage.play(open = true)
        }
        screen.add(presets)
        presetDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        screen.add(presetDetail)

        // ---- Opening: its own effect, brightness and speed
        screen.section("Opening", Tier.APP)
        val openings = MotionConfig.Opening.entries
        openingChips = Chips(this, openings.map { it.label }, openings.indexOf(MotionConfig.opening(this))) { i ->
            MotionConfig.setOpening(this, openings[i]); describe(); showRim(); stage.play(open = true)
        }
        screen.add(openingChips)
        openingDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        screen.add(openingDetail)
        screen.add(tuningCard(open = true), px(14))
        lockSwitch = Row(this, "Play on the lock screen", "",
            Toggle(this, MotionConfig.overLock(this)) { on ->
                MotionConfig.setOverLock(this, on); refresh()
                if (on && !LockLight.allowed(this)) askLock()
            })
        screen.add(Card(this).apply { row(lockSwitch) }, px(12))

        // ---- Closing
        screen.section("Closing", Tier.APP)
        val closings = MotionConfig.Closing.entries
        closingChips = Chips(this, closings.map { it.label }, closings.indexOf(MotionConfig.closing(this))) { i ->
            MotionConfig.setClosing(this, closings[i]); describe(); showRim(); stage.play(open = false)
        }
        screen.add(closingChips)
        closingDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        screen.add(closingDetail)
        screen.add(tuningCard(open = false), px(14))

        // Travaso's light colour: only there when Travaso opens or closes (principle 3)
        rimBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rimBlock.addView(text("Rim light", 14f, Kit.MUTED, 450).apply { setPadding(px(4), 0, 0, px(8)) })
        val rims = MotionConfig.Rim.entries
        // Five colours since Soglia (13 Dec 2026): chips that scroll, so no label is squeezed on the cover
        rimBlock.addView(Chips(this, rims.map { it.label }, rims.indexOf(MotionConfig.rim(this))) { i ->
            MotionConfig.setRim(this, rims[i]); showRimDetail(); stage.play(open = true)
        }, LinearLayout.LayoutParams(-1, -2))
        rimDetail = text("", 13.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(10), 0, 0) }
        rimBlock.addView(rimDetail)
        screen.add(rimBlock, px(18))
        showRimDetail()
        describe(); showRim(animate = false)

        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Concentrato", "The faster you fold, the emptier the transition: only the movement stays",
                Toggle(this@MainActivity, MotionConfig.concentrato(this@MainActivity)) { MotionConfig.setConcentrato(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Scatto", "The hinge's voice: a flick snaps shut, a slow close settles like a car door",
                Toggle(this@MainActivity, Haptics.isEnabled(this@MainActivity)) { Haptics.setEnabled(this@MainActivity, it); showScatto(); refresh() }))
            row(Row(this@MainActivity, "Follow the room's light", "By day you see the lamp; in the dark, only its light. Off: the clock decides",
                Toggle(this@MainActivity, MotionConfig.followRoom(this@MainActivity)) { MotionConfig.setFollowRoom(this@MainActivity, it); refresh() }))
        }, px(18))

        // Scatto's choices: only while it is on (principle 3)
        scattoBlock = scattoCard()
        screen.add(scattoBlock, px(12))
        showScatto(animate = false)

        // ---- Diagnostics (technical), at the foot
        screen.section("Diagnostics", Tier.TECHNICAL)
        val diag = Fold(this, "Status and event log", "For Claude when something misbehaves")
        diagnostics = text("", 12.5f, Kit.MUTED).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        logText = text("", 12f, Kit.MUTED).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        diag.body.addView(diagnostics)
        diag.body.addView(View(this).apply { setBackgroundColor(Kit.HAIRLINE) }, LinearLayout.LayoutParams(-1, px(1)).apply { topMargin = px(14); bottomMargin = px(14) })
        diag.body.addView(logText)
        diag.body.addView(primary("Clear log", filled = false) { EventLog.clear(this); refresh() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
        screen.add(diag)



        setContentView(root)
        panes.record(root, stage, actionSlot)

        // For the emulator walk-through: hold the stage at one frame in a given light
        intent?.getStringExtra("hold")?.let { arg ->
            val (d, p) = arg.split(",").map { it.toFloat() }
            stage.light = d
            stage.post { stage.hold(p) }
        }
        // For the emulator walk-through: bring Scatto's card into view, log the motor's report and play each feel
        if (intent?.getStringExtra("open") == "lock") actionSlot.postDelayed({ askLock() }, 600)
        if (intent?.getStringExtra("open") == "scatto") {
            Haptics.setEnabled(this, true)
            showScatto(animate = false)
            android.util.Log.i("Scatto", Haptics(this).report().replace("\n", " | "))
            runCatching { Haptics(this).exportSounds(java.io.File(filesDir, "suono")) }
            scattoBlock.postDelayed({
                scattoBlock.requestRectangleOnScreen(android.graphics.Rect(0, 0, scattoBlock.width, scattoBlock.height), true)
                feel(close = true, slowness = 1f)
                scattoBlock.postDelayed({ feel(close = true, slowness = 0f) }, 900)
                scattoBlock.postDelayed({ feel(close = false, slowness = 0.6f) }, 1600)
            }, 600)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** The light colour materialises under the choices when Travaso is used, and folds away when not. */
    private fun showRim(animate: Boolean = true) {
        val on = MotionConfig.opening(this) == MotionConfig.Opening.TRAVASO || MotionConfig.closing(this) == MotionConfig.Closing.TRAVASO
        val v = if (on) View.VISIBLE else View.GONE
        if (rimBlock.visibility == v) return
        if (animate) android.transition.TransitionManager.beginDelayedTransition(screen.column)
        rimBlock.visibility = v
    }

    /**
     * Soglia (13 Dec 2026): under "The app", what it does and where it learns the app from, shown
     * with the last app you had open. Without Fold Taskbar or Usage access it can't know, and the
     * line says so and takes you to Usage access.
     */
    private fun showRimDetail() {
        if (!::rimDetail.isInitialized) return
        rimDetail.setOnClickListener(null)
        rimDetail.isClickable = false
        if (MotionConfig.rim(this) != MotionConfig.Rim.APP) { rimDetail.visibility = View.GONE; return }
        rimDetail.visibility = View.VISIBLE
        val shown = AppLight.lastApp?.let { "Shown here with ${AppLight.label(this, it)}, the last app you had open. " } ?: ""
        rimDetail.text = when {
            AppLight.heardTaskbar -> "The liquid takes the colour of the app the screen opens onto; on the home screen, your colours. ${shown}Fold Taskbar tells it which app that is."
            AppLight.usageAllowed(this) -> "The liquid takes the colour of the app the screen opens onto; on the home screen, your colours. ${shown}Usage access tells it which app that is."
            else -> {
                rimDetail.isClickable = true
                rimDetail.setOnClickListener {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                }
                if (AppLight.taskbarInstalled(this)) "To know which app the screen opens onto, switch Fold Taskbar on, or tap here to allow Usage access. Until then, your colours."
                else "To know which app the screen opens onto, tap here to allow Usage access. Until then, your colours."
            }
        }
    }

    /** Keeps the lines under each choice true, and the preset row honest: a mix shows as Custom. */
    private fun describe() {
        val match = MotionConfig.matchingStyle(this)
        presets.select(MotionConfig.Style.entries.indexOf(match))
        presetDetail.text = match?.detail ?: "Custom: your own opening and closing. Pick a preset to match them again."
        openingDetail.text = MotionConfig.opening(this).detail
        closingDetail.text = MotionConfig.closing(this).detail
    }

    /** Brightness of the light and speed of the movement, for one direction. The centre tick is as designed. */
    private lateinit var scattoBlock: View
    private lateinit var scattoNote: TextView
    private lateinit var matchedNote: TextView

    /** What Matched means for the styles chosen now, e.g. "Closing (Fanale): a car door…". */
    private fun matchedText(): String {
        val c = MotionConfig.closing(this); val o = MotionConfig.opening(this)
        val cv = Haptics.voiceFor(c.effect); val ov = Haptics.voiceFor(o.effect)
        return if (c.effect == o.effect) "${c.label}: ${cv.note}"
        else "Closing (${c.label}): ${cv.note}\nOpening (${o.label}): ${ov.note}"
    }

    /** Scatto (19 Nov 2026): character, strength, close only, and a way to feel each before folding. */
    private fun scattoCard(): View = Card(this).apply {
        val pad = px(4)
        fun label(t: String) = text(t, 14f, Kit.MUTED, 450).apply { setPadding(pad, px(14), 0, px(8)) }
        val chars = Haptics.Character.entries
        val note = text(Haptics.character(this@MainActivity).note, 13f, Kit.MUTED).apply { tag = SECONDARY; setPadding(pad, px(8), 0, 0) }
        // Matched to the light (21 Nov): each style carries its own feel and sound; the characters
        // are choices only while it is off (principle 3)
        val charBlock = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        matchedNote = text("", 13f, Kit.MUTED).apply { tag = SECONDARY; setPadding(pad, px(4), 0, 0) }
        fun showMatched(on: Boolean) {
            charBlock.visibility = if (on) View.GONE else View.VISIBLE
            matchedNote.visibility = if (on) View.VISIBLE else View.GONE
        }
        addView(Row(this@MainActivity, "Matched to the light", "Each style carries its own feel and sound",
            Toggle(this@MainActivity, Haptics.matched(this@MainActivity)) { on ->
                Haptics.setMatched(this@MainActivity, on)
                android.transition.TransitionManager.beginDelayedTransition(screen.column)
                showMatched(on); feel(close = true, slowness = 1f)
            }), LinearLayout.LayoutParams(-1, -2))
        addView(matchedNote)
        charBlock.addView(label("Character"))
        charBlock.addView(Segmented(this@MainActivity, chars.map { it.label }, chars.indexOf(Haptics.character(this@MainActivity))) { i ->
            Haptics.setCharacter(this@MainActivity, chars[i]); note.text = chars[i].note; feel(close = true, slowness = 1f)
        }, LinearLayout.LayoutParams(-1, -2))
        charBlock.addView(note)
        addView(charBlock, LinearLayout.LayoutParams(-1, -2))
        showMatched(Haptics.matched(this@MainActivity))
        matchedNote.text = matchedText()
        val strengths = Haptics.Strength.entries
        addView(label("Strength"))
        addView(Segmented(this@MainActivity, strengths.map { it.label }, strengths.indexOf(Haptics.strength(this@MainActivity))) { i ->
            Haptics.setStrength(this@MainActivity, strengths[i]); feel(close = true, slowness = 0f)
        }, LinearLayout.LayoutParams(-1, -2))
        val levels = Suono.Level.entries
        addView(label("Sound"))
        addView(Segmented(this@MainActivity, levels.map { it.label }, levels.indexOf(Suono.level(this@MainActivity))) { i ->
            Suono.setLevel(this@MainActivity, levels[i]); feel(close = true, slowness = 0f)
        }, LinearLayout.LayoutParams(-1, -2))
        addView(text("A quiet layer under the feel: silent on silent or vibrate, softer in the dark", 13f, Kit.MUTED).apply { tag = SECONDARY; setPadding(pad, px(8), 0, 0) })
        val scopes = Haptics.Scope.entries
        addView(label("When"))
        addView(Segmented(this@MainActivity, scopes.map { it.label }, scopes.indexOf(Haptics.scope(this@MainActivity))) { i ->
            Haptics.setScope(this@MainActivity, scopes[i])
        }, LinearLayout.LayoutParams(-1, -2))
        addView(label("Feel it"))
        val feelRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(Triple("Slow close", true, 1f), Triple("Flick shut", true, 0f), Triple("Open", false, 0.6f)).forEachIndexed { i, (t, close, s) ->
            feelRow.addView(primary(t, filled = false) { feel(close, s) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = px(8) })
        }
        addView(feelRow, LinearLayout.LayoutParams(-1, -2))
        scattoNote = text("", 12f, Kit.MUTED).apply { tag = SECONDARY; typeface = Typeface.MONOSPACE; setPadding(pad, px(14), 0, 0) }
        addView(scattoNote)
    }

    private fun feel(close: Boolean, slowness: Float) {
        Haptics(this).preview(close, slowness) { delay, run -> scattoBlock.postDelayed(run, delay) }
    }

    private fun showScatto(animate: Boolean = true) {
        val v = if (Haptics.isEnabled(this)) View.VISIBLE else View.GONE
        if (scattoBlock.visibility == v) return
        if (animate) android.transition.TransitionManager.beginDelayedTransition(screen.column)
        scattoBlock.visibility = v
    }

    private fun tuningCard(open: Boolean): View = Card(this).apply {
        val bKey = if (open) "open_brightness" else "close_brightness"
        val sKey = if (open) "open_speed" else "close_speed"
        val pct = { v: Float -> if (kotlin.math.abs(v - 1f) < 0.01f) "As designed" else "${(v * 100).toInt()}%" }
        addView(Slider(this@MainActivity, "Brightness", MotionConfig.BRIGHTNESS_MIN, MotionConfig.BRIGHTNESS_MAX,
            if (open) MotionConfig.openBrightness(this@MainActivity) else MotionConfig.closeBrightness(this@MainActivity), centre = 1f, format = pct) {
            MotionConfig.setTuning(this@MainActivity, bKey, it); stage.play(open)
        })
        addView(Slider(this@MainActivity, "Speed", MotionConfig.SPEED_MIN, MotionConfig.SPEED_MAX,
            if (open) MotionConfig.openSpeed(this@MainActivity) else MotionConfig.closeSpeed(this@MainActivity), centre = 1f,
            format = { v -> if (kotlin.math.abs(v - 1f) < 0.01f) "As designed" else "%.2fx".format(v) }) {
            MotionConfig.setTuning(this@MainActivity, sKey, it); stage.play(open)
        })
    }

    override fun onResume() {
        super.onResume()
        // A crash report is showing instead of the settings (Crash.show): nothing here was built
        if (!::screen.isInitialized) return
        hingeSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        refresh()
        // Soglia: back from Usage access, or with a new last app; the preview wears that app's colour
        showRimDetail()
        MotionConfig.resolveRim(this, preview = true)
        if (intent?.hasExtra("hold") != true) stage.postDelayed({ stage.play(open = true) }, 450)
    }

    override fun onPause() {
        if (::sensorManager.isInitialized) sensorManager.unregisterListener(this)
        super.onPause()
    }

    private fun start() {
        AutoStart.setEnabled(this, true)
        startForegroundService(Intent(this, FoldMotionService::class.java))
        HealJob.schedule(this)
        stage.postDelayed({ refresh() }, 400)
        refresh()
    }

    private fun stop() {
        AutoStart.setEnabled(this, false)
        HealJob.cancel(this)
        stopService(Intent(this, FoldMotionService::class.java))
        refresh()
    }

    /**
     * Chiavistello: what the access is for, said before Android asks, with the two steps and the
     * way past "Restricted setting", which Android shows for apps installed outside Google Play.
     */
    private fun askLock() {
        Sheet.show(this, "The lock screen") { s ->
            fun line(t: String, top: Int) = s.body.addView(text(t, 15f, Kit.INK), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) })
            line("Android draws the lock screen above every app. Accessibility access is the one way to lay the light over your clock and leave the lock as it is.", 4)
            line("Fold Motion uses it only to draw. It can't read your screen, isn't told what you do, takes no touches and never unlocks the phone. Nothing is stored or sent.", 12)
            s.body.addView(Card(this).apply {
                row(Row(this@MainActivity, "1  Turn on Fold Motion", "Accessibility, Installed apps, Fold Motion", endValue("Open  ›", Kit.CHAMPAGNE)) { openAccessibility() })
                row(Row(this@MainActivity, "2  If it says restricted", "App info, the menu in the corner, Allow restricted settings. Then step 1 again.", endValue("Open  ›", Kit.CHAMPAGNE)) {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18); bottomMargin = px(22) })
        }
    }

    private fun openAccessibility() {
        val key = LockLight.component(this).flattenToString()
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            // Android's own settings point to the row when they know this key; others ignore it
            .putExtra(":settings:fragment_args_key", key)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }))
    }

    private fun refresh() {
        val running = FoldMotionService.running
        val overlayOk = Settings.canDrawOverlays(this)
        val exempt = getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
        screen.status.set(if (running) "Running" else "Stopped", if (running) Kit.GOOD else Kit.MUTED)
        overlayValue.text = if (overlayOk) "Allowed" else "Allow  ›"
        overlayValue.setTextColor(if (overlayOk) Kit.MUTED else Kit.CHAMPAGNE)
        backgroundValue.text = if (exempt) "Allowed" else "Allow  ›"
        backgroundValue.setTextColor(if (exempt) Kit.MUTED else Kit.CHAMPAGNE)

        val lockOn = MotionConfig.overLock(this)
        val lockAllowed = LockLight.allowed(this)
        // Allowed in Settings but not running: Android drops the service when the app is force stopped
        val lockStopped = lockAllowed && LockLight.glass == null
        lockValue.text = when { lockStopped -> "Stopped  ›"; lockAllowed -> "Allowed"; lockOn -> "Allow  ›"; else -> "Not needed" }
        lockValue.setTextColor(if (lockStopped || (lockOn && !lockAllowed)) Kit.CHAMPAGNE else Kit.MUTED)
        lockRow.setSub(if (lockStopped) "Switch Fold Motion off and on again in Accessibility" else "Accessibility access, used only to draw the light")
        lockSwitch.setSub(when {
            !lockOn -> "Off: over the lock screen an opening waits for you to unlock, and a close ends at the hinge"
            !lockAllowed -> "Waiting for access: see Draw over the lock screen, above"
            else -> "The light opens onto your clock, and crosses it as you close; the lock stays as it is"
        })

        actionSlot.removeAllViews()
        actionSlot.addView(
            if (running) primary("Stop Fold Motion", filled = false) { stop() }
            else primary(if (overlayOk) "Start Fold Motion" else "Allow display over other apps first") {
                if (overlayOk) start() else overlayRow.performClick()
            }
        )

        scattoNote.text = Haptics(this).report() + "\n" + Suono(this).report()
        matchedNote.text = matchedText()
        logText.text = EventLog.read(this).ifBlank { "Nothing logged yet." }
        diagnostics.text = buildString {
            appendLine(if (hingeSensor != null) "Hinge sensor: found" else "Hinge sensor: NOT found on this phone")
            appendLine("Scatto · " + Haptics(this@MainActivity).report().replace("\n", "\nScatto · "))
            appendLine("Scatto · " + Suono(this@MainActivity).report())
            val prefs = getSharedPreferences("fold_motion", MODE_PRIVATE)
            for (dir in listOf("closing", "opening")) {
                val deg = prefs.getFloat("switch_${dir}_deg", -1f)
                val ms = prefs.getLong("switch_${dir}_ms", -1L)
                appendLine("Switch when $dir: " + if (deg < 0) "not seen yet" else "${deg.toInt()}°, ${ms}ms after the last hinge step")
            }
            val scale = runCatching {
                Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
            appendLine(if (scale <= 0f) "Animator duration scale: off, so the transition is skipped" else "Animator duration scale: ${scale}x")
            appendLine("Animates at up to ${display?.supportedModes?.maxOfOrNull { it.refreshRate }?.toInt() ?: "?"}Hz")
            appendLine("Opening: ${MotionConfig.opening(this@MainActivity).label} (light ${(MotionConfig.openBrightness(this@MainActivity) * 100).toInt()}%, speed ${MotionConfig.openSpeed(this@MainActivity)}x)")
            appendLine("Closing: ${MotionConfig.closing(this@MainActivity).label} (light ${(MotionConfig.closeBrightness(this@MainActivity) * 100).toInt()}%, speed ${MotionConfig.closeSpeed(this@MainActivity)}x)")
            appendLine("Rim ${MotionConfig.RIM.label.lowercase()}, Concentrato ${if (MotionConfig.concentrato(this@MainActivity)) "on" else "off"}")
            appendLine("Lock screen: ${if (lockOn) "on" else "off"}, access ${if (lockStopped) "allowed but stopped" else if (lockAllowed) "allowed" else "not given"}")
            appendLine(Status.describeOpenings(this@MainActivity))
            appendLine(Status.describeClosings(this@MainActivity))
            appendLine(Status.describeUnclean(this@MainActivity))
            appendLine(Ambient.describe(this@MainActivity))
            appendLine("Starts after a restart: " + if (AutoStart.isEnabled(this@MainActivity)) "on" else "off")
            appendLine("Service last started: ${Status.describe(this@MainActivity, Status.STARTED)}")
            appendLine("Effect last played: ${Status.describe(this@MainActivity, Status.PLAYED)}")
            appendLine(Status.describeHeals(this@MainActivity))
            appendLine(Timing.describe(this@MainActivity, MotionConfig.EFFECT_MS * maxOf(scale, 0.01f)))
            append(Status.describeRun(this@MainActivity))
        }
    }

    override fun onSensorChanged(event: SensorEvent) = stage.setHinge(event.values[0])

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        val DOCTRINE_NOTES = listOf(
            "Two vessels" to "Travaso is Italian for pouring from one vessel into another. The two screens are the vessels and the hinge is the neck between them: your screen is the liquid, poured out of the crease on opening, drained back into it on closing and poured onto the cover. Only Android lets an app draw across both screens and over everything on them, and the meniscus is a GPU shader running at the screen's full rate.",
            "Fold speed" to "Every style reads how fast you folded. Opening, from the hinge passing 90 degrees to One UI switching; closing, from how quickly you usually close. A fast fold keeps only the movement: no sparks, no glow, no bloom. A slow one keeps every detail. Switch it off and every fold gets everything.",
            "The lock screen" to "Open the phone while it is locked and the same opening plays there: the glass parts onto your clock as it parts onto an app. The light lies above the lock and never takes a touch, so your PIN, face or fingerprint carries on beneath it. Close the phone and the light comes back out of the hinge across the cover, locked or not. Android asks for Accessibility access to draw there; drawing is all it is used for.",
            "What stays hidden" to "The preview's controls stay hidden in the stage until your finger lands on it. Travaso's light colour only appears when Travaso is chosen. The eyebrows and the lines under each title fall away while you fling the page, and the page itself stretches like one surface.",
            "The room's light" to "A real lamp looks different by day and by night, so these do too. In daylight you see the lamp: its housing, its dark lens, the unlit LEDs as dark beads, and crisp light with no bloom. At dusk a halo forms and the unlit beads hold embers. In the dark the housing disappears and only light is left, blooming onto your screen, a little dimmer so it is kind to your eyes. The light sensor is read while the screen is on, so it is ready the moment you fold.",
        )
        val DESIGN_NOTES = listOf(
            "Fanale" to "Alfa Romeo alone, like unlocking the car. The light starts at the hinge. Opening, a point rises out of it, splits, runs out along both bars and sweeps the full circle of each ring; the lamps bloom and the halves part. Closing is that path run back: the left ring from three o'clock clockwise, the right from nine o'clock anticlockwise, in step, then in along both bars to meet in the middle as the halves seal.",
            "Otto" to "Otto is Italian for eight: the lamps with figure-8 joints, a nod to the Fold 8. The bars leave their rings at opposite points, the left from its upper right and the right from its lower left, so the light's path traces the waist of an 8. Both lamps run at once, opening and closing alike: the rings sweep round together, the light runs in along both bars and meets in the middle; opening, the lamps bloom with the click and the halves part; closing, the halves seal on a strip of light. Until 28 Nov 2026 this was called Fanale, and today's Fanale was Fanale reversed.",
            "Circuito" to "Fanale in symmetry. Opening, both lamps light at their outer edges at once, the light runs round each ring both ways, in along the bars and meets on the crease. Closing runs it back out: a point in the narrowing gap splits, runs out along the bars and round each ring both ways, meeting at the lamps' outer edges, before the halves seal.",
            "There and back" to "Every transition is one path of light, or one body of liquid, and its closing retraces the path its opening takes in the opposite direction, so the two read as one gesture (Otto alone runs the same path both ways: its lamps always meet in the middle). The halves sweep in and almost meet, leaving a narrow strip of your screen so the lamps are seen; the light runs its path back; at contact, with the click, a thin strip of light seals the crease and draws in to a point. The four are listed in the same order everywhere, alphabetically.",
            "Your own pairing" to "Presets match an opening to its closing. Choose them separately and the preset row reads Custom; nothing is lost, and tapping a preset matches them again.",
            "Brightness and speed" to "Each direction has its own. Brightness runs from 60% to 160% of the designed light and lifts the glow, not only the colour. Speed runs from 0.7x to 1.4x. The closing still finishes before One UI switches, because its build is planned against your fold; a slower closing simply starts earlier. The tick under each slider is the designed value, and releasing near it settles there.",
            "Travaso" to "In place of Catenaria. No lamps: your screen as a liquid. Opening, it pours out of the crease as a column, then spreads sideways a beat behind, its corners relaxing from round into the screen's own as it seats. Closing drains it back, sides first, then the column, into the crease; once shut, it pours onto the cover from the hinge edge. Its light takes your wallpaper's colours, or champagne, rosso or Visconti.",
            "One climax" to "Every style keeps one moment: the seated bezel, the lights coming on, the liquid seating into the corners. The haptic click sits on it, and touch comes back the moment your screen is whole.",
        )
    }
}

/**
 * The stage: a sample home screen with the real overlay on top, playing the chosen transition.
 * Proximity (principle 3): its controls are hidden until a finger lands on the stage, then
 * gather beneath it and recede a few seconds after the last touch.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
/** The opening at [p] (1 closed, 0 open), full screen over a sample home screen. */
private fun MainActivity.showcase(p: Float) {
    val root = FrameLayout(this)
    val overlay = FoldOverlayView(this)
    root.addView(SampleScreen(this), FrameLayout.LayoutParams(-1, -1))
    root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    setContentView(root)
    root.post {
        MotionConfig.apply(this)
        overlay.mode = FoldOverlayView.Mode.OPEN
        overlay.density = 1f
        overlay.brightness = MotionConfig.openBrightness(this)
        overlay.setLight(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY), 0.55f)
        overlay.setContentSize(root.width, root.height)
        overlay.show(p)
    }
}

class Stage(ctx: Context) : FrameLayout(ctx), Fits {
    /** In a wide shape, how tall the pane lets the stage be; 0 when only the width decides. */
    override var maxH = 0
    private val content = SampleScreen(ctx)
    private val overlay = FoldOverlayView(ctx)
    private val controls = LinearLayout(ctx)
    private val hinge = ctx.text("", 12f, Kit.INK, 500).apply { letterSpacing = 0.12f; alpha = 0.7f }
    private var anim: ValueAnimator? = null
    private var fast = false
    /** The light to play in: null follows the room (or the clock), else a fixed darkness to compare stages. */
    var light: Float? = null
    private val fastChip: TextView
    private val hide = Runnable { showControls(false) }

    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, ctx.px(24).toFloat())
        }
        addView(content, LayoutParams(-1, -1))
        addView(overlay, LayoutParams(-1, -1))
        addView(hinge, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(ctx.px(16), ctx.px(14), 0, 0) })
        controls.orientation = LinearLayout.HORIZONTAL
        controls.gravity = Gravity.CENTER
        fun chip(label: String, onTap: () -> Unit) = ctx.text(label, 14f, Kit.INK, 500).apply {
            gravity = Gravity.CENTER
            setPadding(ctx.px(18), ctx.px(10), ctx.px(18), ctx.px(10))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xCC0E1311.toInt()); cornerRadius = ctx.px(22).toFloat(); setStroke(ctx.px(1), 0x40F6F1E6) }
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); onTap() }
        }
        controls.addView(chip("Open") { play(open = true) })
        controls.addView(chip("Close") { play(open = false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.px(10) })
        fastChip = chip("Slow fold") { fast = !fast; paintFast(); play(open = true) }
        controls.addView(fastChip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ctx.px(10) })
        controls.alpha = 0f
        controls.visibility = View.INVISIBLE
        controls.translationY = ctx.px(14).toFloat()
        addView(controls, LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = ctx.px(18) })
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) showControls(true); false }
        isClickable = true
    }

    private fun paintFast() {
        fastChip.text = if (fast) "Fast fold" else "Slow fold"
        fastChip.setTextColor(if (fast) Kit.CHAMPAGNE else Kit.INK)
    }

    private fun showControls(on: Boolean) {
        removeCallbacks(hide)
        // Hidden controls take no taps: the first touch only brings them to the surface
        if (on) controls.visibility = View.VISIBLE
        controls.animate().alpha(if (on) 1f else 0f).translationY(if (on) 0f else context.px(14).toFloat())
            .setDuration(if (on) Kit.SETTLE else 380).setInterpolator(Kit.ease)
            .withEndAction { if (!on) controls.visibility = View.INVISIBLE }.start()
        if (on) postDelayed(hide, Kit.RECEDE_MS)
    }

    fun setHinge(a: Float) { hinge.text = "HINGE ${a.toInt()}°" }

    override fun onMeasure(w: Int, h: Int) {
        // Always the same shape; in a short pane it shrinks to the height rather than being cut off
        var width = MeasureSpec.getSize(w)
        var height = (width / 1.16f).toInt()
        if (maxH in 1 until height) { height = maxH; width = (height * 1.16f).toInt() }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        overlay.setContentSize(w, h)
    }

    /** Holds one frame of the opening at [p] (1 closed, 0 open), for screenshots of each light. */
    fun hold(p: Float) {
        // Not laid out yet: try again once the stage has a size
        if (width == 0 || height == 0) { postDelayed({ hold(p) }, 120); return }
        anim?.cancel()
        MotionConfig.apply(context)
        overlay.mode = FoldOverlayView.Mode.OPEN
        overlay.density = 1f
        overlay.brightness = MotionConfig.openBrightness(context)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        overlay.setLight(hour, light ?: Ambient.darkness(context, hour))
        overlay.setContentSize(width, height)
        overlay.show(p)
    }

    /** Plays the opening or the closing of the chosen style, as the service would. */
    fun play(open: Boolean) {
        anim?.cancel()
        MotionConfig.apply(context)
        overlay.mode = if (open) FoldOverlayView.Mode.OPEN else FoldOverlayView.Mode.CLOSE
        overlay.density = if (fast && MotionConfig.concentrato(context)) MotionConfig.DENSITY_FLOOR else 1f
        overlay.brightness = if (open) MotionConfig.openBrightness(context) else MotionConfig.closeBrightness(context)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        overlay.setLight(hour, light ?: Ambient.darkness(context, hour))
        overlay.setContentSize(width, height)
        // Speed as the service applies it: the whole run shortens or stretches
        val speed = if (open) MotionConfig.openSpeed(context) else MotionConfig.closeSpeed(context)
        val build = 600f / speed; val finale = MotionConfig.finaleMsFor(MotionConfig.CLOSING_EFFECT) / speed
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (open) (MotionConfig.REVEAL_MS / speed).toLong() else (build + finale).toLong()
            interpolator = null
            addUpdateListener {
                val k = it.animatedFraction
                val p = if (open) 1f - FoldMath.glide(k) else {
                    val ms = k * (build + finale)
                    if (ms < build) MotionConfig.BUILD_END * FoldMath.magnetIn(ms / build)
                    else MotionConfig.BUILD_END + (1f - MotionConfig.BUILD_END) * FoldMath.smooth(FoldMath.clamp((ms - build) / finale))
                }
                overlay.show(p)
            }
            // A closing ends on black; after a beat the stage clears for the next play
            if (!open) addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { postDelayed({ if (anim?.isRunning != true) overlay.show(0f, 0f) }, 700) }
            })
            start()
        }
    }
}

/** A stand-in home screen for the stage: a dusk wallpaper, the time, and a grid of icons. */
class SampleScreen(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val colours = intArrayOf(0xFFC8463A.toInt(), 0xFF3F7FD1.toInt(), 0xFFE3A13B.toInt(), 0xFF4A9D6A.toInt(), 0xFF8A5CC7.toInt(), 0xFFD9BB86.toInt())

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0xFF1D2B3A.toInt(), 0xFF2A2233.toInt(), 0xFF3A2A24.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w * 0.72f, h * 0.28f, w * 0.5f, 0x55D67850, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        p.color = Kit.INK
        p.typeface = Kit.sans(context, 300)
        p.textSize = h * 0.14f
        c.drawText("22:38", w * 0.07f, h * 0.25f, p)
        val n = 6; val s = w * 0.075f; val gx = (w - n * s) / (n + 1)
        for (row in 0..2) for (i in 0 until n) {
            val x = gx + i * (s + gx); val y = h * 0.46f + row * (s + h * 0.07f)
            p.color = colours[(row * n + i) % colours.size]
            r.set(x, y, x + s, y + s)
            c.drawRoundRect(r, s * 0.28f, s * 0.28f, p)
        }
    }
}
