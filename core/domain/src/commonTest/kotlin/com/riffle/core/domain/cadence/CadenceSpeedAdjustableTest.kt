package com.riffle.core.domain.cadence

import com.riffle.core.domain.autoscroll.AutoScrollSpeed
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CadenceSpeedAdjustableTest {

    private val speed = AutoScrollSpeed.of(250)

    @Test
    fun idleIsNotSpeedAdjustable() {
        assertFalse(CadenceState.Idle.isSpeedAdjustable)
    }

    @Test
    fun runningIsSpeedAdjustable() {
        assertTrue(CadenceState.Running(speed).isSpeedAdjustable)
    }

    @Test
    fun pausedIsSpeedAdjustableSoVolumeKeysMatchThePill() {
        assertTrue(CadenceState.Paused(speed, PauseCause.ManualScroll).isSpeedAdjustable)
    }
}
