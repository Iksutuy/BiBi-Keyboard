package com.brycewg.asrkb.ui.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StableForegroundTimerPolicyTest {
    @Test
    fun acceptedDuplicateStartRearmsTimerForNewLifecycleGeneration() {
        val previousTimerGeneration = 12L
        val transition = StableForegroundTimerPolicy.afterAcceptedStart(
            currentGeneration = previousTimerGeneration,
            foregroundEstablished = true
        )

        assertEquals(13L, transition.generation)
        assertTrue(transition.rearmStableTimer)
        assertFalse(
            StableForegroundTimerPolicy.shouldResetAttempts(
                timerGeneration = previousTimerGeneration,
                currentGeneration = transition.generation,
                keepAliveStarted = true,
                userStopped = false,
                startRejected = false
            )
        )
        assertTrue(
            StableForegroundTimerPolicy.shouldResetAttempts(
                timerGeneration = transition.generation,
                currentGeneration = transition.generation,
                keepAliveStarted = true,
                userStopped = false,
                startRejected = false
            )
        )
    }
}
