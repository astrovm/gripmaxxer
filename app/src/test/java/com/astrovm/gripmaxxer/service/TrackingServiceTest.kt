package com.astrovm.gripmaxxer.service

import android.Manifest
import android.app.ActivityOptions
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.ToneGenerator
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.astrovm.gripmaxxer.GripApp
import com.astrovm.gripmaxxer.camera.CameraFrame
import com.astrovm.gripmaxxer.container
import com.astrovm.gripmaxxer.media.HangNotificationListener
import com.astrovm.gripmaxxer.tracking.Exercise
import com.astrovm.gripmaxxer.tracking.Motion
import com.astrovm.gripmaxxer.tracking.PocketMoves
import com.astrovm.gripmaxxer.tracking.Pose
import com.astrovm.gripmaxxer.tracking.Poses
import com.google.android.gms.tasks.Tasks
import com.google.common.util.concurrent.Futures
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose as MlPose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseDetectorOptionsBase
import com.google.mlkit.vision.pose.PoseLandmark
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.ShadowContextImpl
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.shadows.ShadowToneGenerator
import org.robolectric.shadows.ShadowTransportControls
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

@RunWith(RobolectricTestRunner::class)
@Config(application = GripApp::class)
class TrackingServiceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val windowManager = app.getSystemService(WindowManager::class.java)
    private val windows: ShadowWindowManagerImpl = Shadow.extract(windowManager)
    private val detector = mockk<PoseDetector>(relaxed = true)
    private val runningServices = mutableListOf<ServiceController<TrackingService>>()
    private var now = 0L

    @Before
    fun setUp() {
        mockkStatic(PoseDetection::class)
        every { PoseDetection.getClient(any<PoseDetectorOptionsBase>()) } returns detector
        mockkObject(ProcessCameraProvider.Companion)
        every { ProcessCameraProvider.getInstance(any()) } returns Futures.immediateFuture(mockk(relaxed = true))
        // The settings store lives as long as the test JVM, so a test that turns the timer off
        // must not leak that into whichever test runs next.
        runBlocking { app.container.settings.setOverlay(true) }
    }

    @After
    fun tearDown() {
        try {
            runningServices.forEach { it.destroy() }
        } finally {
            // A mutant or a failed assertion must not leave an overlay for the next test.
            windows.views.toList().forEach(windowManager::removeView)
            unmockkAll()
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets background work land, then runs what it posted to the main thread. */
    private fun settle(check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!check() && System.currentTimeMillis() < deadline) {
            idle()
            Thread.sleep(20)
        }
        idle()
        assertTrue("notification: ${notificationText()}, live: ${app.container.controller.live.value}", check())
    }

    private fun startWorkout(exercise: Exercise) = runBlocking { app.container.controller.start(exercise) }

    private fun service(intent: Intent? = null): ServiceController<TrackingService> =
        Robolectric.buildService(TrackingService::class.java, intent).create().also(runningServices::add)

    private fun ServiceController<TrackingService>.destroyService() {
        runningServices.remove(this)
        destroy()
    }

    private fun ServiceController<TrackingService>.feed(pose: Pose?, ms: Long, image: Bitmap? = null) {
        val end = now + ms
        while (now < end) {
            get().onCameraFrame(CameraFrame(pose, now, 480, 640, image))
            now += 50
        }
        idle()
    }

    private fun notificationText(): String? = notifications.allNotifications.lastOrNull()
        ?.extras?.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()

    /** The floating timer's label and value, like "Rest" and "0:03". */
    private fun timerText(): List<String>? {
        val box = windows.views.singleOrNull() as LinearLayout? ?: return null
        val face = box.getChildAt(0) as LinearLayout
        return (0 until face.childCount).map { (face.getChildAt(it) as TextView).text.toString() }
    }

    @Test
    fun withoutCameraPermissionItStopsAndSaysWhy() {
        startWorkout(Exercise.DEAD_HANG)
        val service = service()
        assertEquals("Camera permission is off", app.container.controller.live.value.error)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroyService()
    }

    @Test
    fun countsFramesAndShowsProgress() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.PULL_UP)
        val service = service()
        assertNotNull(app.container.controller.effects)

        service.feed(null, 100)
        settle { notificationText() == "Pull-up: step into frame" }
        service.feed(Poses.deadHang, 1000)
        settle { notificationText() == "Pull-up: 0 reps" }
        service.feed(Poses.standing, 1000)
        settle { notificationText() == "Pull-up: ready" }

        app.container.previewVisible.value = true
        val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        service.feed(Poses.standing, 50, image)
        assertSame(image, app.container.preview.value!!.image)

        service.destroyService()
        assertNull(app.container.controller.effects)
        assertNull(app.container.preview.value)
        assertFalse(app.container.controller.live.value.tracking)
    }

    @Test
    fun holdTimeShowsInTheNotification() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.DEAD_HANG)
        val service = service()
        service.feed(Poses.deadHang, 3000)
        settle { notificationText() == "Dead hang: 0:02" }
        val notification = notifications.allNotifications.last()
        assertEquals(NotificationCompat.CATEGORY_WORKOUT, notification.category)
        assertEquals("0:02", notification.shortCriticalText)
        // The workout clock ticks in the notification on its own.
        assertTrue(notification.extras.getBoolean(NotificationCompat.EXTRA_SHOW_CHRONOMETER))
        assertEquals(runBlocking { app.container.workouts.active.first() }!!.startedAtMs, notification.`when`)

        service.feed(Poses.standing, 1000)
        settle { notificationText() == "Dead hang: saved 0:02" }
        assertNull(notifications.allNotifications.last().shortCriticalText)
        service.destroyService()
    }

    @Test
    fun notificationIsNotTuckedAwayAsSilent() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.SQUAT)
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("tracking", "Old tracking", NotificationManager.IMPORTANCE_LOW))
        val service = service()
        val channel = manager.getNotificationChannel("workout")
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertFalse(channel.canShowBadge())
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        assertNull(manager.getNotificationChannel("tracking"))
        service.destroyService()
    }

    @Test
    fun floatingTimerShowsWhileTheAppIsAway() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        ShadowSettings.setCanDrawOverlays(true)
        startWorkout(Exercise.PUSH_UP)
        val service = service()
        settle { windows.views.isNotEmpty() }
        service.feed(Poses.armsStraight, 300)
        service.feed(Poses.armsBent, 400)
        service.feed(Poses.armsStraight, 400)
        settle { timerText() == listOf("Push-up", "1") }

        runBlocking { app.container.settings.setOverlay(false) }
        settle { windows.views.isEmpty() }
        service.destroyService()
    }

    @Test
    fun floatingTimerActions(): Unit = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        ShadowSettings.setCanDrawOverlays(true)
        app.container.settings.setOverlay(true)
        startWorkout(Exercise.SQUAT)
        val service = service()
        settle { windows.views.isNotEmpty() }
        fun tapAction(description: String) {
            val box = windows.views.single() as LinearLayout
            box.getChildAt(0).let { face ->
                val now = android.os.SystemClock.uptimeMillis()
                listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach { action ->
                    android.view.MotionEvent.obtain(now, now, action, 10f, 10f, 0).also {
                        face.dispatchTouchEvent(it)
                        it.recycle()
                    }
                }
            }
            val actions = box.getChildAt(1) as LinearLayout
            (0 until actions.childCount).map { actions.getChildAt(it) }.single { it.contentDescription == description }.performClick()
        }

        val launchOptions = ActivityOptions.makeBasic()
        mockkStatic(ActivityOptions::class)
        every { ActivityOptions.makeBasic() } returns launchOptions
        tapAction("Open Gripmaxxer")
        assertEquals(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS, launchOptions.pendingIntentBackgroundActivityStartMode)
        assertEquals(
            com.astrovm.gripmaxxer.MainActivity::class.java.name,
            shadowOf(app).nextStartedActivity.component!!.className,
        )

        // Hidden until "Show timer" in the notification brings it back.
        tapAction("Hide")
        assertTrue(windows.views.isEmpty())
        waitMs(2_000)
        assertTrue(windows.views.isEmpty())
        fun showTimer() = notifications.allNotifications.last().actions.orEmpty().singleOrNull { it.title == "Show timer" }
        settle { showTimer() != null }
        service.get().onStartCommand(shadowOf(requireNotNull(showTimer()).actionIntent).savedIntent, 0, 2)
        settle { windows.views.isNotEmpty() }
        settle { showTimer() == null }
        assertNull(showTimer())
        tapAction("Hide")

        val id = app.container.workouts.active.first()!!.id
        app.container.workouts.addSet(id, Exercise.SQUAT, 5, 0)
        service.destroyService()
        startWorkout(Exercise.SQUAT)
        val again = service()
        settle { windows.views.isNotEmpty() }
        tapAction("Finish workout")
        settle { runBlocking { app.container.workouts.active.first() } == null }
        again.destroyService()
    }

    @Test
    fun holdTimerShowsTime() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        ShadowSettings.setCanDrawOverlays(true)
        startWorkout(Exercise.ACTIVE_HANG)
        val service = service()
        service.feed(Poses.deadHang, 2500)
        settle { timerText() == listOf("Active hang", "0:02") }

        // Off the bar: once the hang is saved, the timer counts the rest instead.
        service.feed(Poses.standing, 1000)
        settle { timerText()?.first() == "Rest" }
        runBlocking { app.container.controller.switchExercise(Exercise.DEAD_HANG) }
        settle { timerText()?.first() == "Rest" }
        service.destroyService()
        assertTrue(windows.views.isEmpty())
    }

    @Test
    fun floatingRestTimerMeasuresTimeSinceTheLastSet(): Unit = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        ShadowSettings.setCanDrawOverlays(true)
        startWorkout(Exercise.SQUAT)
        val id = requireNotNull(app.container.workouts.active.first()).id
        val previousSetAt = System.currentTimeMillis() - 60_000L
        app.container.workouts.addSet(id, Exercise.SQUAT, 5, 0, completedAtMs = previousSetAt)
        val service = service()
        settle { timerText()?.let { (label, value) -> label == "Rest" && value.startsWith("1:0") } == true }
        app.container.workouts.addSet(id, Exercise.SQUAT, 5, 0)
        waitMs(1_000)
        settle { timerText()?.let { (label, value) -> label == "Rest" && value.startsWith("0:0") } == true }
        service.destroyService()
    }

    @Test
    fun effectsReachTheirTargets() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val listener = ComponentName(app, HangNotificationListener::class.java)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", listener.flattenToString())
        val player = MediaSession(app, "workout video")
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player.controller)
        val transport = Shadow.extract<ShadowTransportControls>(player.controller.transportControls)
        startWorkout(Exercise.DIP)
        val service = service()
        try {
            val effects = requireNotNull(app.container.controller.effects)
            val speech = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
            speech.onInitListener.onInit(TextToSpeech.SUCCESS)
            effects.beep()
            assertEquals(ToneGenerator.TONE_PROP_BEEP2, ShadowToneGenerator.getPlayedTones().single().type())
            effects.say("10 seconds")
            assertEquals("10 seconds", speech.lastSpokenText)
            effects.playMedia()
            assertEquals(PlaybackState.ACTION_PLAY, transport.lastPerformedAction)
            effects.pauseMedia()
            assertEquals(PlaybackState.ACTION_PAUSE, transport.lastPerformedAction)
            service.destroyService()
            assertTrue(speech.isShutdown)
        } finally {
            player.release()
        }
    }

    @Test
    fun cameraFailureStopsTracking() {
        every { ProcessCameraProvider.getInstance(any()) } returns
            Futures.immediateFailedFuture(IllegalStateException("busy"))
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.SQUAT)
        val service = service()
        idle()
        assertEquals("Camera unavailable", app.container.controller.live.value.error)
        service.destroyService()
    }

    @Test
    fun cameraFramesReachTheWorkoutAndImagesAreOnlyCopiedForVisiblePreview() {
        val analyzer = slot<ImageAnalysis.Analyzer>()
        val executor = slot<Executor>()
        val analysis = mockk<ImageAnalysis>()
        every { analysis.setAnalyzer(capture(executor), capture(analyzer)) } answers {}
        mockkConstructor(ImageAnalysis.Builder::class)
        every { anyConstructed<ImageAnalysis.Builder>().build() } returns analysis

        mockkStatic(InputImage::class)
        every { InputImage.fromMediaImage(any(), any()) } returns mockk()
        val nose = mockk<PoseLandmark> {
            every { inFrameLikelihood } returns 0.9f
            every { position } returns PointF(200f, 100f)
        }
        val person = mockk<MlPose> {
            every { getPoseLandmark(any()) } answers { nose.takeIf { firstArg<Int>() == PoseLandmark.NOSE } }
        }
        every { detector.process(any<InputImage>()) } returns Tasks.forResult(person)
        val previewImage = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        fun frame() = mockk<ImageProxy>(relaxed = true) {
            every { image } returns mockk()
            every { imageInfo.rotationDegrees } returns 0
            every { toBitmap() } returns previewImage
        }

        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.SQUAT)
        val service = service()
        idle()

        val hidden = frame()
        analyzer.captured.analyze(hidden)
        settle { app.container.controller.live.value.personVisible }
        verify(exactly = 0) { hidden.toBitmap() }
        assertNull(app.container.preview.value)

        app.container.previewVisible.value = true
        analyzer.captured.analyze(frame())
        settle { app.container.preview.value?.image === previewImage }
        service.destroyService()
        verify(exactly = 1) { detector.close() }
        assertThrows(RejectedExecutionException::class.java) { executor.captured.execute {} }
    }

    @Test
    fun stoppingTheServiceClosesTheLifecycleAndUnregistersTheScreenReceiver() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.SQUAT)
        val service = service()
        fun listensForScreenOff() = shadowOf(app).registeredReceivers.any { it.intentFilter.hasAction(Intent.ACTION_SCREEN_OFF) }
        assertTrue(listensForScreenOff())
        assertEquals(Service.START_NOT_STICKY, service.get().onStartCommand(null, 0, 1))
        idle()
        assertEquals(Lifecycle.State.STARTED, service.get().lifecycle.currentState)

        service.destroyService()
        idle()
        assertEquals(Lifecycle.State.DESTROYED, service.get().lifecycle.currentState)
        assertFalse(listensForScreenOff())
    }

    @Test
    fun stoppingInPocketDoesNotSwitchTheCameraModeAgain() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        val accelerometer = SensorBuilder.newBuilder().setType(Sensor.TYPE_ACCELEROMETER).build()
        val motion = slot<SensorEventListener>()
        val manager = mockk<SensorManager>(relaxed = true) {
            every { getDefaultSensor(Sensor.TYPE_ACCELEROMETER) } returns accelerometer
            every { getDefaultSensor(Sensor.TYPE_PROXIMITY) } returns null
            every { registerListener(capture(motion), accelerometer, SensorManager.SENSOR_DELAY_GAME) } returns true
        }
        startWorkout(Exercise.DEAD_HANG)
        val context = Shadow.extract<ShadowContextImpl>(app.baseContext)
        context.setSystemService(Context.SENSOR_SERVICE, manager)
        try {
            val service = service()
            idle()
            val listener = motion.captured
            service.destroyService()
            idle()

            // Stopping the workout emits a new mode. The service is closing, so it must only
            // release the listener it holds, not run the camera-mode transition as well.
            verify(exactly = 1) { manager.unregisterListener(listener) }
        } finally {
            context.setSystemService(Context.SENSOR_SERVICE, sensors)
        }
    }

    @Test
    fun finishFromTheNotification(): Unit = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.SQUAT)
        val id = app.container.workouts.active.first()!!.id
        app.container.workouts.addSet(id, Exercise.SQUAT, 5, 0)
        val finish = Intent(app, TrackingService::class.java).setAction("com.astrovm.gripmaxxer.FINISH")
        val service = service(finish).startCommand(0, 1)
        settle { runBlocking { app.container.workouts.active.first() } == null }
        service.destroyService()
    }

    private val sensors = app.getSystemService(SensorManager::class.java)

    private fun addSensor(type: Int): Sensor = SensorBuilder.newBuilder().setType(type).setMaximumRange(5f).build().also {
        shadowOf(sensors).addSensor(it)
    }

    private fun cover(sensor: Sensor, distance: Float) {
        shadowOf(sensors).sendSensorEventToListeners(
            SensorEventBuilder.newBuilder(sensor, floatArrayOf(distance)).build(),
            sensor,
        )
    }

    private fun waitMs(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    @Test
    fun countsFromThePocketWhileTheProximitySensorIsCovered() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val proximity = addSensor(Sensor.TYPE_PROXIMITY)
        val accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER)
        startWorkout(Exercise.SQUAT)
        val service = service()
        val controller = app.container.controller

        val preview = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        service.feed(Poses.standing, 50, preview)
        assertSame(preview, app.container.preview.value?.image)

        // A hand passing over the sensor doesn't count.
        cover(proximity, 0f)
        waitMs(500)
        cover(proximity, 5f)
        waitMs(2_000)
        assertFalse(controller.live.value.inPocket)

        cover(proximity, 0f)
        waitMs(1_500)
        assertTrue(controller.live.value.inPocket)
        assertTrue(shadowOf(sensors).hasListener(shadowOf(sensors).listeners.last(), accelerometer))
        assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
        assertNull(app.container.preview.value)
        verify(exactly = 1) { detector.close() }
        shadowOf(sensors).listeners.forEach { it.onAccuracyChanged(accelerometer, SensorManager.SENSOR_STATUS_ACCURACY_HIGH) }

        shadowOf(sensors).sendSensorEventToListeners(
            SensorEventBuilder.newBuilder(accelerometer, floatArrayOf(0f, 9.8f, 0f)).build(),
            accelerometer,
        )
        val moves = PocketMoves(System.currentTimeMillis()) { motion, ms -> service.get().onMotion(motion, ms) }
        moves.still(2_000)
        repeat(2) {
            moves.lean(85f, 800)
            moves.lean(5f, 800)
        }
        idle()
        settle { notificationText() == "Squat: 2 reps" }

        cover(proximity, 5f)
        waitMs(500)
        assertFalse(controller.live.value.inPocket)
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
        // The camera takes over, and the set from the pocket is saved.
        settle { notificationText() == "Squat: step into frame" }
        settle { runBlocking { app.container.workouts.active.first() }!!.sets.singleOrNull()?.reps == 2 }

        // Back in the pocket when the workout ends.
        cover(proximity, 0f)
        waitMs(1_500)
        service.destroyService()
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
        assertTrue(shadowOf(sensors).listeners.isEmpty())
    }

    @Test
    fun bufferedAccelerometerEventsSaveTheSetAtTheSampleTime() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER)
        startWorkout(Exercise.SQUAT)
        val wallNow = System.currentTimeMillis()
        val service = ServiceController.of(TrackingService { wallNow }, null).create().also(runningServices::add)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        waitMs(15_000)
        val controller = app.container.controller
        assertTrue(controller.live.value.inPocket)

        // Replay a short queue of readings that arrived late. Sensor events use boot time,
        // but the workout history records the wall-clock time of the sample that closed the set.
        val firstWallMs = wallNow - 12_000L
        val firstBootNs = SystemClock.elapsedRealtimeNanos() - 12_000_000_000L
        var finishedSampleMs: Long? = null
        val moves = PocketMoves(firstWallMs) { motion, sampleMs ->
            val event = SensorEventBuilder.newBuilder(accelerometer, floatArrayOf(motion.x, motion.y, motion.z))
                .setTimestamp(firstBootNs + (sampleMs - firstWallMs) * 1_000_000L)
                .build()
            shadowOf(sensors).sendSensorEventToListeners(event, accelerometer)
            if (finishedSampleMs == null && controller.live.value.lastSet != null) {
                finishedSampleMs = sampleMs
            }
        }
        moves.still(2_000)
        repeat(2) {
            moves.lean(85f, 800)
            moves.lean(5f, 800)
        }
        assertEquals(2, controller.live.value.reps)
        moves.still(6_000)
        val expectedAt = requireNotNull(finishedSampleMs)
        assertEquals(expectedAt, requireNotNull(controller.live.value.lastSet).endedAtMs)
        settle { runBlocking { app.container.workouts.active.first() }?.sets?.singleOrNull()?.completedAtMs == expectedAt }
        service.destroyService()
    }

    @Test
    fun repeatedProximityReadingsDoNotPostponeTheModeSwitch() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val proximity = addSensor(Sensor.TYPE_PROXIMITY)
        addSensor(Sensor.TYPE_ACCELEROMETER)
        startWorkout(Exercise.SQUAT)
        val service = service()
        val controller = app.container.controller

        repeat(15) {
            cover(proximity, 0f)
            waitMs(100)
        }
        assertTrue(controller.live.value.inPocket)
        repeat(5) {
            cover(proximity, 5f)
            waitMs(100)
        }
        assertFalse(controller.live.value.inPocket)
        service.destroyService()
    }

    @Test
    fun screenOffCountsMotionEvenWhenProximityStaysFar() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        val proximity = addSensor(Sensor.TYPE_PROXIMITY)
        val accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER)
        startWorkout(Exercise.SQUAT)
        val service = service()
        val controller = app.container.controller
        cover(proximity, 5f)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idle()
        assertTrue(controller.live.value.inPocket)
        assertTrue(ShadowPowerManager.getLatestWakeLock().isHeld)
        assertNull(app.container.preview.value)
        assertTrue(shadowOf(sensors).hasListener(shadowOf(sensors).listeners.last(), accelerometer))

        // A late proximity event must not turn the camera back on while locked.
        cover(proximity, 0f)
        cover(proximity, 5f)
        waitMs(2_000)
        assertTrue(controller.live.value.inPocket)
        val moves = PocketMoves(System.currentTimeMillis()) { motion, ms -> service.get().onMotion(motion, ms) }
        moves.still(2_000)
        repeat(2) {
            moves.lean(85f, 800)
            moves.lean(5f, 800)
        }
        idle()
        assertEquals(2, controller.live.value.reps)

        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        waitMs(500)
        assertFalse(controller.live.value.inPocket)
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
        service.destroyService()
    }

    @Test
    fun serviceStartingWithScreenOffUsesMotionAndUnlockKeepsCoveredPocket() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        val proximity = addSensor(Sensor.TYPE_PROXIMITY)
        addSensor(Sensor.TYPE_ACCELEROMETER)
        startWorkout(Exercise.SQUAT)
        val service = service()
        idle()
        assertTrue(app.container.controller.live.value.inPocket)
        cover(proximity, 0f)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        waitMs(1_500)
        assertTrue(app.container.controller.live.value.inPocket)
        service.destroyService()
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test
    fun withoutMotionSensorsThePocketStaysQuiet() {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        startWorkout(Exercise.DIP)
        val service = service()
        app.container.controller.setInPocket(true)
        idle()
        service.get().onMotion(Motion(0f, 9.8f, 0f), 0)
        app.container.controller.setInPocket(false)
        idle()
        service.destroyService()
    }

    @Test
    fun opensFromTheBackgroundWithTheRightPermission() {
        assertEquals(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS, TrackingService.backgroundStartMode(36))
        @Suppress("DEPRECATION")
        assertEquals(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED, TrackingService.backgroundStartMode(34))
        assertNull(TrackingService.backgroundStartMode(33))
    }

    @Test
    fun startAndStopHelpers() {
        TrackingService.start(app)
        assertEquals(
            TrackingService::class.java.name,
            shadowOf(app).nextStartedService.component!!.className,
        )
        TrackingService.stop(app)
        assertEquals(
            TrackingService::class.java.name,
            shadowOf(app).nextStoppedService.component!!.className,
        )
    }
}
