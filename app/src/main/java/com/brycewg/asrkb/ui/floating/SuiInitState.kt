package com.brycewg.asrkb.ui.floating

/** Immutable state transitions used while serializing SUI initialization and binder checks. */
internal data class SuiInitState(
    val initialized: Boolean,
    val suiInited: Boolean,
    val binderAlive: Boolean = initialized
) {
    val isAvailable: Boolean get() = initialized && suiInited && binderAlive

    fun afterPing(pingAlive: Boolean): SuiInitState = if (pingAlive) {
        copy(initialized = true, binderAlive = true)
    } else {
        SuiInitState(initialized = false, suiInited = false, binderAlive = false)
    }

    companion object {
        fun afterInit(initOk: Boolean, pingAlive: Boolean): SuiInitState = SuiInitState(
            initialized = pingAlive,
            suiInited = initOk && pingAlive,
            binderAlive = pingAlive
        )

        fun shouldInitializeAfterBinderReceived(pingAlive: Boolean): Boolean = !pingAlive
    }
}
