package com.astrovm.gripmaxxer.ui

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import com.astrovm.gripmaxxer.camera.CameraFrame
import com.astrovm.gripmaxxer.tracking.Exercise
import com.astrovm.gripmaxxer.tracking.Pose
import com.astrovm.gripmaxxer.tracking.Poses
import io.mockk.every
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.Color

class WorkoutUiTest : UiTestBase() {

    private var now = 0L

    private fun feed(pose: Pose?, ms: Long) {
        val end = now + ms
        while (now < end) {
            container.controller.onFrame(pose, now)
            now += 50
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    /** Sets a field's text without focusing it, so no blinking cursor keeps the UI busy. */
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.type(text: String) {
        performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }
        advance()
    }

    private fun startWorkout(exercise: String, configure: (MainViewModel) -> MainViewModel = { it }) {
        launch(configure)
        waitForText("Start", substring = true)
        compose.onNodeWithText(exercise).tap()
        compose.onNodeWithText("Start $exercise").tap()
        waitForText("Finish")
        waitUntil { container.controller.live.value.tracking }
    }

    @Test
    fun theWorkoutClockShowsElapsedTimeAndSetsKeepTheirOrder() {
        val clock = MutableStateFlow(0L)
        startWorkout("Pull-up") { model -> spyk(model).also { fake -> every { fake.clock } returns clock } }
        val workout = runBlocking { requireNotNull(container.workouts.active.first()) }
        clock.value = workout.startedAtMs + 65_000
        waitForText("1:05")
        compose.onNodeWithText("Sets").assertExists()
        val id = workout.id
        runBlocking {
            container.workouts.addSet(id, Exercise.PULL_UP, reps = 6, durationMs = 0, completedAtMs = 1_000)
            container.workouts.addSet(id, Exercise.PULL_UP, reps = 9, durationMs = 0, completedAtMs = 2_000)
        }
        waitForText("6 reps")
        compose.onAllNodesWithText("Pull-up").assertCountEquals(1)
        compose.onNodeWithText("6 reps").tap()
        field("6").type("17")

        runBlocking {
            val newest = requireNotNull(container.workouts.active.first()).sets.last()
            container.workouts.deleteSet(newest.id)
        }
        waitUntil { compose.onAllNodesWithText("9 reps").fetchSemanticsNodes().isEmpty() }
        field("17").assertExists()
    }

    @Test
    fun picksAnExerciseAndStarts() {
        launch()
        waitForText("On the bar")
        compose.onNodeWithText("On the bar").assertIsDisplayed()
        compose.onNodeWithText("On the floor").assertIsDisplayed()
        compose.onAllNodesWithText("Workout", useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithText("Hold", useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        compose.onAllNodesWithText("Reps", useUnmergedTree = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        // The last exercise still has a half-width card, just like a row with two exercises.
        val paired = compose.onNodeWithText("Push-up").fetchSemanticsNode().boundsInRoot.width
        assertEquals(paired, compose.onNodeWithText("Squat").fetchSemanticsNode().boundsInRoot.width, 1f)
        compose.onNodeWithText("Squat").tap()
        assertTrue(compose.onAllNodes(hasText("Squat") and isSelected()).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("Start Squat").tap()
        waitForText("Finish")
        assertEquals(Exercise.SQUAT, container.controller.live.value.exercise)
        assertTrue(container.previewVisible.value)
        assertTrue(compose.runOnUiThread { hostView.keepScreenOn })
        waitUntil { compose.onAllNodes(hasText("Squat") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Step into frame").assertIsDisplayed()
        feed(Poses.standing, 100)
        waitForText("Start your first rep")
    }

    @Test
    fun asksForTheCameraAndExplainsWhenDenied() {
        access = Access()
        grantCamera = false
        launch()
        waitForText("Start Dead hang")
        compose.onNodeWithText("Gripmaxxer needs the camera to count your reps").assertDoesNotExist()
        compose.onNodeWithText("Start Dead hang").tap()
        waitForText("Gripmaxxer needs the camera to count your reps")
        compose.onNodeWithText("Open app settings").tap()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, lastStartedIntent()!!.action)

        grantCamera = true
        compose.onNodeWithText("Start Dead hang").tap()
        waitForText("Finish")
        assertTrue(viewModel.access.value.camera)
        // Notifications are only asked for once the camera is allowed.
        val camera = android.Manifest.permission.CAMERA
        assertEquals(listOf(camera, camera, android.Manifest.permission.POST_NOTIFICATIONS), permissionRequests)
    }

    @Test
    fun startsWhenTheCameraIsAlreadyAllowed() {
        launch()
        waitForText("Start Dead hang")
        compose.onNodeWithText("Start Dead hang").tap()
        waitForText("Finish")
        assertEquals(listOf(android.Manifest.permission.POST_NOTIFICATIONS), permissionRequests)
    }

    @Test
    fun asksNothingWhenEverythingIsAllowed() {
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        launch()
        waitForText("Start Dead hang")
        compose.onNodeWithText("Start Dead hang").tap()
        waitForText("Finish")
        assertTrue(permissionRequests.isEmpty())
    }

    @Test
    fun pointsToMissingSpecialAccess() {
        access = Access(camera = true)
        launch()
        waitForText("Workout")
        scrollTo("Play and pause your music while you train")
        compose.onAllNodesWithText("Allow")[0].tap()
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, lastStartedIntent()!!.action)
        scrollTo("Show a floating timer over other apps")
        compose.onAllNodesWithText("Allow")[1].tap()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, lastStartedIntent()!!.action)

        // Not wanted: dismissing turns the setting off, so the hint goes away.
        compose.onAllNodesWithContentDescription("Turn off")[1].tap()
        compose.onAllNodesWithContentDescription("Turn off")[0].tap()
        waitUntil { compose.onAllNodesWithText("Allow").fetchSemanticsNodes().isEmpty() }
        val settings = runBlocking { container.settings.settings.first() }
        assertTrue(!settings.mediaControl && !settings.overlay)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun showsWhatTheCameraSees() {
        startWorkout("Dead hang")
        compose.onNodeWithText("Step into frame").assertIsDisplayed()

        feed(Poses.deadHang, 2500)
        waitForText("Holding")
        compose.onNodeWithText("0:02").assertIsDisplayed()

        val cameraColor = 0xFF39A952.toInt()
        val image = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(cameraColor) }
        val partial = Pose(Poses.deadHang.joints - com.astrovm.gripmaxxer.tracking.Joint.LEFT_ELBOW)
        container.preview.value = CameraFrame(partial, now, 480, 640, image)
        advance()
        // A distinctive solid frame makes it possible to verify the actual preview, not only its slot.
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        assertTrue((0 until pixels.height step 8).any { y ->
            (0 until pixels.width step 8).any { x -> pixels[x, y] == Color(cameraColor) }
        })
        container.preview.value = CameraFrame(null, now, 480, 640, image)
        advance()

        feed(Poses.standing, 1000)
        waitForText("Saved 0:02")
    }

    @Test
    fun repSetsShowTheirCount() {
        startWorkout("Pull-up")
        feed(Poses.deadHang, 1000)
        waitForText("In set, 0:00", substring = true)
        feed(Poses.standing, 1000)
        waitForText("Grab the bar to start")
    }

    @Test
    fun showsWhenCountingFromThePocket() {
        startWorkout("Squat")
        container.controller.setInPocket(true)
        waitForText("Counting from your pocket")
        container.controller.setInPocket(false)
        waitForText("Starting camera")
    }

    @Test
    fun cameraErrorsCanBeRetried() {
        startWorkout("Dip")
        container.controller.stopTracking("Camera unavailable")
        waitForText("Camera unavailable")
        compose.onNodeWithText("Try again").tap()
        waitUntil { container.controller.live.value.tracking }
    }

    @Test
    fun reopensTheCameraForAnOpenWorkout() {
        runBlocking { container.workouts.start(Exercise.CHIN_UP) }
        launch()
        waitUntil { container.controller.live.value.tracking }
        assertEquals(Exercise.CHIN_UP, container.controller.live.value.exercise)
    }

    @Test
    fun setsCanBeAddedEditedAndDeleted() {
        startWorkout("Push-up")
        compose.onNodeWithText("Add set").tap()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        field("Reps").type("0")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        field("0").type("12x")
        field("Seconds").type("30")
        compose.onNodeWithText("Save").tap()
        waitForText("12 reps")
        compose.onNodeWithText("0:30").assertIsDisplayed()

        compose.onNodeWithText("12 reps").tap()
        field("12").type("15")
        compose.onNodeWithText("Save").tap()
        waitForText("15 reps")

        // Switching exercise labels sets from the old one.
        compose.onNodeWithText("Squat").tap()
        waitUntil { container.controller.live.value.exercise == Exercise.SQUAT }
        compose.onNode(hasText("15 reps") and hasText("Push-up")).assertExists()

        compose.onNodeWithText("15 reps").tap()
        compose.onNodeWithText("Cancel").tap()
        compose.onNodeWithText("15 reps").tap()
        compose.onNodeWithText("Delete").tap()
        waitUntil { compose.onAllNodesWithText("15 reps").fetchSemanticsNodes().isEmpty() }

        // Deleted by mistake: bring it back.
        waitForText("Set deleted")
        compose.onNodeWithText("Undo").tap()
        waitForText("15 reps")
    }

    @Test
    fun aNewSetStartsEmpty() {
        startWorkout("Dead hang")
        compose.onNodeWithText("Add set").tap()
        field("Seconds").type("45")
        compose.onNodeWithText("Save").tap()
        waitForText("0:45")

        compose.onNodeWithText("Pull-up").tap()
        waitUntil { container.controller.live.value.exercise == Exercise.PULL_UP }
        compose.onNodeWithText("Add set").tap()
        waitForText("New Pull-up set")
        assertTrue(compose.onAllNodes(hasSetTextAction() and hasText("45")).fetchSemanticsNodes().isEmpty())

        // The keyboard's done key saves.
        field("Reps").type("8")
        field("Seconds").performImeAction()
        waitForText("8 reps")
        compose.onNode(hasText("8 reps") and hasText("0:00")).assertDoesNotExist()
        assertEquals(0L, runBlocking { container.workouts.active.first() }!!.sets.last().durationMs)
    }

    @Test
    fun showsRestAndPastResults() {
        runBlocking {
            val workouts = container.workouts
            val id = workouts.start(Exercise.PUSH_UP)
            workouts.addSet(id, Exercise.PUSH_UP, reps = 12, durationMs = 0)
            workouts.addSet(id, Exercise.PUSH_UP, reps = 9, durationMs = 0)
            workouts.finish(id)
        }
        startWorkout("Push-up")
        waitForText("Best 12 reps, last time 12 reps")
        compose.onNodeWithText("Rest", substring = true).assertDoesNotExist()

        compose.onNodeWithText("Add set").tap()
        field("Reps").type("10")
        compose.onNodeWithText("Save").tap()
        waitForText("Rest 0:0", substring = true)
    }

    @Test
    fun holdSetsOnlyAskForTime() {
        startWorkout("Active hang")
        compose.onNodeWithText("Add set").tap()
        assertTrue(compose.onAllNodes(hasText("Reps")).fetchSemanticsNodes().isEmpty())
        field("Seconds").type("0")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        field("0").type("")
        field("Seconds").type("45")
        compose.onNodeWithText("Save").tap()
        waitForText("0:45")
        compose.onNodeWithContentDescription("Counted automatically").assertDoesNotExist()
        compose.onNodeWithText("Add set").tap()
        compose.onNodeWithText("Cancel").tap()
        compose.onNodeWithText("New Active hang set").assertDoesNotExist()
    }

    @Test
    fun changingTabsMarksOnlyTheCurrentTabAsSelected() {
        launch()
        waitForText("Start", substring = true)
        compose.onNode(hasText("Dead hang") and hasText("Hold")).assertExists()
        compose.onNode(hasText("Pull-up") and hasText("Reps")).assertExists()
        compose.onNode(isSelected() and hasText("Workout")).assertIsSelected()
        compose.onNodeWithText("History").tap()
        waitForText("Finished workouts show up here")
        compose.onNode(isSelected() and hasText("History")).assertIsSelected()
        compose.onNodeWithText("Profile").tap()
        waitForText("Beep on each rep")
        compose.onNode(isSelected() and hasText("Profile")).assertIsSelected()
        compose.onNode(isSelected() and hasText("Workout")).assertDoesNotExist()
        compose.onNode(isSelected() and hasText("History")).assertDoesNotExist()
        compose.onNodeWithText("Workout").tap()
        waitForText("Start", substring = true)
    }

    @Test
    fun confirmingDiscardClosesTheDialogWhileTheSaveIsPending() {
        val pending = Job()
        launch { model -> spyk(model).also { fake -> every { fake.finishWorkout() } returns pending } }
        try {
            waitForText("Start Dead hang")
            compose.onNodeWithText("Start Dead hang").tap()
            waitForText("Finish")
            compose.onNodeWithText("Finish").tap()
            compose.onNodeWithText("Discard").tap()
            compose.onNodeWithText("Discard").assertDoesNotExist()
            compose.onNodeWithText("Finish").assertExists()
            verify(exactly = 1) { viewModel.finishWorkout() }
        } finally {
            pending.cancel()
        }
    }

    @Test
    fun emptyWorkoutAsksBeforeDiscarding() {
        startWorkout("Squat")
        compose.onNodeWithText("Finish").tap()
        compose.onNodeWithText("Nothing logged yet. Discard this workout?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").tap()
        compose.onNodeWithText("Nothing logged yet. Discard this workout?").assertDoesNotExist()
        compose.onNodeWithText("Finish").tap()
        container.preview.value = CameraFrame(null, now, 480, 640, null)
        assertTrue(container.preview.value != null)
        compose.onNodeWithText("Discard").tap()
        waitForText("Start Squat")
        assertFalse(compose.runOnUiThread { hostView.keepScreenOn })
        assertFalse(container.previewVisible.value)
        assertNull(container.preview.value)
        assertNull(runBlocking { container.workouts.active.first() })
    }

    @Test
    fun finishedWorkoutGoesToHistory() {
        startWorkout("Dip")
        feed(Poses.armsStraight, 300)
        feed(Poses.armsBent, 400)
        feed(Poses.armsStraight, 400)
        feed(null, 3_100)
        waitForText("1 rep")
        compose.onNodeWithContentDescription("Counted automatically").assertIsDisplayed()
        compose.onNodeWithText("Finish").tap()
        waitForText("Start Dip")
        compose.onNodeWithText("History").tap()
        waitForText("1 set, 1 rep")
    }
}
