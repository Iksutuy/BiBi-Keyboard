package com.brycewg.asrkb.ui.floating

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryLaunchGateTest {
    @Test
    fun ownerGenerationReplacementCannotInterleaveBetweenCheckAndLaunch() {
        val lock = Any()
        val gate = OwnerGuardedStart(lock)
        var currentGeneration = 1L
        val launchEntered = CountDownLatch(1)
        val releaseLaunch = CountDownLatch(1)
        val replacementAttempting = CountDownLatch(1)
        val replacementFinished = CountDownLatch(1)
        val launched = AtomicBoolean(false)
        val result = AtomicReference<String?>()
        val launchFailure = AtomicReference<Throwable?>()

        val launchThread = Thread {
            try {
                result.set(
                    gate.startIfOwner(
                        isOwner = { currentGeneration == 1L },
                        start = {
                            launched.set(true)
                            launchEntered.countDown()
                            check(releaseLaunch.await(2, TimeUnit.SECONDS))
                            "started"
                        }
                    )
                )
            } catch (failure: Throwable) {
                launchFailure.set(failure)
            }
        }
        val replacementThread = Thread {
            replacementAttempting.countDown()
            synchronized(lock) { currentGeneration = 2L }
            replacementFinished.countDown()
        }

        launchThread.start()
        try {
            assertTrue(launchEntered.await(2, TimeUnit.SECONDS))
            replacementThread.start()
            assertTrue(replacementAttempting.await(2, TimeUnit.SECONDS))
            // The launch action holds the same gate lock, so replacement cannot win midway.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (replacementThread.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                Thread.yield()
            }
            assertEquals(Thread.State.BLOCKED, replacementThread.state)
            assertEquals(1L, replacementFinished.count)
        } finally {
            releaseLaunch.countDown()
        }

        launchThread.join(2_000)
        replacementThread.join(2_000)
        assertFalse(launchThread.isAlive)
        assertFalse(replacementThread.isAlive)
        assertNull(launchFailure.get())
        assertTrue(launched.get())
        assertEquals("started", result.get())
        assertEquals(2L, currentGeneration)

        val staleActionRan = AtomicBoolean(false)
        val staleLaunch = gate.startIfOwner(
            isOwner = { currentGeneration == 1L },
            start = {
                staleActionRan.set(true)
                "must-not-start"
            }
        )
        assertNull(staleLaunch)
        assertFalse(staleActionRan.get())
    }
}
