package com.astrovm.gripmaxxer.ui

import androidx.test.espresso.IdlingPolicies
import androidx.test.espresso.IdlingPolicy
import java.util.concurrent.TimeUnit
import org.junit.rules.ExternalResource

/**
 * How long a Compose test waits for the screen to settle before it fails.
 *
 * A screen of the app that throws while it recomposes never settles. Compose's test library
 * keeps the exception and waits until Espresso's idle timeout, 60 seconds by default, and only
 * then fails the test. PIT gives a test 30 seconds more than it normally takes, so a change that
 * broke a screen was reported as "timed out" and not as caught. With this rule the wait ends
 * after [seconds].
 */
class IdleTimeout(private val seconds: Long) : ExternalResource() {
    private var saved: IdlingPolicy? = null

    override fun before() {
        saved = IdlingPolicies.getMasterIdlingPolicy()
        set(seconds)
    }

    /** Another timeout for the rest of the test. */
    fun set(seconds: Long) = IdlingPolicies.setMasterPolicyTimeout(seconds, TimeUnit.SECONDS)

    override fun after() {
        saved?.let { IdlingPolicies.setMasterPolicyTimeout(it.idleTimeout, it.idleTimeoutUnit) }
    }
}
