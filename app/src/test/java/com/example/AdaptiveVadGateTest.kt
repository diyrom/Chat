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
        assertTrue(gate.isSpeechStart(2.8f))
        gate.beginUtterance(2.8f)
        assertTrue(gate.isSpeechContinue(2.1f))
        assertFalse(gate.isSpeechStart(1.2f))
    }

    @Test
    fun adaptsUpwardInNoisyEnvironmentAndDetectsPauseAboveOld3fCap() {
        val gate = AdaptiveVadGate()
        // Real phone room noise often sits at 3.8f..4.6f (-40..-36 dBFS).
        // Old gate capped keepThreshold() at 3.0f, so pauses NEVER triggered auto-send!
        repeat(40) { gate.updateAmbient(4.2f) }
        assertTrue("start threshold should rise above 4.2f noise", gate.startThreshold() > 5.0f)
        assertFalse(gate.isSpeechStart(4.5f))
        assertTrue(gate.isSpeechStart(7.5f))

        gate.beginUtterance(7.5f)
        repeat(8) { gate.updateDuringSpeech(8.2f) }
        // User pauses -> audio returns to room noise 4.5f
        assertFalse("4.5f room noise must register as silence/pause", gate.isSpeechContinue(4.5f))
        assertTrue("actual speech at 7.2f must continue", gate.isSpeechContinue(7.2f))
    }

    @Test
    fun detectsPauseEvenWhenNoiseFloorWasLowBeforeSpeaking() {
        val gate = AdaptiveVadGate()
        // Phone mic starts quiet then sits at 4.3f hiss while user speaks at 8.5f
        gate.updateAmbient(0.8f)
        assertTrue(gate.isSpeechStart(8.5f))
        gate.beginUtterance(8.5f)
        repeat(10) { gate.updateDuringSpeech(8.5f) }
        // After speaking, steady background noise at 4.3f (above old 3.0f cap!) must count as pause
        assertFalse("background hiss at 4.3f must not keep pause timer stuck", gate.isSpeechContinue(4.3f))
    }

    @Test
    fun detectsPauseWhenRoomNoiseRisesDuringUtterance() {
        val gate = AdaptiveVadGate()
        gate.beginUtterance(6.5f)
        repeat(8) { gate.updateDuringSpeech(6.5f) }
        // Constant 4.0f steady noise appears during pause
        repeat(12) { gate.updateDuringSpeech(4.0f) }
        assertFalse("steady 4.0f background noise must trigger pause", gate.isSpeechContinue(4.0f))
    }

    @Test
    fun rejectsNoiseFillersWhileKeepingRealShortCommands() {
        assertTrue(LiveCallController.isLikelyNoiseHallucination("嗯", 400L))
        assertTrue(LiveCallController.isLikelyNoiseHallucination("啊", 1000L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("这是什么", 600L))
        assertFalse(LiveCallController.isLikelyNoiseHallucination("今天会下雨吗", 900L))
    }
}
