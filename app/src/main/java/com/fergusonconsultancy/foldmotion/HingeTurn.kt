package com.fergusonconsultancy.foldmotion

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs

/**
 * Is the phone still turning on its hinge, or has it stopped (23 Dec 2026)? The Fold's hinge
 * sensor reports only 0, 90 and 180 degrees, and often nothing mid-close, so by itself it can't
 * tell a slow close from a phone half-folded and held (Flex Mode). The gyroscope can: a close
 * turns the phone steadily about the crease; a hand's tremor turns it back and forth and comes to
 * nothing. So this adds up the turn over the last [WINDOW_MS] and asks whether it amounts to
 * anything. Listened to only while a close is playing.
 *
 * The crease runs along the device's y axis, whichever way round the screen is showing.
 * If only the half without the sensor moves, a slow close reads as stopped: the screen is given
 * back early and the light still arrives on the cover.
 */
class HingeTurn : SensorEventListener {
    private val turn = Turn()

    fun start(sm: SensorManager) {
        turn.clear()
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            runCatching { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
    }

    fun stop(sm: SensorManager) { runCatching { sm.unregisterListener(this) } }

    /** True: stopped. False: still turning. Null: not enough readings to say. */
    fun stopped(): Boolean? = turn.stopped()

    /** For the log: how far it turned in the window. */
    fun describe(): String = turn.degrees()?.let { "turned ${"%.1f".format(java.util.Locale.UK, it)}° in ${WINDOW_MS}ms" } ?: "no reading"

    override fun onSensorChanged(e: SensorEvent) = turn.add(e.timestamp / 1_000_000L, e.values[1])
    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit

    /** The sum itself, apart from Android so it can be tested. */
    class Turn {
        private val at = LongArray(SIZE)
        private val rate = FloatArray(SIZE)
        private var head = 0
        private var count = 0

        fun clear() { head = 0; count = 0 }

        /** A reading: when, in ms, and how fast about the crease, in radians a second. */
        fun add(ms: Long, radPerSec: Float) {
            at[head] = ms; rate[head] = radPerSec
            head = (head + 1) % SIZE
            if (count < SIZE) count++
        }

        fun stopped(): Boolean? = degrees()?.let { it < STILL_DEG }

        /** How far the phone has turned over the window, either way; null with too few readings. */
        fun degrees(): Double? {
            if (count < 2) return null
            var i = (head - 1 + SIZE) % SIZE
            val newest = at[i]
            var sum = 0f
            for (n in 1 until count) {
                val before = (i - 1 + SIZE) % SIZE
                sum += (rate[i] + rate[before]) / 2f * (at[i] - at[before]) / 1000f
                if (newest - at[before] >= WINDOW_MS) return abs(Math.toDegrees(sum.toDouble()))
                i = before
            }
            return null
        }
    }

    companion object {
        private const val SIZE = 256
        const val WINDOW_MS = 450L
        /** Under this many degrees in the window (about 9 a second) the phone isn't being closed. */
        const val STILL_DEG = 4.0
    }
}
