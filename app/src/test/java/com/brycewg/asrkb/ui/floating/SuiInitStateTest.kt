package com.brycewg.asrkb.ui.floating

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuiInitStateTest {
    @Test
    fun initRequiresBothSuccessfulInitAndLiveBinderForSuiAvailability() {
        val failedInit = SuiInitState.afterInit(initOk = false, pingAlive = true)
        val successfulInitWithDeadPostInitPing = SuiInitState.afterInit(initOk = true, pingAlive = false)

        assertTrue(failedInit.initialized)
        assertFalse(failedInit.suiInited)
        assertFalse(failedInit.isAvailable)
        assertFalse(successfulInitWithDeadPostInitPing.initialized)
        assertFalse(successfulInitWithDeadPostInitPing.suiInited)
        assertFalse(successfulInitWithDeadPostInitPing.isAvailable)

        val liveBinderWithoutSui = SuiInitState.afterInit(initOk = false, pingAlive = true)
        assertTrue(liveBinderWithoutSui.initialized)
        assertFalse(liveBinderWithoutSui.isAvailable)
    }

    @Test
    fun binderDeathInvalidatesPreviouslyAvailableState() {
        val available = SuiInitState.afterInit(initOk = true, pingAlive = true)

        val reset = available.afterPing(pingAlive = false)

        assertFalse(reset.initialized)
        assertFalse(reset.suiInited)
        assertFalse(reset.isAvailable)
    }

    @Test
    fun receivedBinderDoesNotReinitializeWhilePingIsLive() {
        assertFalse(SuiInitState.shouldInitializeAfterBinderReceived(pingAlive = true))
        assertTrue(SuiInitState.shouldInitializeAfterBinderReceived(pingAlive = false))
    }
}
