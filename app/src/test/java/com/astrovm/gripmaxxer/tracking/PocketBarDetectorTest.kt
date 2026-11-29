package com.astrovm.gripmaxxer.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketBarDetectorTest {

    @Test
    fun pullMustStartUprightAndTheHangMustLastBeforeItCounts() {
        val bar = PocketBarDetector()
        assertFalse(bar.update(reading(tilt = 45f, travel = 0.08f), 1_000))
        assertFalse(bar.update(reading(tilt = 45f, travel = 0.08f), 2_200))
        assertNull(bar.candidateAtMs)
        assertFalse(bar.update(reading(travel = 0.08f), 2_300))
        assertFalse(bar.update(reading(travel = 0.08f), 3_299))
        assertNull(bar.candidateAtMs)
        assertFalse(bar.update(reading(travel = 0.08f), 3_300))
        assertEquals(3_300L, bar.candidateAtMs)
        assertFalse(bar.jumped)
        assertFalse(bar.update(reading(), 3_899))
        assertTrue(bar.update(reading(), 3_900))
        assertEquals(3_300L, bar.hangStartedAtMs)
    }

    @Test
    fun aFootstepCancelsAPullBeforeItBecomesAHang() {
        val bar = PocketBarDetector()
        bar.update(reading(), 1_000)
        bar.update(reading(travel = 0.1f), 2_000)
        assertEquals(2_000L, bar.candidateAtMs)
        assertFalse(bar.update(reading(impact = true), 2_200))
        assertNull(bar.candidateAtMs)
        assertFalse(bar.update(reading(), 3_000))
    }

    @Test
    fun aJumpCanCatchTheBarWithASoftImpact() {
        val bar = PocketBarDetector()
        bar.update(reading(falling = true), 1_000)
        bar.update(reading(falling = true), 1_049)
        assertNull(bar.candidateAtMs)
        bar.update(reading(falling = true), 1_050)
        assertEquals(1_050L, bar.candidateAtMs)
        assertTrue(bar.jumped)
        bar.update(reading(falling = true), 1_100)
        assertFalse(bar.update(reading(impact = true), 1_101))
        assertEquals(1_050L, bar.candidateAtMs)
        assertFalse(bar.update(reading(), 1_699))
        assertTrue(bar.update(reading(), 1_700))
        assertEquals(1_050L, bar.hangStartedAtMs)
    }

    @Test
    fun shortFallsAndLateImpactsDoNotEndTheHang() {
        for ((fallMs, landingDelayMs) in listOf(49L to 400L, 50L to 401L)) {
            val bar = hangingBar()
            bar.update(reading(falling = true), 3_000)
            bar.update(reading(falling = true), 3_000 + fallMs)
            val impactAt = 3_000 + fallMs + landingDelayMs
            assertTrue(bar.update(reading(impact = true), impactAt))
            assertEquals(impactAt, bar.lastGripAtMs)
        }
    }

    @Test
    fun aFallAndImpactAtTheLimitsEndTheHangAtTheRelease() {
        val bar = hangingBar()
        assertTrue(bar.update(reading(impact = true), 2_800)) // No fall yet.
        assertTrue(bar.update(reading(falling = true), 3_000))
        assertTrue(bar.update(reading(falling = true), 3_050))
        assertFalse(bar.update(reading(impact = true), 3_450))
        assertEquals(3_000L, bar.lastGripAtMs)
        assertNull(bar.hangStartedAtMs)
    }

    @Test
    fun threeFootstepsFitInAnInclusiveWindowAndDoNotCarryIntoTheNextHang() {
        val bar = hangingBar()
        val step = reading(impact = true)
        assertTrue(bar.update(step, 3_000))
        assertTrue(bar.update(step, 3_500))
        assertFalse(bar.update(step, 6_000))
        assertEquals(3_000L, bar.lastGripAtMs)

        // Mount again before the last two old steps would expire.
        bar.update(reading(travel = 0.1f), 6_100)
        assertTrue(bar.update(reading(), 6_700))
        assertTrue(bar.update(step, 6_800))
        assertTrue(bar.update(step, 6_900))
        assertFalse(bar.update(step, 7_000))
        assertEquals(6_800L, bar.lastGripAtMs)
    }

    @Test
    fun footstepsOlderThanThreeSecondsDoNotCount() {
        val bar = hangingBar()
        val step = reading(impact = true)
        assertTrue(bar.update(step, 3_000))
        assertTrue(bar.update(step, 3_500))
        assertTrue(bar.update(step, 6_001))
        assertFalse(bar.update(step, 6_200))
        assertEquals(3_500L, bar.lastGripAtMs)
    }

    private fun hangingBar(): PocketBarDetector = PocketBarDetector().apply {
        update(reading(), 1_000)
        update(reading(travel = 0.1f), 2_000)
        assertTrue(update(reading(), 2_600))
    }

    private fun reading(
        tilt: Float = 5f,
        travel: Float = 0f,
        falling: Boolean = false,
        impact: Boolean = false,
    ) = MotionState(tilt, travel, still = false, falling = falling, impact = impact, landing = false)
}
