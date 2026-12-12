package com.astrovm.gripmaxxer.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.test.espresso.AppNotIdleException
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

    override fun idleSeconds() = 2L

    /**
     * Around the Compose rule, which fails every test whose screen threw, as it must. So the
     * test below can't pass on its own: this rule expects that failure, then checks the wait.
     */
    @get:Rule(order = Int.MIN_VALUE)
    val brokenScreen = TestRule { test, _ ->
        object : Statement() {
            override fun evaluate() {
                val failure = assertThrows(IllegalStateException::class.java) { test.evaluate() }
                assertEquals("broken screen", failure.message)
                // Without the idle timeout rule the wait takes Espresso's 60 seconds.
                assertTrue("The wait took $waitedSeconds seconds", waitedSeconds < 20)
            }
        }
    }

    @Test
    fun aScreenThatThrowsStopsTheWaitAtTheIdleTimeout() {
        launch { model -> spyk(model).also { fake -> every { fake.history } throws IllegalStateException("broken screen") } }
        waitForText("History")

        val begin = System.nanoTime()
        assertThrows(AppNotIdleException::class.java) { compose.onNodeWithText("History").tap() }
        waitedSeconds = (System.nanoTime() - begin) / 1_000_000_000.0
    }
}
