package com.astrovm.gripmaxxer.ui

import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import com.astrovm.gripmaxxer.data.Accent
import com.astrovm.gripmaxxer.data.GripDatabase
import com.astrovm.gripmaxxer.data.SetEntity
import com.astrovm.gripmaxxer.data.Workout
import com.astrovm.gripmaxxer.data.WorkoutEntity
import com.astrovm.gripmaxxer.tracking.Exercise
import io.mockk.every
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

class HistoryProfileUiTest : UiTestBase() {

    /** A finished workout: pull-ups then a dead hang. */
    private fun finishedWorkout(): Long = runBlocking {
        val database = GripDatabase.create(app)
        try {
            val dao = database.workoutDao()
            val id = dao.insert(WorkoutEntity(startedAtMs = 1_000L, endedAtMs = 126_000L, exercise = Exercise.PULL_UP.name))
            dao.insert(SetEntity(workoutId = id, exercise = Exercise.PULL_UP.name, reps = 8, durationMs = 30_000, completedAtMs = 31_000, tracked = false))
            dao.insert(SetEntity(workoutId = id, exercise = Exercise.PULL_UP.name, reps = 6, durationMs = 25_000, completedAtMs = 58_000, tracked = false))
            dao.insert(SetEntity(workoutId = id, exercise = Exercise.DEAD_HANG.name, reps = 0, durationMs = 61_000, completedAtMs = 122_000, tracked = false))
            id
        } finally {
            database.close()
        }
    }

    private fun openTab(name: String) {
        launch()
        waitForText(name)
        compose.onAllNodesWithText(name).onLast().tap()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onLast() =
        get(fetchSemanticsNodes().size - 1)

    @Test
    fun emptyHistorySaysWhatWillShowUp() {
        openTab("History")
        waitForText("Finished workouts show up here")
    }

    @Test
    fun historyWaitsForTheDatabaseBeforeShowingTheEmptyState() {
        val history = MutableStateFlow<Loadable<List<Workout>>>(Loadable.Loading)
        launch { model -> spyk(model).also { fake -> every { fake.history } returns history } }
        waitForText("History")
        compose.onNodeWithText("History").tap()
        compose.onNodeWithText("Finished workouts show up here").assertDoesNotExist()
        history.value = Loadable.Ready(emptyList())
        waitForText("Finished workouts show up here")
    }

    @Test
    fun historySummarizesEachExercise() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        val startedAt = runBlocking { requireNotNull(container.workouts.workout(id).first()).startedAtMs }
        compose.onNodeWithText(formatDateTime(startedAt)).assertExists()
        compose.onNodeWithText("2:05").assertExists()
        compose.onNodeWithText("Pull-up").assertExists()
        compose.onNodeWithText("Dead hang").assertExists()
        compose.onNodeWithText("1 set, 1:01").assertExists()
        compose.onAllNodesWithText("History", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun detailEditsAndDeletesSets() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("Took 2:05")
        val startedAt = runBlocking { requireNotNull(container.workouts.workout(id).first()).startedAtMs }
        compose.onNodeWithText(formatDateTime(startedAt)).assertExists()
        compose.onNodeWithText("Pull-up").assertExists()
        compose.onNodeWithText("2", useUnmergedTree = true).assertExists()

        compose.onNodeWithText("8 reps").tap()
        compose.onNode(hasSetTextAction() and hasText("30")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("8"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("10")) }
        advance()
        compose.onNodeWithText("Save").tap()
        waitForText("2 sets, 16 reps")

        compose.onNodeWithText("1:01").tap()
        compose.onNodeWithText("Cancel").tap()
        compose.onNodeWithText("1:01").tap()
        compose.onNodeWithText("Delete").tap()
        waitUntil { compose.onAllNodesWithText("Dead hang").fetchSemanticsNodes().isEmpty() }

        // Deleted by mistake: bring it back.
        compose.onNodeWithText("Undo").tap()
        waitForText("1:01")

        compose.onNodeWithContentDescription("Back").tap()
        waitForText("History")
    }

    @Test
    fun detailAddsSetsToAPastWorkout() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("Took", substring = true)

        scrollTo("Add set")
        compose.onNodeWithText("Add set").tap()
        scrollTo("Squat")
        compose.onNodeWithText("Squat").tap()
        waitForText("New Squat set")
        compose.onNode(hasSetTextAction() and hasText("Reps"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("91")) }
        advance()
        compose.onNodeWithText("Cancel").tap()
        scrollTo("Add set")
        compose.onNodeWithText("Add set").tap()
        scrollTo("Squat")
        compose.onNodeWithText("Squat").tap()
        compose.onNode(hasSetTextAction() and hasText("91")).assertDoesNotExist()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        advance()
        compose.onNodeWithText("New Squat set").assertDoesNotExist()
        assertEquals(id, viewModel.openWorkoutId.value)

        // Back closes the picker, not the workout.
        scrollTo("Add set")
        compose.onNodeWithText("Add set").tap()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitForText("Add set")
        compose.onNodeWithText("Squat").assertDoesNotExist()
        assertEquals(id, viewModel.openWorkoutId.value)

        scrollTo("Add set")
        compose.onNodeWithText("Add set").tap()
        scrollTo("Squat")
        compose.onNodeWithText("Squat").tap()
        compose.onNode(hasSetTextAction() and hasText("Reps"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("20")) }
        advance()
        compose.onNodeWithText("Save").tap()
        waitForText("1 set, 20 reps")
        compose.onNodeWithText("New Squat set").assertDoesNotExist()
        scrollTo("Add set")

        // It lands at the end of the workout, not today.
        val workout = runBlocking { container.workouts.workout(id).first() }!!
        assertEquals(workout.endedAtMs, workout.sets.last().completedAtMs)
    }

    @Test
    fun anOpenEditorStaysWithItsSetWhenAnEarlierSetDisappears() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("6 reps")
        compose.onNodeWithText("6 reps").tap()
        compose.onNode(hasSetTextAction() and hasText("6"))
            .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("17")) }
        advance()

        runBlocking {
            val first = requireNotNull(container.workouts.workout(id).first()).sets.first { it.reps == 8 }
            container.workouts.deleteSet(first.id)
        }
        waitForText("1 set, 6 reps")
        compose.onNode(hasSetTextAction() and hasText("17")).assertExists()
    }

    @Test
    fun undoAppliesToTheMostRecentDeletion() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("8 reps")
        for (reps in listOf(8, 6)) {
            compose.onNodeWithText("$reps reps").tap()
            compose.onNodeWithText("Delete").tap()
            waitUntil { compose.onAllNodesWithText("$reps reps").fetchSemanticsNodes().isEmpty() }
            waitForText("Undo")
        }
        compose.onNodeWithText("Undo").tap()
        waitForText("6 reps")
        val saved = runBlocking { requireNotNull(container.workouts.workout(id).first()) }
        assertEquals(listOf(0, 6), saved.sets.map { it.reps }.sorted())
    }

    @Test
    fun deletingAWorkoutAsksFirst() {
        val id = finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("Took", substring = true)

        compose.onNodeWithContentDescription("Delete workout").tap()
        compose.onNodeWithText("Cancel").tap()
        compose.onNodeWithText("Delete this workout?").assertDoesNotExist()
        compose.onNodeWithContentDescription("Delete workout").tap()
        compose.onNodeWithText("Delete this workout?").assertExists()
        compose.onNodeWithText("Delete").tap()
        waitForText("Finished workouts show up here")
        assertEquals(null, runBlocking { container.workouts.workout(id).first() })
    }

    @Test
    fun confirmingDeleteClosesTheDialogWhileTheDeleteIsPending() {
        val id = finishedWorkout()
        val pending = Job()
        launch { model -> spyk(model).also { fake -> every { fake.deleteWorkout(id) } returns pending } }
        try {
            waitForText("History")
            compose.onNodeWithText("History").tap()
            waitForText("2 sets, 14 reps")
            compose.onNodeWithText("2 sets, 14 reps").tap()
            waitForText("Took 2:05")
            compose.onNodeWithContentDescription("Delete workout").tap()
            compose.onNodeWithText("Delete").tap()
            compose.onNodeWithText("Delete this workout?").assertDoesNotExist()
            compose.onNodeWithText("Took 2:05").assertExists()
            verify(exactly = 1) { viewModel.deleteWorkout(id) }
        } finally {
            pending.cancel()
        }
    }

    @Test
    fun systemBackLeavesTheDetail() {
        finishedWorkout()
        openTab("History")
        waitForText("2 sets, 14 reps")
        compose.onNodeWithText("2 sets, 14 reps").tap()
        waitForText("Took", substring = true)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitUntil { viewModel.openWorkoutId.value == null }
        waitForText("History")
    }

    @Test
    fun profileShowsPersonalBests() {
        finishedWorkout()
        openTab("Profile")
        waitForText("Personal bests")
        compose.onNodeWithText("Pull-up").assertExists()
        compose.onNodeWithText("2 sets, 14 reps total").assertExists()
        compose.onNodeWithText("8 reps").assertExists()
        compose.onNodeWithText("1 set, 1:01 total").assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h420dp-xxhdpi")
    fun aNewPersonalBestDoesNotMoveTheRowBeingRead() {
        val id = runBlocking {
            val database = GripDatabase.create(app)
            try {
                val dao = database.workoutDao()
                val workoutId = dao.insert(WorkoutEntity(startedAtMs = 1, endedAtMs = 61_000, exercise = Exercise.PULL_UP.name))
                Exercise.entries.filter { it != Exercise.DEAD_HANG }.forEach { exercise ->
                    dao.insert(SetEntity(workoutId = workoutId, exercise = exercise.name, reps = 5, durationMs = 30_000, completedAtMs = 30_000, tracked = false))
                }
                workoutId
            } finally {
                database.close()
            }
        }
        openTab("Profile")
        waitForText("Personal bests")
        compose.onNode(hasScrollAction()).performScrollToIndex(4)
        val row = compose.onNodeWithText("Chin-up")
        val top = row.fetchSemanticsNode().positionInRoot.y

        runBlocking { container.workouts.addSet(id, Exercise.DEAD_HANG, reps = 0, durationMs = 45_000) }
        waitUntil { viewModel.stats.value.any { it.exercise == Exercise.DEAD_HANG } }
        advance()
        assertEquals(top, row.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    @Config(qualifiers = "w411dp-h420dp-xxhdpi")
    fun aNewWorkoutDoesNotMoveTheHistoryCardBeingRead() {
        fun workout(hour: Int): Workout {
            val start = 1_000L + hour * 3_600_000
            return Workout(hour.toLong(), start, start + 60_000, Exercise.PULL_UP, emptyList())
        }
        val initial = (8 downTo 1).map(::workout)
        val history = MutableStateFlow<Loadable<List<Workout>>>(Loadable.Ready(initial))
        launch { model -> spyk(model).also { fake -> every { fake.history } returns history } }
        waitForText("History")
        compose.onNodeWithText("History").tap()
        val latest = formatDateTime(initial.first().startedAtMs)
        waitForText(latest)
        compose.onNode(hasScrollAction()).performScrollToIndex(4)
        val card = compose.onNodeWithText(formatDateTime(initial[3].startedAtMs))
        val top = card.fetchSemanticsNode().positionInRoot.y

        history.value = Loadable.Ready(listOf(workout(9)) + initial)
        advance()
        assertEquals(top, card.fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test
    fun profileTogglesSettings() {
        openTab("Profile")
        waitForText("Beep on each rep")
        compose.onAllNodesWithText("Profile", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText("While you train").assertExists()
        compose.onNodeWithText("Beep on each rep").tap()
        compose.onNodeWithText("Read out hold time").tap()
        compose.onNodeWithText("Play and pause media").tap()
        compose.onNodeWithText("Floating timer").tap()
        waitUntil {
            val settings = runBlocking { container.settings.settings.first() }
            !settings.repSound && !settings.voiceCues && !settings.mediaControl && !settings.overlay
        }
    }

    @Test
    fun profileAsksForMissingAccess(): Unit = runBlocking {
        access = Access(camera = true)
        container.settings.setMediaControl(false)
        container.settings.setOverlay(false)
        openTab("Profile")
        waitForText("Play and pause media")
        compose.onNodeWithText("Plays while you're in a set, pauses when you stop").assertExists()
        // Without access they show as off, even when the setting is on.
        compose.onNode(hasText("Play and pause media") and isToggleable()).assertIsOff()

        compose.onNodeWithText("Play and pause media").tap()
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, lastStartedIntent()!!.action)
        compose.onNodeWithText("Floating timer").tap()
        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, lastStartedIntent()!!.action)
        waitUntil {
            val settings = runBlocking { container.settings.settings.first() }
            settings.mediaControl && settings.overlay
        }
        compose.onNode(hasText("Floating timer") and isToggleable()).assertIsOff()
    }

    @Test
    fun accentColorChanges() {
        openTab("Profile")
        scrollTo("Color")
        compose.onNodeWithContentDescription("White").assertIsSelected()
        compose.onNodeWithContentDescription("Green").tap()
        waitUntil { runBlocking { container.settings.settings.first().accent } == Accent.GREEN }
        // The saved setting reaches the screen a moment later.
        waitUntil {
            compose.onAllNodes(hasContentDescription("Green") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun versionLinksToTheSource() {
        openTab("Profile")
        scrollTo("Gripmaxxer", substring = true)
        compose.onNodeWithText("Gripmaxxer", substring = true).tap()
        assertEquals(listOf("https://github.com/astrovm/gripmaxxer"), openedLinks)
    }
}
