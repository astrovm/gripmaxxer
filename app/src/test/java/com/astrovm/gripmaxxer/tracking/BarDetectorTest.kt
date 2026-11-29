package com.astrovm.gripmaxxer.tracking

import com.astrovm.gripmaxxer.tracking.Poses.without
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarDetectorTest {

    private val bar = BarDetector()
    private var now = 0L

    /** Feeds [pose] every 50 ms for [ms] and returns the last result. */
    private fun feed(pose: Pose?, ms: Long): Boolean {
        var result = bar.onBar
        val end = now + ms
        while (now < end) {
            result = bar.update(pose, now)
            now += 50
        }
        return result
    }

    @Test
    fun hangingStartsAfterAShortHold() {
        assertFalse(feed(Poses.deadHang, 250))
        assertTrue(feed(Poses.deadHang, 100))
        assertEquals(0L, bar.hangStartedAtMs)
    }

    @Test
    fun gripHeightScalesWithThePersonInTheFrame() {
        for (scale in listOf(1, 2)) {
            val detector = BarDetector()
            // 120 px torso at 1×. Both hands must reach half a torso above the shoulders.
            assertFalse(detector.update(wristsAt(241, scale), 1_000))
            assertFalse(detector.update(wristsAt(241, scale), 1_400))
            assertFalse(detector.update(wristsAt(240, scale), 1_450))
            assertFalse(detector.update(wristsAt(240, scale), 1_749))
            assertTrue(detector.update(wristsAt(240, scale), 1_750))
            assertEquals(1_450L, detector.hangStartedAtMs)
        }
    }

    @Test
    fun aGripAtTheDropLineRestartsTheLostGripTimer() {
        assertFalse(bar.update(Poses.deadHang, 1_000))
        assertTrue(bar.update(Poses.deadHang, 1_300))
        // 12 px below the shoulders is one tenth of the torso.
        assertTrue(bar.update(wristsAt(312), 1_400))
        assertTrue(bar.update(wristsAt(312), 1_800))
        assertEquals(1_800L, bar.lastGripAtMs)
        assertTrue(bar.update(null, 4_299))
        assertFalse(bar.update(null, 4_300))
        assertNull(bar.hangStartedAtMs)
    }

    private fun wristsAt(y: Int, scale: Int = 1): Pose {
        val joints = Poses.deadHang.joints + mapOf(
            Joint.LEFT_WRIST to Point(190f, y.toFloat()),
            Joint.RIGHT_WRIST to Point(290f, y.toFloat()),
        )
        return Pose(joints.mapValues { (_, point) -> Point(point.x * scale, point.y * scale) })
    }

    @Test
    fun briefArmRaiseIsNotAHang() {
        feed(Poses.deadHang, 200)
        assertFalse(feed(Poses.standing, 500))
        assertNull(bar.hangStartedAtMs)
    }

    @Test
    fun lettingGoEndsTheHang() {
        feed(Poses.deadHang, 1000)
        assertTrue(feed(Poses.standing, 350))
        assertFalse(feed(Poses.standing, 100))
        assertNull(bar.hangStartedAtMs)
        assertEquals(950L, bar.lastGripAtMs)
    }

    @Test
    fun oneDroppedFrameKeepsTheHang() {
        feed(Poses.deadHang, 1000)
        feed(Poses.standing, 100)
        assertTrue(feed(Poses.deadHang, 1000))
    }

    @Test
    fun hiddenHandsKeepTheHangForAWhile() {
        feed(Poses.deadHang, 1000)
        val handsOut = Poses.pullUpTop.without(Joint.LEFT_WRIST, Joint.RIGHT_WRIST)
        assertTrue(feed(handsOut, 2000))
        assertFalse(feed(handsOut, 1000))
    }

    @Test
    fun losingThePersonEndsTheHang() {
        feed(Poses.deadHang, 1000)
        assertTrue(feed(null, 2000))
        assertFalse(feed(null, 1000))
    }

    @Test
    fun cantTellWithoutShouldersOrScale() {
        assertFalse(feed(Poses.deadHang.without(Joint.LEFT_SHOULDER, Joint.RIGHT_SHOULDER), 1000))
        val noScale = Poses.deadHang.without(Joint.LEFT_HIP, Joint.RIGHT_HIP, Joint.RIGHT_SHOULDER)
        assertFalse(feed(noScale, 1000))
    }

    @Test
    fun topOfPullUpStaysOnTheBar() {
        feed(Poses.deadHang, 1000)
        assertTrue(feed(Poses.pullUpTop, 3000))
    }

    @Test
    fun oneHandStillCountsAsHanging() {
        feed(Poses.deadHang, 1000)
        val oneHand = Poses.deadHang.joints + (Joint.RIGHT_WRIST to Point(290f, 400f))
        assertTrue(feed(Pose(oneHand), 3000))
    }
}
