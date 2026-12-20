package com.brycewg.asrkb.ui.floating

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuiInitStateTest {
    @Test
    fun initRequiresBothSuccessfulInitAndLiveBinderForSuiAvailability() {
        val failedInit = SuiInitState.afterInit(initOk = false, pingAlive = true)
        val deadBinder = SuiInitState.afterInit(initOk = true, pingAlive = false)

        assertTrue(failedInit.initialized)
        assertFalse(failedInit.suiInited)
        assertFalse(failedInit.isAvailable)
        assertFalse(deadBinder.initialized)
        assertFalse(deadBinder.suiInited)
        assertFalse(deadBinder.isAvailable)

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
}
