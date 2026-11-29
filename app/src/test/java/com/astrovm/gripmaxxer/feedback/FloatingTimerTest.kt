package com.astrovm.gripmaxxer.feedback

import android.app.Application
import android.content.Context
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowContextImpl

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xhdpi")
class FloatingTimerTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager = context.getSystemService(WindowManager::class.java)
    private val windows: ShadowWindowManagerImpl = Shadow.extract(manager)
    private var movingView: View? = null

    private val log = mutableListOf<String>()
    private val timers = mutableListOf<FloatingTimer>()

    private fun timer() = FloatingTimer(context, onOpen = { log += "open" }, onFinish = { log += "finish" }, onHide = { log += "hide" })
        .also(timers::add)

    @After
    fun hideTimers() {
        timers.forEach(FloatingTimer::hide)
        windows.views.toList().forEach(manager::removeView)
    }

    private fun shownView() = (movingView ?: windows.views.single()) as LinearLayout
    private fun face() = shownView().getChildAt(0) as LinearLayout
    private fun actions() = shownView().getChildAt(1) as LinearLayout
    private fun params() = shownView().layoutParams as WindowManager.LayoutParams

    /** The label and the value, like "Rest" and "1:12". */
    private fun shownText() = (0 until face().childCount).map { (face().getChildAt(it) as TextView).text.toString() }

    private fun action(description: String) =
        (0 until actions().childCount).map { actions().getChildAt(it) as ImageView }.single { it.contentDescription == description }

    @Before
    fun resetPosition() {
        context.getSharedPreferences("floating_timer", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun touch(action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val it = MotionEvent.obtain(now, now, action, x, y, 0)
        try {
            it.setLocation(x, y)
            return face().dispatchTouchEvent(it)
        } finally {
            it.recycle()
        }
    }

    private fun tap() {
        touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        touch(MotionEvent.ACTION_UP, 100f, 100f)
    }

    private fun drag(dx: Float, dy: Float) {
        touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        touch(MotionEvent.ACTION_MOVE, 100f + dx / 2, 100f + dy / 2)
        touch(MotionEvent.ACTION_MOVE, 100f + dx, 100f + dy)
        touch(MotionEvent.ACTION_UP, 100f + dx, 100f + dy)
        // Let it slide to the side.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }

    /** Lays the timer out at [width] pixels, like the window manager would. */
    private fun layOut(width: Int) = shownView().layout(0, 0, width, 200)

    private fun measureAndLayOut(maxWidth: Int = screenWidth) {
        val view = shownView()
        val bounds = context.resources.displayMetrics
        view.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(bounds.heightPixels, View.MeasureSpec.AT_MOST),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    /** Models a window whose size changes only when a test explicitly lays it out. */
    private fun withMovementWindow(test: (List<Pair<Int, Int>>) -> Unit) {
        val positions = mutableListOf<Pair<Int, Int>>()
        val recording = object : WindowManager by manager {
            override fun addView(view: View, params: ViewGroup.LayoutParams) {
                view.layoutParams = params
                movingView = view
            }

            override fun updateViewLayout(view: View, params: ViewGroup.LayoutParams) {
                val position = params as WindowManager.LayoutParams
                positions += position.x to position.y
            }

            override fun removeView(view: View) {
                movingView = null
            }
        }
        val services = Shadow.extract<ShadowContextImpl>(context.baseContext)
        services.setSystemService(Context.WINDOW_SERVICE, recording)
        ShadowSettings.setCanDrawOverlays(true)
        try {
            test(positions)
        } finally {
            timers.forEach(FloatingTimer::hide)
            movingView = null
            services.setSystemService(Context.WINDOW_SERVICE, manager)
        }
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
    private val margin get() = dp(12)
    private val screenWidth get() = context.resources.displayMetrics.widthPixels
    private val screenHeight get() = context.resources.displayMetrics.heightPixels

    private fun dragTo(x: Int, dy: Float = 0f) = drag((x - params().x).toFloat(), dy)

    private fun assertMidpointSnap(expectedWidth: Int): Int {
        val split = screenWidth / 2 - expectedWidth / 2
        dragTo(split)
        assertEquals("The exact midpoint snaps left", margin, params().x)
        dragTo(split + 1)
        val right = screenWidth - expectedWidth - margin
        assertEquals("One pixel past the midpoint snaps right", right, params().x)
        return right
    }

    private fun expectedText(
        value: String,
        sizeSp: Float,
        width: Int,
        bold: Boolean = false,
        singleLine: Boolean = false,
    ) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        if (singleLine) maxLines = 1
        gravity = Gravity.CENTER
        text = value
        measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
    }

    @Test
    fun staysHiddenWithoutPermission() {
        ShadowSettings.setCanDrawOverlays(false)
        val timer = timer()
        timer.show()
        timer.update("Dead hang", "0:10", null)
        assertFalse(timer.isShowing)
        assertTrue(windows.views.isEmpty())
        timer.hide()
    }

    @Test
    fun showsUpdatesAndHides() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        timer.show()
        assertTrue(timer.isShowing)

        timer.update("Dead hang", "0:42", 0xFFFF6FAE.toInt())
        assertEquals(listOf("Dead hang", "0:42"), shownText())
        timer.update("Rest", "0:07", null)
        assertEquals(listOf("Rest", "0:07"), shownText())

        timer.hide()
        timer.hide()
        assertFalse(timer.isShowing)
        assertTrue(windows.views.isEmpty())

        // Comes back after being hidden.
        timer.show()
        assertTrue(timer.isShowing)
        timer.hide()
    }

    @Test
    fun tapShowsActionsThatCloseOnTheirOwn() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        assertFalse(timer.isExpanded)
        tap()
        assertTrue(timer.isExpanded)
        assertEquals(1f, shownView().alpha)
        tap()
        assertFalse(timer.isExpanded)

        tap()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertFalse(timer.isExpanded)
        timer.hide()
    }

    @Test
    fun actionsOpenFinishAndHide() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        tap()
        action("Open Gripmaxxer").performClick()
        assertFalse(timer.isExpanded)
        tap()
        action("Finish workout").performClick()
        tap()
        action("Hide").performClick()
        assertEquals(listOf("open", "finish", "hide"), log)
        assertFalse(timer.isShowing)
        assertTrue(windows.views.isEmpty())
    }

    @Test
    fun hidingClosesTheActions() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        tap()
        timer.hide()
        timer.show()
        assertFalse(timer.isExpanded)
        assertEquals(View.GONE, actions().visibility)
        timer.hide()
    }

    @Test
    fun dragSettlesOnTheNearestSideAndIsRemembered() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        layOut(40)
        drag(screenWidth.toFloat(), 300f)
        val rightX = params().x
        assertEquals(screenWidth - 40 - margin, rightX)
        val y = params().y
        timer.hide()

        val next = timer()
        next.show()
        assertEquals(rightX, params().x)
        assertEquals(y, params().y)

        layOut(40)
        drag(-screenWidth.toFloat(), -10_000f)
        assertEquals(margin, params().x)
        assertEquals(0, params().y)
        next.hide()
    }

    @Test
    fun touchLetGoElsewhereRestoresIt() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        assertEquals(0.7f, shownView().alpha)
        touch(MotionEvent.ACTION_CANCEL, 100f, 100f)
        assertEquals(1f, shownView().alpha)
        assertFalse(timer.isExpanded)
        timer.hide()
    }

    @Test
    fun onTheRightSideTheActionsGrowToTheLeft() = withMovementWindow {
        val timer = timer()
        timer.show()
        shownView().layout(15, 0, 55, 200)
        drag(screenWidth.toFloat(), 0f)
        val x = params().x
        shownView().layout(15, 0, 85, 200)
        assertEquals(x - 30, params().x)

        timer.hide()
        val next = timer()
        next.show()
        val restoredX = params().x
        layOut(70)
        // The first measurement has no old width and must not move the saved position.
        assertEquals(restoredX, params().x)
        next.hide()
    }

    @Test
    fun aMoveAtTheTouchSlopStillOpensTheActions() {
        ShadowSettings.setCanDrawOverlays(true)
        val timer = timer()
        timer.show()
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        assertTrue(touch(MotionEvent.ACTION_DOWN, 100f, 100f))
        assertTrue(touch(MotionEvent.ACTION_MOVE, 100f, 100f + slop))
        assertTrue(touch(MotionEvent.ACTION_UP, 100f, 100f + slop))
        assertTrue(timer.isExpanded)
        timer.hide()
    }

    @Test
    fun theWindowMovesDuringTheDragAndDuringTheSnap() = withMovementWindow { positions ->
        val timer = timer()
        timer.show()
        layOut(40)
        val startY = params().y
        touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        touch(MotionEvent.ACTION_MOVE, 100f + screenWidth, 220f)
        assertEquals((margin + screenWidth) to (startY + 120), positions.single())
        touch(MotionEvent.ACTION_UP, 100f + screenWidth, 220f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals((screenWidth - 40 - margin) to (startY + 120), positions.last())
        val updates = positions.size
        layOut(70)
        assertEquals(updates + 1, positions.size)
        assertEquals((screenWidth - 70 - margin) to (startY + 120), positions.last())
    }

    @Test
    fun theExactMidpointSnapsLeftAndOnePixelMoreSnapsRight() = withMovementWindow {
        val timer = timer()
        timer.show()
        layOut(40)
        drag((screenWidth / 2 - 20 - margin).toFloat(), 0f)
        assertEquals(margin, params().x)
        drag((screenWidth / 2 - 19 - margin).toFloat(), 0f)
        assertEquals(screenWidth - 40 - margin, params().x)
        drag(0f, 10_000f)
        assertEquals(context.resources.displayMetrics.heightPixels - 200, params().y)
        timer.hide()
    }

    @Test
    fun aShortTimerStillSnapsRightAtItsMinimumWidth() = withMovementWindow {
        val timer = timer()
        timer.show()
        timer.update("A", "0", null)
        measureAndLayOut()

        val minWidth = (88 * context.resources.displayMetrics.density).toInt()
        drag((screenWidth / 2 - minWidth / 2 + 1 - params().x).toFloat(), 0f)
        val expectedX = screenWidth - minWidth - margin
        assertEquals(expectedX, params().x)
        timer.hide()
        timer().show()
        assertEquals(expectedX, params().x)
    }

    @Test
    fun theExpandedTimerSnapsUsingTheActionSizesMarginsAndWindowPadding() = withMovementWindow {
        val timer = timer()
        timer.show()
        timer.update("A", "0", null)
        tap()
        measureAndLayOut()

        val face = face()
        val label = face.getChildAt(0)
        val value = face.getChildAt(1)
        val actions = actions()
        val expectedWidth = 3 * (dp(40) + 2 * dp(2)) + 2 * dp(16)
        val right = assertMidpointSnap(expectedWidth)
        assertTrue(label.bottom <= value.top)
        assertTrue(face.bottom <= actions.top)
        assertEquals((shownView().width - face.width) / 2, face.left)
        dragTo(screenWidth, 10_000f)
        val bottom = screenHeight - (dp(6) + face.height + dp(6) + dp(40) + dp(8))
        assertEquals(bottom, params().y)
        timer.hide()
        timer().show()
        assertEquals(right, params().x)
        assertEquals(bottom, params().y)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLabelAndValueTextSizesEachChangeTheMidpointSnap() = withMovementWindow {
        val cases = listOf("Rest between longer sets" to "0", "Rest" to "0:12:34")
        for ((label, value) in cases) {
            val timer = timer()
            timer.show()
            timer.update(label, value, null)
            measureAndLayOut()
            val width = screenWidth - 2 * dp(16)
            val labelWidth = expectedText(label, 12f, width, singleLine = true).measuredWidth
            val valueWidth = expectedText(value, 28f, width, bold = true).measuredWidth
            val widthFromText = maxOf(labelWidth, valueWidth) + 2 * dp(16)
            assertTrue(widthFromText > dp(88))
            val measuredWidth = shownView().width
            // A standalone text layout can round its bounds differently from a child view.
            // Check the text-driven width before using the real window for the exact pixel edge.
            assertEquals("Width for $label / $value", widthFromText.toDouble(), measuredWidth.toDouble(), 2.0)
            val right = assertMidpointSnap(measuredWidth)
            timer.hide()
            val next = timer()
            next.show()
            assertEquals(right, params().x)
            next.hide()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aLongLabelStaysOnOneLineAndBothRowsStayCentered() = withMovementWindow {
        val timer = timer()
        timer.show()
        val label = "Rest between longer sets before starting another set"
        timer.update(label, "0", null)
        measureAndLayOut(dp(100))
        val rows = face()
        val labelView = rows.getChildAt(0) as TextView
        val valueView = rows.getChildAt(1) as TextView
        val innerWidth = dp(100) - 2 * dp(16)
        val labelHeight = expectedText(label, 12f, innerWidth, singleLine = true).measuredHeight
        val valueHeight = expectedText("0", 28f, innerWidth, bold = true).measuredHeight
        assertEquals(Layout.Alignment.ALIGN_CENTER, labelView.layout.alignment)
        assertEquals(Layout.Alignment.ALIGN_CENTER, valueView.layout.alignment)
        assertEquals((rows.width - valueView.width) / 2, valueView.left)
        assertTrue(valueView.typeface.isBold)
        drag(0f, 10_000f)
        assertEquals(screenHeight - dp(6) - labelHeight - valueHeight - dp(8), params().y)
    }

    @Test
    fun theExpandedActionIconsAreInsetAndCentered() = withMovementWindow {
        val timer = timer()
        timer.show()
        timer.update("A", "0", null)
        tap()
        measureAndLayOut()

        assertNotNull(shownView().background)
        val buttons = actions()
        val first = action("Open Gripmaxxer")
        assertNotNull(first.background)
        val icon = requireNotNull(first.drawable)
        val rendered = RectF(icon.bounds)
        first.imageMatrix.mapRect(rendered)
        rendered.offset(first.paddingLeft.toFloat(), first.paddingTop.toFloat())
        assertEquals(RectF(dp(8).toFloat(), dp(8).toFloat(), dp(32).toFloat(), dp(32).toFloat()), rendered)

        // A narrow window clips the action row equally on both sides.
        measureAndLayOut(dp(100))
        val visibleWidth = dp(100) - 2 * dp(16)
        val fullWidth = 3 * (dp(40) + 2 * dp(2))
        assertEquals(visibleWidth, buttons.width)
        assertEquals((visibleWidth - fullWidth) / 2 + dp(2), first.left)
        assertEquals(dp(6), first.top)
    }

    @Test
    fun growthUsesTheOldWidthToChooseWhichEdgeToKeep() = withMovementWindow {
        val timer = timer()
        timer.show()
        shownView().layout(15, 0, 55, 200)
        val x = screenWidth / 2 - 21
        touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        touch(MotionEvent.ACTION_MOVE, 100f + x - margin, 100f)
        assertEquals(x, params().x)

        // The old 40 px timer is on the left. The new width must not move its left edge.
        shownView().layout(15, 0, 85, 200)
        assertEquals(x, params().x)
        touch(MotionEvent.ACTION_CANCEL, 100f, 100f)
        timer.hide()
    }
}
