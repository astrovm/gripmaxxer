package com.astrovm.gripmaxxer.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PocketReaderTest {

    @Test
    fun aSquatNeedsToPassTheEndsOfTheTiltGap() {
        val squat = requireNotNull(PocketReader.forExercise(Exercise.SQUAT))
        assertEquals(Position.REST, squat.read(reading(tilt = 34.9f)))
        assertNull(squat.read(reading(tilt = 35f)))
        assertNull(squat.read(reading(tilt = 65f)))
        assertEquals(Position.PEAK, squat.read(reading(tilt = 65.1f)))
    }

    @Test
    fun aPushUpNeedsLevelThighsAndARealReturnEvenAfterAPause() {
        val press = requireNotNull(PocketReader.forExercise(Exercise.PUSH_UP))
        assertNull(press.read(reading(tilt = 49.9f, travel = -0.06f)))
        assertEquals(Position.REST, press.read(reading(tilt = 50f, still = true)))
        assertNull(press.read(reading(tilt = 50f, travel = -0.059f)))
        assertEquals(Position.PEAK, press.read(reading(tilt = 50f, travel = -0.06f)))
        assertNull(press.read(reading(tilt = 50f, still = true)))
        assertNull(press.read(reading(tilt = 50f, travel = 0.035f)))
        assertNull(press.read(reading(tilt = 50f, still = true)))
        assertEquals(Position.REST, press.read(reading(tilt = 50f, travel = 0.06f * 0.6f)))
    }

    private fun reading(tilt: Float, travel: Float = 0f, still: Boolean = false) =
        MotionState(tilt, travel, still, falling = false, impact = false, landing = false)
}
