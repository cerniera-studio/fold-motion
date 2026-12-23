package com.fergusonconsultancy.foldmotion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sin

class HingeTurnTest {
    private fun run(ms: Int, rate: (Int) -> Float) =
        HingeTurn.Turn().apply { for (t in 0..ms step 10) add(1000L + t, rate(t)) }

    @Test fun tooFewReadingsSayNothing() {
        assertNull(HingeTurn.Turn().stopped())
        assertNull(run(300) { 0f }.stopped())
    }
    @Test fun itSaysHowFar() = assertEquals(10.0, run(1000) { Math.toRadians(20.0).toFloat() }.degrees()!!, 1.5)
    @Test fun lyingStillHasStopped() = assertEquals(true, run(600) { 0f }.stopped())
    @Test fun aHandsTremorHasStopped() = assertEquals(true, run(1000) { 0.25f * sin(it / 1000f * 6.28f * 8f) }.stopped())
    /** 180 degrees over 4 s, shared by both halves: 22 degrees a second each. */
    @Test fun aSlowCloseIsStillTurning() = assertEquals(false, run(1000) { -0.39f }.stopped())
    @Test fun aCloseThatStopsHasStopped() = assertEquals(true, run(1500) { if (it < 1000) 1.5f else 0f }.stopped())
}
