package com.astrovm.gripmaxxer.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.astrovm.gripmaxxer.GripApp
import com.astrovm.gripmaxxer.MainActivity
import com.astrovm.gripmaxxer.container
import com.astrovm.gripmaxxer.service.TrackingService
import com.astrovm.gripmaxxer.tracking.Exercise
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(application = GripApp::class)
class MainActivityTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @get:Rule
    val idleTimeout = IdleTimeout(seconds = 10)

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun access(scenario: ActivityScenario<MainActivity>): Access {
        var access: Access? = null
        scenario.onActivity { access = ViewModelProvider(it)[MainViewModel::class.java].access.value }
        return access!!
    }

    @Test
    fun readsAccessAndRefreshesOnReturn() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Access(), access(scenario))

            shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
            ShadowSettings.setCanDrawOverlays(true)
            Settings.Secure.putString(
                app.contentResolver,
                "enabled_notification_listeners",
                "${app.packageName}/com.astrovm.gripmaxxer.media.HangNotificationListener",
            )
            scenario.moveToState(Lifecycle.State.STARTED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals(Access(camera = true, notifications = true, overlay = true), access(scenario))
        }
    }

    @Test
    fun workoutStartsAndStopsTheTrackingService() = runBlocking {
        val service = ComponentName(app, TrackingService::class.java)
        app.container.controller.start(Exercise.DIP)
        assertEquals(service, shadowOf(app).nextStartedService?.component)
        app.container.controller.stopTracking()
        assertEquals(service, shadowOf(app).nextStoppedService?.component)
    }

    @Test
    fun theRealActivityRendersTheWorkoutScreenAfterRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun workoutIsVisible() = compose.onAllNodesWithText("On the bar").fetchSemanticsNodes().isNotEmpty()
            compose.waitUntil(5_000L) { workoutIsVisible() }
            scenario.onActivity { activity ->
                activity.savedStateRegistry.registerSavedStateProvider("editor") {
                    Bundle().apply { putString("draft", "Pull-up") }
                }
            }
            scenario.recreate()
            compose.waitUntil(5_000L) { workoutIsVisible() }
            scenario.onActivity { activity ->
                assertEquals("Pull-up", activity.savedStateRegistry.consumeRestoredStateForKey("editor")?.getString("draft"))
            }
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun aHistoryDraftKeepsItsExerciseAndRepsThroughActivityRecreation() {
        val repo = app.container.workouts
        val id = runBlocking {
            val workout = repo.start(Exercise.PULL_UP)
            repo.addSet(workout, Exercise.PULL_UP, 8, 0)
            repo.finish(workout)
            workout
        }
        fun waitForText(text: String) {
            compose.waitUntil(5_000L) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        fun tap(text: String) {
            compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForText("History")
            tap("History")
            waitForText("1 set, 8 reps")
            tap("1 set, 8 reps")
            waitForText("Add set")
            tap("Add set")
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("Squat"))
            tap("Squat")
            waitForText("New Squat set")
            compose.onNode(hasSetTextAction() and hasText("Reps"))
                .performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("17")) }
            compose.onNode(hasSetTextAction() and hasText("17")).assertExists()
            assertEquals(listOf(Exercise.PULL_UP), runBlocking { requireNotNull(repo.workout(id).first()).exercises })

            lateinit var original: MainActivity
            scenario.onActivity { original = it }
            scenario.recreate()
            scenario.onActivity { assertNotSame(original, it) }

            waitForText("New Squat set")
            compose.onNode(hasSetTextAction() and hasText("17")).assertExists()
            tap("Save")
            waitForText("1 set, 17 reps")
            val saved = runBlocking { requireNotNull(repo.workout(id).first()).sets.last() }
            assertEquals(Exercise.SQUAT, saved.exercise)
            assertEquals(17, saved.reps)
        }
    }
}
