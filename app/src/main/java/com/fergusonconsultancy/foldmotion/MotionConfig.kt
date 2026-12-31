package com.fergusonconsultancy.foldmotion

/**
 * 22 Oct 2026: opening Lit Glass (Frame of Light without the lacquer: dark glass, Visconti light inside it), chosen in Studio.
 * 19 Oct 2026: design charter applied (project doc fold-motion-design-charter.md): opening reflection right to left,
 *   arched bezel window, champagne motes, touch returns as the bezel seats, seal flash removed, the last light settles,
 *   light follows the time of day.
 * 18 Oct 2026 (night): opening Frame of Light, chosen in Studio: closingEffect "aperture", openingEffect "frame", finish "visconti", effectMs 900, revealMs 1000, previewed at 1x.
 * 18 Oct 2026 (late): soft-close attraction on closing, rounded release on opening, Signature break-away glow and haptic, parting on real time.
 * 18 Oct 2026: magnetic motion curves (attraction on closing, cling and release on opening), opening 1000ms.
 * 18 Oct 2026: closing planned backwards from the predicted switch (fixed finale, elastic build-up).
 * 18 Oct 2026: Arch Aperture made a grand closing (lacquer curtains, champagne rim, seal flash, last point of light).
 * 18 Oct 2026: Signature made grander (800ms, bigger ignition, brighter flood fronts, lip flare).
 * 16 Oct 2026 (late): opening Signature (champagne seam, lacquer flood, reflection, parting); Hinge Shade rejected.
 * 16 Oct 2026 (night): closingEffect "aperture", openingEffect "hingeshade", finish "visconti", effectMs 900, revealMs 650.
 * 16 Oct 2026 (night): Lacquer Panel closing and opening.
 * 16 Oct 2026 (evening): closing Lacquer Panel, opening Arch Aperture, chosen in Studio.
 * 16 Oct 2026: closing Ruled Surface (Gaudí), opening Crease Split; Nave of Light tried and dropped.
 * 15 Oct 2026: Crease Split closing and opening.
 * Earlier, 14 Oct 2026:
 *   closingEffect "composition" (De Stijl, One Plane), openingEffect "creasesplit",
 *   finish "visconti", effectMs 900, revealMs 400 (lengthened to 650 on 14 Oct after testing), previewed at 1x
 *
 * Closing plays on the main screen and reaches black before One UI switches
 * to the cover. Opening blacks out the cover the moment the hinge reports
 * 90 degrees, then reveals the main screen the moment One UI switches.
 *
 * The green is an approximation of Alfa Romeo's metallic Verde Visconti;
 * no official colour value was available.
 */
object MotionConfig {
    enum class Effect { ONE_PLANE, CREASE_SPLIT, RULED_SURFACE, NAVE_OF_LIGHT, LACQUER_PANEL, ARCH_APERTURE, HINGE_SHADE, SIGNATURE, FRAME_OF_LIGHT, LIT_GLASS, LAMP_GLASS, FANALE, TRAVASO, FANALE_REVERSE, CIRCUITO }

    /**
     * The pairings Mechack chooses between in the app (23 Oct 2026). Each names its closing and
     * opening; [apply] sets them before every run.
     */
    /**
     * The transitions (30 Oct 2026): four, in alphabetical order, and the same four names in
     * every list. Each is one path of light (or one body of liquid); its closing retraces the path its
     * opening takes, in the opposite direction, so opening and closing are one gesture, there
     * and back. Choosing one here sets both; they can still be mixed below.
     */
    enum class Style(val label: String, val detail: String, val closing: Effect, val opening: Effect) {
        CIRCUITO("Circuito", "Both lamps light at their outer edges and the light runs round the rings and in to the crease. Closing runs it back out.", Effect.CIRCUITO, Effect.CIRCUITO),
        FANALE_REVERSE("Fanale", "Light rises from the hinge, out along the bars and round the rings. Closing runs it back round the rings and in to the crease.", Effect.FANALE_REVERSE, Effect.FANALE_REVERSE),
        FANALE("Otto", "The lamps with figure-8 joints, a nod to the Fold 8: both rings sweep round together, the light runs in along both bars and meets in the middle, opening and closing.", Effect.FANALE, Effect.FANALE),
        TRAVASO("Travaso", "Your screen pours out of the crease like a liquid and spreads to fill the glass; closing drains it back into the crease and pours it onto the cover.", Effect.TRAVASO, Effect.TRAVASO),
    }

    /**
     * The colour of Travaso's meniscus: glow and core. THEME (27 Nov 2026, the default) takes it
     * from the wallpaper's Material You accent, warmed a touch and held below paint-like
     * saturation; a theme too grey to carry light falls back to champagne.
     */
    enum class Rim(val label: String, val glow: Int, val core: Int) {
        THEME("Your colours", android.graphics.Color.rgb(236, 196, 120), android.graphics.Color.rgb(255, 244, 222)),
        /** Soglia (13 Dec 2026): the colour of the app the screen opens onto; your colours on the home screen. */
        APP("The app", android.graphics.Color.rgb(236, 196, 120), android.graphics.Color.rgb(255, 244, 222)),
        CHAMPAGNE("Champagne", android.graphics.Color.rgb(236, 196, 120), android.graphics.Color.rgb(255, 244, 222)),
        ROSSO("Rosso", android.graphics.Color.rgb(246, 20, 34), android.graphics.Color.rgb(255, 118, 98)),
        VISCONTI("Visconti", android.graphics.Color.rgb(36, 222, 120), android.graphics.Color.rgb(200, 255, 214)),
    }

    fun rim(context: android.content.Context): Rim = runCatching {
        Rim.valueOf(context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString("rim", null)!!)
    }.getOrDefault(Rim.THEME)

    /** The meniscus colours in use: the chosen house colour, or the theme's, resolved. */
    var RIM_GLOW = Rim.CHAMPAGNE.glow
    var RIM_CORE = Rim.CHAMPAGNE.core

    /**
     * Resolves RIM_GLOW and RIM_CORE from the choice; for THEME, from the wallpaper's accent; for
     * APP (Soglia), from the icon of the app in front, or, with [preview], the last app you had
     * open (the settings screen is itself in front then). The home screen, or no app known,
     * falls back to the theme's.
     */
    fun resolveRim(context: android.content.Context, preview: Boolean = false) {
        val r = RIM
        if (r == Rim.APP) {
            val light = AppLight.light(context, preview)
            if (light != null) { RIM_GLOW = light.first; RIM_CORE = light.second; return }
            resolveTheme(context); return
        }
        if (r != Rim.THEME) { RIM_GLOW = r.glow; RIM_CORE = r.core; return }
        resolveTheme(context)
    }

    private fun resolveTheme(context: android.content.Context) {
        val accent = runCatching { context.getColor(android.R.color.system_accent1_300) }.getOrNull()
        if (accent == null) { RIM_GLOW = Rim.CHAMPAGNE.glow; RIM_CORE = Rim.CHAMPAGNE.core; return }
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(accent, hsv)
        if (hsv[1] < 0.12f) { RIM_GLOW = Rim.CHAMPAGNE.glow; RIM_CORE = Rim.CHAMPAGNE.core; return }
        // Warmed: the hue moved an eighth of the way towards amber, the short way round
        var dh = 38f - hsv[0]
        if (dh > 180f) dh -= 360f
        if (dh < -180f) dh += 360f
        hsv[0] = (hsv[0] + dh * 0.125f + 360f) % 360f
        // Light, not paint: saturation capped, brightness kept high
        hsv[1] = hsv[1].coerceIn(0.25f, 0.62f)
        hsv[2] = hsv[2].coerceAtLeast(0.88f)
        val glow = android.graphics.Color.HSVToColor(hsv)
        RIM_GLOW = glow
        // The core: a soft near-white tinted by the glow, the one highlight
        RIM_CORE = android.graphics.Color.rgb(
            255 - (255 - android.graphics.Color.red(glow)) / 5,
            255 - (255 - android.graphics.Color.green(glow)) / 5,
            255 - (255 - android.graphics.Color.blue(glow)) / 5)
    }

    fun setRim(context: android.content.Context, r: Rim) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString("rim", r.name).apply()
        RIM = r
        resolveRim(context, preview = true)
    }

    /**
     * Concentrato (Bellezza Necessaria, principle 2): the faster the fold, the emptier the
     * transition. On by default; off keeps every detail at every speed.
     */
    fun concentrato(context: android.content.Context) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("concentrato", true)

    fun setConcentrato(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("concentrato", on).apply()

    /**
     * Light follows the room (11 Nov 2026): the lamps take their look from the ambient light
     * sensor. On by default; off leaves it to the clock.
     */
    fun followRoom(context: android.content.Context) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("follow_room", true)

    fun setFollowRoom(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("follow_room", on).apply()

    /**
     * Chiavistello (26 Dec 2026): the opening plays over the lock screen too, and since Ritorno
     * (31 Dec 2026) a close finishes on a locked cover. On by default; it
     * needs Accessibility access, and without it an opening waits for the unlock as before.
     */
    fun overLock(context: android.content.Context) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("over_lock", true)

    fun setOverLock(context: android.content.Context, on: Boolean) =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("over_lock", on).apply()

    var RIM = Rim.THEME
        private set

    private const val PREFS = "fold_motion"
    private const val STYLE_KEY = "style"

    /** Membrana, then Catenaria, were replaced by Travaso (27 Nov 2026): a saved choice of either becomes Travaso. */
    private fun migrate(name: String?): String? = if (name == "MEMBRANA" || name == "CATENARIA") "TRAVASO" else name

    fun style(context: android.content.Context): Style = runCatching {
        Style.valueOf(migrate(context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(STYLE_KEY, null))!!)
    }.getOrDefault(Style.FANALE)

    /** A preset: sets the opening and the closing together. */
    fun setStyle(context: android.content.Context, s: Style) {
        prefs(context).edit().putString(STYLE_KEY, s.name).putString(OPENING_KEY, s.opening.name).putString(CLOSING_KEY, s.closing.name).apply()
        apply(context)
    }

    // ---- Fine tuning (24 Oct 2026): opening and closing chosen and tuned separately ----------

    /** The openings offered in the app. */
    enum class Opening(val label: String, val detail: String, val effect: Effect) {
        CIRCUITO("Circuito", "From both lamps' outer edges, round each ring both ways, in along the bars; the two lights meet on the crease, bloom, and the halves part", Effect.CIRCUITO),
        FANALE_REVERSE("Fanale", "A point of light rises from the hinge, splits, runs out along both bars and sweeps the full circle of each ring; the lamps bloom and the halves part", Effect.FANALE_REVERSE),
        FANALE("Otto", "Both rings sweep round together, each from where its bar leaves it, then the light runs in along both bars and meets in the middle; the lamps bloom with the click and the halves part", Effect.FANALE),
        TRAVASO("Travaso", "Your screen pours out of the crease as a column, then spreads sideways a beat behind, its corners relaxing into the screen's own; one warm meniscus of light on its edge", Effect.TRAVASO),
    }

    /** The closings offered in the app. */
    enum class Closing(val label: String, val detail: String, val effect: Effect) {
        CIRCUITO("Circuito", "The opening run back: a point in the closing gap splits, runs out along both bars and round each ring both ways, meeting at the outer edges; the halves seal on a strip of light", Effect.CIRCUITO),
        FANALE_REVERSE("Fanale", "The opening run back: the left ring from three o'clock clockwise, the right from nine anticlockwise, then in along both bars to meet in the middle as the halves seal", Effect.FANALE_REVERSE),
        FANALE("Otto", "As it opens: both rings sweep round together, then in along both bars to meet in the middle as the halves seal on a strip of light", Effect.FANALE),
        TRAVASO("Travaso", "The opening run back: your screen drains into the crease, sides first, then the column; once shut, the same liquid pours in from the hinge edge of the cover", Effect.TRAVASO),
    }

    private const val OPENING_KEY = "opening_effect"
    private const val CLOSING_KEY = "closing_effect"
    private fun prefs(c: android.content.Context) = c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

    fun opening(c: android.content.Context): Opening =
        Opening.entries.firstOrNull { it.effect.name == migrate(prefs(c).getString(OPENING_KEY, null)) }
            ?: Opening.entries.firstOrNull { it.effect == style(c).opening } ?: Opening.FANALE

    fun closing(c: android.content.Context): Closing =
        Closing.entries.firstOrNull { it.effect.name == migrate(prefs(c).getString(CLOSING_KEY, null)) }
            ?: Closing.entries.firstOrNull { it.effect == style(c).closing } ?: Closing.FANALE

    fun setOpening(c: android.content.Context, o: Opening) { prefs(c).edit().putString(OPENING_KEY, o.effect.name).apply(); apply(c) }
    fun setClosing(c: android.content.Context, k: Closing) { prefs(c).edit().putString(CLOSING_KEY, k.effect.name).apply(); apply(c) }

    /** The preset matching the chosen opening and closing, if any. */
    fun matchingStyle(c: android.content.Context): Style? = Style.entries.firstOrNull { it.opening == opening(c).effect && it.closing == closing(c).effect }

    /**
     * Brightness of the light (a multiplier: 0.6 dim to 1.6 vivid) and speed (1 as designed,
     * above 1 quicker, below 1 slower), each for the opening and the closing.
     */
    fun openBrightness(c: android.content.Context) = prefs(c).getFloat("open_brightness", 1f)
    fun closeBrightness(c: android.content.Context) = prefs(c).getFloat("close_brightness", 1f)
    fun openSpeed(c: android.content.Context) = prefs(c).getFloat("open_speed", 1f)
    fun closeSpeed(c: android.content.Context) = prefs(c).getFloat("close_speed", 1f)
    fun setTuning(c: android.content.Context, key: String, v: Float) = prefs(c).edit().putFloat(key, v).apply()

    const val BRIGHTNESS_MIN = 0.6f
    const val BRIGHTNESS_MAX = 1.6f
    const val SPEED_MIN = 0.7f
    const val SPEED_MAX = 1.4f

    /** Reads the chosen opening and closing into the effects the overlay draws. */
    fun apply(context: android.content.Context) {
        CLOSING_EFFECT = closing(context).effect
        OPENING_EFFECT = opening(context).effect
        RIM = rim(context)
        resolveRim(context)
    }

    /** Closing effect; set from the chosen closing in the app. */
    var CLOSING_EFFECT = Effect.FANALE
        private set

    /** Opening effect; set from the chosen opening in the app. */
    var OPENING_EFFECT = Effect.FANALE
        private set

    /** Giulietta: the lamps in Alfa red inside the dark Visconti glass (false: Visconti light). */
    const val LAMP_GLASS_ROSSO = true

    /**
     * Fanale, as shares of the reveal's time: the left ring closes and the lamps bloom at
     * LIGHTS_T (the haptic click); touch returns at TOUCH_T, when the halves have nearly gone.
     * Closing: the halves meet at CONTACT_P of the closing's progress (the click).
     */
    const val FANALE_LIGHTS_T = 0.37f
    const val FANALE_TOUCH_T = 0.8f
    const val FANALE_CONTACT_P = 0.545f

    /**
     * Travaso (27 Nov 2026, replacing Catenaria and Membrana before it), as shares of the reveal's
     * time: the liquid seats into the screen's corners at SEAT_T (the haptic click, and touch
     * returns). Closing: the last of the column drains into the crease at CONTACT_P.
     */
    const val TRAVASO_SEAT_T = 0.7f
    const val TRAVASO_CONTACT_P = 0.9f

    /**
     * Travaso, a slow close: while waiting for the hinge the column sinks from BUILD_END
     * towards this progress (short of CONTACT_P), easing with this time constant in ms.
     */
    const val TRAVASO_CREEP_P = 0.8f
    const val TRAVASO_CREEP_MS = 700f

    /**
     * Fanale reversed, as shares of the reveal's time: the closing's contact (p = 0.545) comes at
     * about 0.48 of the reveal (the click), and touch returns at 0.75, the halves nearly gone.
     */
    /**
     * Circuito (24 Oct 2026), as shares of the reveal's time: the two lights meet on the crease
     * at MEET_T (the haptic click, the bloom); the halves part from PART_T; touch returns at TOUCH_T.
     */
    const val CIRCUITO_MEET_T = 0.37f
    const val CIRCUITO_PART_T = 0.44f
    const val CIRCUITO_TOUCH_T = 0.78f

    const val FANALE_REVERSE_CLICK_T = 0.42f
    const val FANALE_REVERSE_TOUCH_T = 0.8f

    /**
     * Concentrato's speed scale. Opening: the time from the hinge passing 90 degrees to One UI
     * switching (fast at or under FAST, slow at or over SLOW). Closing: the build-up time the
     * plan has, which follows how quickly this owner usually closes.
     */
    const val OPEN_FAST_MS = 140L
    const val OPEN_SLOW_MS = 520L
    /** Fewest details Concentrato keeps: the trajectory always stays. */
    const val DENSITY_FLOOR = 0.25f

    /**
     * Nave of Light: reveal progress at which the darkness starts lifting. The ribs
     * finish growing at about 0.68, so the screen stays covered until then.
     * Was 0.22 (lifting while the ribs grew); raised on 16 Oct 2026.
     */
    const val NAVE_LIFT_START = 0.6f

    /** Closing effect length before Animator duration scale, when there is time for all of it. */
    const val EFFECT_MS = 900L

    /**
     * Closing is planned backwards from the predicted switch (18 Oct 2026). The finale,
     * from BUILD_END to black (the seal and the last point of light), always gets
     * FINALE_MS and ends SWITCH_SAFETY_MS before the switch is expected. The build-up
     * (0 to BUILD_END) gets what is left, never less than MIN_BUILD_MS.
     */
    const val FINALE_MS = 300L

    /**
     * 30 Oct 2026: a lamp closing's light path is the point of it, so its seal (the strip of
     * light after contact) is kept short and the path gets the rest of the fold. At a typical
     * half-second fold that is about two thirds of it, where it used to be about a third.
     */
    const val LAMP_FINALE_MS = 130L

    /** For Scatto's preview: ms from an opening's climax to touch returning, at the designed speed. */
    fun climaxToTouchMs(e: Effect): Int = (REVEAL_MS * when (e) {
        Effect.FANALE -> FANALE_TOUCH_T - FANALE_LIGHTS_T
        Effect.TRAVASO -> 0f
        Effect.FANALE_REVERSE -> FANALE_REVERSE_TOUCH_T - FANALE_REVERSE_CLICK_T
        Effect.CIRCUITO -> CIRCUITO_TOUCH_T - CIRCUITO_MEET_T
        else -> 0.3f
    }).toInt()

    fun finaleMsFor(e: Effect) = when (e) {
        Effect.FANALE, Effect.FANALE_REVERSE, Effect.CIRCUITO -> LAMP_FINALE_MS
        else -> FINALE_MS
    }
    const val BUILD_END = 0.55f
    const val SWITCH_SAFETY_MS = 40L
    const val MIN_BUILD_MS = 60L

    /**
     * Opening reveal length before Animator duration scale. Taps are ignored while it
     * plays. 1000ms since 18 Oct 2026 (magnetic motion, slowed as far as is sensible;
     * was 800ms, 650ms before that).
     */
    const val REVEAL_MS = 1000L

    /**
     * Signature: share of the reveal's time at which the halves break their magnetic
     * hold (the parting starts at 0.5 over 0.45, and the cling is the first 20% of it).
     * The glow crests and a light haptic click plays here: 590ms into a 1000ms reveal.
     */
    const val SIGNATURE_BREAK_T = 0.5f + 0.2f * 0.45f

    /**
     * Frame of Light, as shares of the reveal's time. The halves part from 0.42 over 0.34,
     * so the hold gives at 0.488 (the glow crests); the bezel seats at 0.735 (the haptic
     * click, mirroring the closing's click at contact); it holds until 0.84, then slides away.
     */
    const val FRAME_BREAK_T = 0.42f + 0.2f * 0.34f
    const val FRAME_SEAT_T = 0.735f
    const val FRAME_HOLD_T = 0.84f

    /** Closing stages, as shares of eased progress (0 to 1). Rules draw from 0. */
    const val PLANE_START = 0.20f
    const val PLANE_SPAN = 0.60f
    const val DUSK_START = 0.80f

    /** Haptic moments: a soft tick as the motion starts, a crisp click on the crease flash (Crease Split) or as the plane lands (One Plane). */
    const val TICK_AT = 0.03f
    const val CLICK_AT = 0.7f

    /** Stay black this long after the effect if no screen switch follows, then fade out. */
    const val HOLD_TIMEOUT_MS = 600L

    /** Travaso: how long the pour onto the cover takes, at the designed speed. */
    const val COVER_POUR_MS = 600L

    /** The lamp transitions' arrival on the cover: the light from the hinge, one bloom, then away. */
    const val COVER_LAMP_MS = 720L

    /**
     * Travaso: the pour onto the cover holds black this long after the switch, for the cover
     * glass to light (27 Nov 2026: both panels are one display, already reported on from the
     * inner screen, so the display state cannot say when the cover is showing; started sooner,
     * only the pour's last stretch, light in the corners, was ever seen).
     */
    const val COVER_SETTLE_MS = 340L

    /** The cover's light is cleared this long after it should have ended, even if frames stall. */
    const val COVER_GRACE_MS = 1000L

    /** Ritorno: shut onto a dark cover, how soon it must light for the close to still finish there. */
    const val RETURN_WAIT_MS = 1500L

    /** Diagnostics: how long after shutting the cover is looked at, to count it locked, dark or open. */
    const val SHUT_LOOK_MS = 1000L

    /**
     * A slow close waits for the hinge to report shut (or for One UI to switch to the cover: on
     * the Fold 8 the hinge often reports nothing mid-close and only 180 to 0 after the switch),
     * for as long as the phone is still turning on its hinge (HingeTurn). Once it stops, it is
     * being held half-folded (Flex Mode) and the screen is given straight back (23 Dec 2026:
     * the wait used to run to 6 s, so the light stayed over every app in Flex Mode). This is the
     * longest it waits however the phone moves. Kept under WATCHDOG_MS.
     */
    const val SLOW_CLOSE_WAIT_MS = 4000L

    /** The wait past the build-up when the gyroscope says nothing at all. */
    const val BLIND_WAIT_MS = 900L

    /** Nothing of a close may be left after this long, even if Android stops delivering frames. */
    const val CLOSE_DEADLINE_MS = 5500L

    /** Half-folded and held, One UI can report flat for a moment; shorter than this is not an opening. */
    const val FLAT_BLIP_MS = 300L
    const val FADE_MS = 200L

    /**
     * Opening: give up if One UI has not switched to the main screen this long after
     * arming. Was 700ms; raised on 16 Oct 2026 after a wake from screen-off took longer.
     */
    const val ARM_TIMEOUT_MS = 1500L

    /** Opened asleep: how often to look whether the phone has woken. */
    const val WAKE_CHECK_MS = 16L



    /** Opening onto the lock screen without Chiavistello's access: how long to wait for an unlock before skipping the reveal. */
    const val UNLOCK_WAIT_MS = 2500L

    /** A closing step this soon after an opening step is the hinge bouncing, not a close. */
    const val BOUNCE_GUARD_MS = 600L

    /**
     * Opening: if One UI switches to the main screen before the hinge sensor has
     * reported the opening, cover and reveal anyway. The screen may show for a
     * frame or two before the cover lands; set false to skip the effect instead.
     */
    const val CATCH_UP_REVEAL = true

    /** The curtain (Job 8): how long our own black has to reach the glass before the curtain comes down. */
    const val CURTAIN_HANDOVER_MS = 34L

    /**
     * How long an opening waits, black, for the main screen to light (27 Dec 2026, his log: 338ms, and the
     * old limit was 350). Past it the light was spent on dark glass, and the page arrived with it.
     */
    const val DARK_WAIT_MAX_MS = 2000L

    /** Once it is lit, how long to wait for proof that our own black is on the glass. */
    const val CURTAIN_PROOF_MAX_MS = 700L

    /** And at least this many frames, so a phone too busy to draw isn't given up on (67ms at 120 a second). */
    const val CURTAIN_PROOF_FRAMES = 8

    /** The curtain found on the main screen with nothing playing comes down after this. */
    const val CURTAIN_CHECK_MS = 700L

    /** Opening: the covering window is at least this many pixels square, larger than either panel. */
    const val OVERSIZE_MIN_PX = 2800

    /** Opening: the overlay is cleared this long after the reveal should have ended, even if frames stall. Covers a late first frame. */
    const val REVEAL_GRACE_MS = 400L

    /**
     * Normal window opacity. Android 12+ blocks touches through another app's
     * window above 80%, and caps a touch-through overlay at 80% however opaque it
     * asks to be; so while an effect covers the screen the window takes touches
     * and is fully opaque, and it always drops back to touch-through at 80% after.
     */
    const val IDLE_WINDOW_ALPHA = 0.8f

    /** Direction of motion across the main screen. Left to right since 13 Oct 2026. */
    const val LEFT_TO_RIGHT = true

    /** Anything still playing after this long is stuck and gets reset. */
    const val WATCHDOG_MS = 7000L

    /** Android's standard hinge sensor reports 90 degree steps; ignore jitter below this. */
    const val MOVE_THRESHOLD_DEG = 1.5f
}
