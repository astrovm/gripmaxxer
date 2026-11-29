package com.astrovm.gripmaxxer.ui

import android.graphics.Bitmap
import com.astrovm.gripmaxxer.camera.CameraFrame
import com.astrovm.gripmaxxer.data.ExerciseStats
import com.astrovm.gripmaxxer.tracking.Exercise
import com.astrovm.gripmaxxer.tracking.LiveState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorkoutPresentationTest {
    @Test
    fun aLoadingWorkoutAndAReadyEmptyWorkoutHaveNoValue() {
        val loading: Loadable<String?> = Loadable.Loading
        assertNull(loading.loadedValue)
        assertNull(Loadable.Ready<String?>(null).loadedValue)
        assertEquals("open workout", Loadable.Ready("open workout").loadedValue)
    }

    @Test
    fun cameraErrorsAndPocketModeTakePriorityOverAnOldFrame() {
        val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val frame = CameraFrame(null, 100L, 4, 4, image)
        val pocket = LiveState(inPocket = true)
        assertEquals(CameraPanel.ERROR, cameraPanel(pocket.copy(error = "Camera unavailable"), frame))
        assertEquals(CameraPanel.POCKET, cameraPanel(pocket, frame))
        assertEquals(CameraPanel.PREVIEW, cameraPanel(LiveState(), frame))
        assertEquals(CameraPanel.STARTING, cameraPanel(LiveState(), CameraFrame(null, 100L, 4, 4, null)))
        assertEquals(CameraPanel.STARTING, cameraPanel(LiveState(), null))
    }

    @Test
    fun elapsedRestStartsAtTheLastSetAndOnlyExistingNotesAreShown() {
        val exercise = Exercise.DEAD_HANG
        assertNull(elapsedSince(55_000L, null))
        val rest = elapsedSince(55_000L, 35_000L)
        val stats = ExerciseStats(exercise, 3, 0, 0, 60_000L, 100_000L, 0, 38_000L)
        assertEquals(emptyList<WorkoutNote>(), workoutNotes(null, null, exercise))
        assertEquals(listOf(WorkoutNote("Rest 0:20", true)), workoutNotes(rest, null, exercise))
        assertEquals(
            listOf(WorkoutNote("Rest 0:20", true), WorkoutNote("Best 1:00, last time 0:38", false)),
            workoutNotes(rest, stats, exercise),
        )
    }
}
