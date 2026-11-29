package com.astrovm.gripmaxxer.ui

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.astrovm.gripmaxxer.GripApp
import com.astrovm.gripmaxxer.MainActivity
import com.astrovm.gripmaxxer.container
import com.astrovm.gripmaxxer.service.TrackingService
import com.astrovm.gripmaxxer.tracking.Exercise
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
                val decor = activity.window.decorView as ViewGroup
                assertTrue("System bars have edge-to-edge protection", (0 until decor.childCount).any {
                    decor.getChildAt(it).javaClass.name == "androidx.core.view.insets.ProtectionLayout"
                })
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
}
