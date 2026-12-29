package com.example

import com.example.call.AdaptiveVadGate
import com.example.call.LiveCallController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveVadGateTest {

    @Test
    fun triggersOnQuietNormalSpeechInQuietRoom() {
        val gate = AdaptiveVadGate()
        repeat(6) { gate.updateAmbient(0.7f) }
        // Previously static threshold 4.2f completely missed quiet speech at 2.8-3.6
        assertTrue(gate.isSpeechStart(2.8f))
        assertTrue(gate.isSpeechContinue(2.1f))
        assertFalse(gate.isSpeechStart(1.2f))
    }

    @Test
    fun adaptsUpwardInNoisyEnvironmentWithoutExceedingSafeCap() {
        val gate = AdaptiveVadGate()
        repeat(40) { gate.updateAmbient(2.2f) }
        assertTrue(gate.startThreshold() <= 3.8f)
        assertTrue(gate.startThreshold() > 2.8f)
        assertFalse(gate.isSpeechStart(2.3f))
        assertTrue(gate.isSpeechStart(4.0f))
    }

    @Test
    fun rejectsNoiseFillersWhileKeepingRealShortCommands() {
        assertTrue(LiveCallController.isLikelyNoiseHallucination("嗯", 400L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("啊", 1000L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("这是什么", 600L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("今天会下雨吗", 900L))
    }
}
