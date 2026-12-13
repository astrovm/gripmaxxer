package com.astrovm.gripmaxxer.ui

import androidx.compose.ui.test.onNodeWithText
import io.mockk.every
import io.mockk.spyk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

class IdleTimeoutTest : UiTestBase() {

    private var waitedSeconds = Double.NaN
    private var screenThrew = false

    /**
     * Around the Compose rule, which fails a test whose screen threw, as it must. So the test
     * below can't pass on its own: this rule takes that failure, then checks the wait.
     */
    @get:Rule(order = Int.MIN_VALUE)
    val brokenScreen = TestRule { test, _ ->
        object : Statement() {
            override fun evaluate() {
                try {
                    test.evaluate()
                } catch (e: IllegalStateException) {
                    assertEquals("broken screen", e.message)
                    screenThrew = true
                }
                assertTrue("The broken screen never threw", screenThrew)
                // Without the idle timeout the wait takes Espresso's 60 seconds.
                assertTrue("The wait took $waitedSeconds seconds", waitedSeconds < 20)
            }
        }
    }

    @Test
    fun aScreenThatThrowsStopsTheWaitAtTheIdleTimeout() {
        launch { model -> spyk(model).also { fake -> every { fake.history } throws IllegalStateException("broken screen") } }
        waitForText("History")

        // Short only from here, so a slow start of the app can't run into it.
        idleTimeout.set(seconds = 2)
        val begin = System.nanoTime()
        val failure = assertThrows(Throwable::class.java) { compose.onNodeWithText("History").tap() }
        waitedSeconds = (System.nanoTime() - begin) / 1_000_000_000.0
        // Today the tap only fails as "not idle" and the rule above gets the screen's exception.
        // A tap that fails with it at once is as good.
        if (generateSequence(failure) { it.cause }.any { it is IllegalStateException && it.message == "broken screen" }) screenThrew = true
    }
}
