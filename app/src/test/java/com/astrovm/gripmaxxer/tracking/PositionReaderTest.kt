package com.astrovm.gripmaxxer.tracking

import com.astrovm.gripmaxxer.tracking.Joint.LEFT_ELBOW
import com.astrovm.gripmaxxer.tracking.Joint.LEFT_ANKLE
import com.astrovm.gripmaxxer.tracking.Joint.LEFT_HIP
import com.astrovm.gripmaxxer.tracking.Joint.LEFT_KNEE
import com.astrovm.gripmaxxer.tracking.Joint.LEFT_SHOULDER
import com.astrovm.gripmaxxer.tracking.Joint.LEFT_WRIST
import com.astrovm.gripmaxxer.tracking.Joint.NOSE
import com.astrovm.gripmaxxer.tracking.Joint.RIGHT_ELBOW
import com.astrovm.gripmaxxer.tracking.Joint.RIGHT_HIP
import com.astrovm.gripmaxxer.tracking.Joint.RIGHT_KNEE
import com.astrovm.gripmaxxer.tracking.Joint.RIGHT_SHOULDER
import com.astrovm.gripmaxxer.tracking.Joint.RIGHT_WRIST
import com.astrovm.gripmaxxer.tracking.Position.PEAK
import com.astrovm.gripmaxxer.tracking.Position.REST
import com.astrovm.gripmaxxer.tracking.Poses.without
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionReaderTest {

    @Test
    fun eachExerciseGetsTheRightReader() {
        assertNull(PositionReader.forExercise(Exercise.DEAD_HANG))
        assertNull(PositionReader.forExercise(Exercise.ACTIVE_HANG))
        assertTrue(PositionReader.forExercise(Exercise.PULL_UP) is PullReader)
        assertTrue(PositionReader.forExercise(Exercise.CHIN_UP) is PullReader)
        assertTrue(PositionReader.forExercise(Exercise.HANGING_LEG_RAISE) is LegRaiseReader)
        assertTrue(PositionReader.forExercise(Exercise.PUSH_UP) is PressReader)
        assertTrue(PositionReader.forExercise(Exercise.DIP) is PressReader)
        assertTrue(PositionReader.forExercise(Exercise.SQUAT) is SquatReader)
    }

    @Test
    fun smootherBlendsAndResets() {
        val smoother = Smoother(weight = 0.5f)
        assertEquals(10f, smoother.update(10f))
        assertEquals(15f, smoother.update(20f))
        assertNull(smoother.update(null))
        assertEquals(4f, smoother.update(4f))
    }

    /** Reads [pose] for half a second of frames, so smoothing catches up. Returns the last reading. */
    private fun PullReader.settle(pose: Pose): Position? = (1..10).map { read(pose) }.last()

    /** A reader that has already seen a hang, so it knows where the bar is. */
    private fun hangingReader(pose: Pose = Poses.deadHang) = PullReader().also { assertEquals(REST, it.read(pose)) }

    @Test
    fun pullReadsElbows() {
        assertEquals(PEAK, hangingReader().settle(Poses.pullUpTop))
        assertNull(hangingReader().settle(Poses.pullUpMiddle))
    }

    @Test
    fun pullCountsChinOverHandsEvenWithStraightishArms() {
        val chinOver = Poses.pullUpMiddle.joints + (NOSE to Point(240f, 120f))
        assertEquals(PEAK, hangingReader().read(Pose(chinOver)))
    }

    @Test
    fun peakNeedsAKnownBar() {
        // Never seen hanging: no idea where the bar is, so no peak.
        assertNull(PullReader().settle(Poses.pullUpTop))
        // Can't size the body: can't tell if the hands are still on the bar.
        val noScale = Poses.pullUpTop.without(LEFT_HIP, RIGHT_HIP, LEFT_SHOULDER)
        assertNull(hangingReader().read(noScale))
    }

    @Test
    fun lettingGoIsNotARep() {
        // Hands coming down past the face with bent elbows, still above the shoulders.
        assertNull(hangingReader().settle(Poses.lettingGo))
        // Standing under the bar: head above the hands, but the hands are down.
        assertNull(hangingReader().settle(Poses.standing))
    }

    @Test
    fun lettingGoWithElbowsHiddenIsNotARep() {
        val reader = hangingReader(Poses.deadHang.without(LEFT_ELBOW, RIGHT_ELBOW))
        assertNull(reader.settle(Poses.lettingGo.without(LEFT_ELBOW, RIGHT_ELBOW)))
    }

    @Test
    fun pullFallsBackToHandHeightWithoutElbows() {
        val noElbows = Poses.deadHang.without(LEFT_ELBOW, RIGHT_ELBOW)
        val top = Poses.pullUpTop.without(LEFT_ELBOW, RIGHT_ELBOW, NOSE)
        assertEquals(PEAK, hangingReader(noElbows).settle(top))
        val middle = Poses.pullUpMiddle.without(LEFT_ELBOW, RIGHT_ELBOW)
        assertNull(hangingReader(noElbows).settle(middle))
        val chinOver = Poses.pullUpTop.without(LEFT_ELBOW, RIGHT_ELBOW)
        assertEquals(PEAK, hangingReader(noElbows).read(chinOver))
    }

    @Test
    fun pullCantTellWithoutArms() {
        val bare = Poses.deadHang.without(LEFT_ELBOW, RIGHT_ELBOW, LEFT_WRIST, RIGHT_WRIST)
        assertNull(PullReader().read(bare))
        val noScale = Poses.deadHang.without(LEFT_ELBOW, RIGHT_ELBOW, LEFT_HIP, RIGHT_HIP, LEFT_SHOULDER)
        assertNull(PullReader().read(noScale))
        val noShoulders = Poses.deadHang.without(LEFT_ELBOW, RIGHT_ELBOW, LEFT_SHOULDER, RIGHT_SHOULDER)
        assertNull(PullReader().read(noShoulders))
    }

    @Test
    fun legRaiseReadsKnees() {
        assertEquals(REST, LegRaiseReader().read(Poses.deadHang))
        assertEquals(PEAK, LegRaiseReader().read(Poses.kneesUp))
        val halfway = Poses.deadHang.joints + mapOf(LEFT_KNEE to Point(210f, 470f), RIGHT_KNEE to Point(270f, 470f))
        assertNull(LegRaiseReader().read(Pose(halfway)))
    }

    @Test
    fun legRaiseFallsBackToAnkles() {
        assertEquals(REST, LegRaiseReader().read(Poses.deadHang.without(LEFT_KNEE, RIGHT_KNEE)))
        assertEquals(PEAK, LegRaiseReader().read(Poses.kneesUp.without(LEFT_KNEE, RIGHT_KNEE)))
        val ankles = Poses.deadHang.joints - setOf(LEFT_KNEE, RIGHT_KNEE) +
            mapOf(Joint.LEFT_ANKLE to Point(210f, 520f), Joint.RIGHT_ANKLE to Point(270f, 520f))
        assertNull(LegRaiseReader().read(Pose(ankles)))
        val noLegs = Poses.deadHang.without(LEFT_KNEE, RIGHT_KNEE, Joint.LEFT_ANKLE, Joint.RIGHT_ANKLE)
        assertNull(LegRaiseReader().read(noLegs))
    }

    @Test
    fun legRaiseNeedsHipsAndScale() {
        assertNull(LegRaiseReader().read(Poses.deadHang.without(LEFT_HIP, RIGHT_HIP)))
        val noScale = Poses.deadHang.without(LEFT_SHOULDER, RIGHT_SHOULDER)
        assertNull(LegRaiseReader().read(noScale))
    }

    @Test
    fun losingHipsOrScaleClearsTheLastLegReading() {
        fun losesGeometry(from: Pose): List<Pose> = listOf(
            from.without(LEFT_HIP, RIGHT_HIP), from.without(LEFT_SHOULDER, RIGHT_SHOULDER),
        )
        for (gap in losesGeometry(Poses.deadHang)) {
            val reader = LegRaiseReader()
            assertEquals(REST, reader.read(Poses.deadHang))
            assertNull(reader.read(gap))
            assertEquals(PEAK, reader.read(Poses.kneesUp))
        }
        for (gap in losesGeometry(Poses.deadHang).map { it.without(LEFT_KNEE, RIGHT_KNEE) }) {
            val reader = LegRaiseReader()
            assertEquals(REST, reader.read(Poses.deadHang.without(LEFT_KNEE, RIGHT_KNEE)))
            assertNull(reader.read(gap))
            assertEquals(PEAK, reader.read(Poses.kneesUp.without(LEFT_KNEE, RIGHT_KNEE)))
        }
    }

    @Test
    fun pressReadsElbows() {
        val reader = PositionReader.forExercise(Exercise.PUSH_UP)!!
        assertEquals(REST, reader.read(Poses.armsStraight))
        assertEquals(PEAK, PositionReader.forExercise(Exercise.PUSH_UP)!!.read(Poses.armsBent))
        assertNull(PositionReader.forExercise(Exercise.DIP)!!.read(Poses.armsHalf))
        assertNull(reader.read(Poses.armsStraight.without(LEFT_WRIST, RIGHT_WRIST)))
    }

    @Test
    fun squatReadsDepth() {
        assertEquals(REST, SquatReader().read(Poses.standing))
        assertEquals(PEAK, SquatReader().read(Poses.squatBottom))
    }

    @Test
    fun squatFromTheSideUsesKneeAngle() {
        val bent = Poses.standing.joints + mapOf(LEFT_HIP to Point(150f, 420f), RIGHT_HIP to Point(150f, 420f))
        assertEquals(PEAK, SquatReader().read(Pose(bent)))
        // Feet level with the knees: no shin to compare against, so only the angle decides.
        val kickedOut = Poses.pose(
            LEFT_HIP to (210 to 320), LEFT_KNEE to (210 to 440), Joint.LEFT_ANKLE to (330 to 440),
        )
        assertEquals(PEAK, SquatReader().read(kickedOut))
    }

    @Test
    fun squatWithOnlyThighRatio() {
        // Joints from different sides: no full leg for an angle, but enough for heights.
        val mixed = Poses.pose(
            LEFT_HIP to (210 to 320), RIGHT_KNEE to (270 to 440), Joint.LEFT_ANKLE to (210 to 560),
        )
        assertEquals(REST, SquatReader().read(mixed))
    }

    @Test
    fun squatHalfwayIsNeither() {
        val half = Poses.standing.joints + mapOf(LEFT_HIP to Point(210f, 370f), RIGHT_HIP to Point(270f, 370f))
        assertNull(SquatReader().read(Pose(half)))
        val kneesIn = Poses.standing.joints + mapOf(LEFT_KNEE to Point(240f, 440f), RIGHT_KNEE to Point(240f, 440f))
        assertNull(SquatReader().read(Pose(kneesIn)))
    }

    @Test
    fun barSlackIsAThirdOfATorso() {
        fun topAt(y: Float) = Poses.pullUpTop.copy(joints = Poses.pullUpTop.joints + mapOf(
            LEFT_WRIST to Point(190f, y), RIGHT_WRIST to Point(290f, y),
        ))
        assertEquals(PEAK, hangingReader().settle(topAt(175f)))
        assertNull(hangingReader().settle(topAt(176f)))
    }

    @Test
    fun squatWithAnklesHiddenRecoversWhenTheyReturn() {
        val reader = SquatReader()
        val hidden = Poses.standing.without(Joint.LEFT_ANKLE, Joint.RIGHT_ANKLE)
        assertNull(reader.read(hidden))
        assertNull(reader.read(hidden))
        assertEquals(REST, reader.read(Poses.standing))
    }

    @Test
    fun handsAtShoulderHeightAreStillOnTheBar() {
        val atShoulders = Poses.pullUpTop.copy(joints = Poses.pullUpTop.joints + mapOf(
            LEFT_SHOULDER to Point(200f, 140f), RIGHT_SHOULDER to Point(280f, 140f),
            LEFT_HIP to Point(210f, 260f), RIGHT_HIP to Point(270f, 260f),
        ))
        assertEquals(PEAK, hangingReader().settle(atShoulders))
    }

    @Test
    fun chinAtHandHeightIsNotOverTheBar() {
        val atHands = Poses.pullUpMiddle.copy(joints = Poses.pullUpMiddle.joints + (NOSE to Point(240f, 140f)))
        assertNull(hangingReader().settle(atHands))
    }

    @Test
    fun legRaiseThresholdsExcludeTheirExactBoundaries() {
        fun kneesAt(y: Float) = Poses.deadHang.copy(joints = Poses.deadHang.joints + mapOf(
            LEFT_KNEE to Point(210f, y), RIGHT_KNEE to Point(270f, y),
        ))
        fun anklesAt(y: Float): Pose {
            val noKnees = Poses.deadHang.without(LEFT_KNEE, RIGHT_KNEE)
            return noKnees.copy(joints = noKnees.joints + mapOf(
                Joint.LEFT_ANKLE to Point(210f, y), Joint.RIGHT_ANKLE to Point(270f, y),
            ))
        }
        assertNull(LegRaiseReader().read(kneesAt(438f)))
        assertNull(LegRaiseReader().read(kneesAt(480f)))
        assertNull(LegRaiseReader().read(anklesAt(462f)))
        assertNull(LegRaiseReader().read(anklesAt(540f)))
    }

    @Test
    fun dipAndPushUpUseDifferentPeakAngles() {
        val pose = Poses.pose(
            LEFT_SHOULDER to (200 to 300), LEFT_ELBOW to (200 to 380), LEFT_WRIST to (122 to 397),
        )
        assertNull(requireNotNull(PositionReader.forExercise(Exercise.PUSH_UP)).read(pose))
        assertEquals(PEAK, requireNotNull(PositionReader.forExercise(Exercise.DIP)).read(pose))
    }

    @Test
    fun squatNeedsLegs() {
        assertNull(SquatReader().read(Poses.standing.without(LEFT_KNEE, RIGHT_KNEE)))
    }

    // Positions relative to the elbow. The fractions land on the exact degree after Float rounding.
    private fun armAt(wristY: Float) = Poses.pose(
        LEFT_SHOULDER to (0 to 100), LEFT_ELBOW to (0 to 0), LEFT_WRIST to (100 to wristY),
        LEFT_HIP to (0 to 220),
    )

    @Test
    fun pullAngleThresholdsExcludeTheirExactBoundaries() {
        val atPeak = armAt(-8.748863f)
        assertEquals(95f, atPeak.elbowAngle)
        val reader = hangingReader(atPeak.without(LEFT_ELBOW))
        assertNull(reader.read(atPeak))
        val atRest = armAt(-142.81474f)
        assertEquals(145f, atRest.elbowAngle)
        assertNull(PullReader().read(atRest))
    }

    @Test
    fun pullHandLiftThresholdsExcludeTheirExactBoundaries() {
        fun lift(shoulderY: Int, wristY: Int) = Poses.pose(
            LEFT_SHOULDER to (0 to shoulderY), LEFT_WRIST to (0 to wristY), LEFT_HIP to (0 to shoulderY + 100),
        )
        val reader = hangingReader(lift(100, -35))
        assertNull(reader.read(lift(100, -35).without(LEFT_WRIST)))
        assertNull(reader.read(lift(0, -35)))
        assertNull(PullReader().read(lift(0, -90)))
    }

    @Test
    fun pressThresholdsExcludeTheirExactBoundaries() {
        val pushUp = armAt(-17.632694f)
        val dip = armAt(-26.794912f)
        val rest = armAt(-173.20497f)
        assertEquals(100f, pushUp.elbowAngle)
        assertEquals(105f, dip.elbowAngle)
        assertEquals(150f, rest.elbowAngle)
        assertNull(requireNotNull(PositionReader.forExercise(Exercise.PUSH_UP)).read(pushUp))
        assertNull(requireNotNull(PositionReader.forExercise(Exercise.DIP)).read(dip))
        assertNull(requireNotNull(PositionReader.forExercise(Exercise.PUSH_UP)).read(rest))
    }

    @Test
    fun squatThresholdsExcludeTheirExactBoundaries() {
        fun angle(ankleY: Float) = Poses.pose(
            LEFT_HIP to (0 to -100), LEFT_KNEE to (0 to 0), LEFT_ANKLE to (25 to ankleY),
        )
        val atPeak = angle(9.099254f)
        val atRest = angle(68.68689f)
        assertEquals(110f, atPeak.kneeAngle)
        assertEquals(160f, atRest.kneeAngle)
        assertNull(SquatReader().read(atPeak))
        assertNull(SquatReader().read(atRest))

        fun ratio(thigh: Int, shin: Int) = Poses.pose(
            LEFT_HIP to (0 to -thigh), RIGHT_KNEE to (0 to 0), LEFT_ANKLE to (0 to shin),
        )
        assertNull(SquatReader().read(ratio(45, 100)))
        assertNull(SquatReader().read(ratio(75, 100)))
        assertNull(SquatReader().read(ratio(50, 0)))
    }
}
