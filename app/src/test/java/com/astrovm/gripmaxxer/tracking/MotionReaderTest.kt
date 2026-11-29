package com.astrovm.gripmaxxer.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionReaderTest {

    @Test
    fun thighTiltUsesAllThreeAxesAndSmoothsAChangeInAngle() {
        val reader = MotionReader()
        assertEquals(45f, reader.update(Motion(3f, -4f, 5f), 1_000).thighTilt, 0.001f)
        // After 100 ms, the filter keeps 5/7 of the first reading's out-of-screen component.
        assertEquals(35.538f, reader.update(Motion(3f, -4f, 0f), 1_100).thighTilt, 0.001f)
    }

    @Test
    fun onlyReadingsBelowOrAboveTheForceLimitsTriggerAnEvent() {
        assertFalse(reading(3.5f).falling)
        assertTrue(reading(3.49f).falling)
        assertFalse(reading(14.5f).impact)
        assertTrue(reading(14.51f).impact)
        assertFalse(reading(19.6f).landing)
        assertTrue(reading(19.61f).landing)
    }

    @Test
    fun aQuietPhoneMustStayQuietForFourHundredMilliseconds() {
        val reader = MotionReader()
        assertFalse(reader.sample(10f, 1_000).still)
        // Exactly 0.5 m/s² away from the baseline is not calm, so the clock starts over.
        assertFalse(reader.sample(10.5f, 1_400).still)
        assertFalse(reader.sample(10f, 1_450).still)
        assertFalse(reader.sample(10f, 1_849).still)
        assertTrue(reader.sample(10f, 1_850).still)
    }

    @Test
    fun gentleAccelerationAdjustsTheBaselineButTheHigherReadingDoesNot() {
        // Eight samples at 10 Hz. At +1 m/s² the baseline slowly follows the change.
        assertEquals(0.31272f, travelAfterSteadyAcceleration(11f), 0.0001f)
        // At +2 m/s² there is no baseline adjustment, so more of the movement is kept.
        assertEquals(0.66255f, travelAfterSteadyAcceleration(12f), 0.0001f)
    }

    @Test
    fun travelStartsOverOnlyAfterSpeedPassesTheMovementLimitInEitherDirection() {
        // These 53 ms readings reach exactly ±0.06 m/s, below what counts as a direction.
        for ((sign, atLimit) in listOf(1 to 11.147277f, -1 to 8.852723f)) {
            val reader = MotionReader()
            reader.sample(10f, 1_000)
            assertEquals(sign * 0.00318f, reader.sample(atLimit, 1_053).travel, 0.00001f)
            val moving = reader.sample(10f + sign * 2f, 1_153).travel
            assertEquals(sign * 0.02520f, moving, 0.00001f)
            assertTrue(sign * reader.sample(10f + sign * 2f, 1_253).travel > sign * moving)
            // A strong move in the other direction starts a fresh distance, not a net total.
            val reversed = reader.sample(10f - sign * 6f, 1_353).travel
            assertTrue(sign * reversed < 0f)
        }
    }

    private fun reading(length: Float) = MotionReader().sample(length, 1_000)

    private fun travelAfterSteadyAcceleration(length: Float): Float {
        val reader = MotionReader()
        reader.sample(10f, 1_000)
        for (ms in 1_100L..1_700L step 100) reader.sample(length, ms)
        return reader.sample(length, 1_800).travel
    }

    private fun MotionReader.sample(length: Float, atMs: Long) = update(Motion(0f, -length, 0f), atMs)
}
