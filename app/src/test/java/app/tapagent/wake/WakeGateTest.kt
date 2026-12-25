package app.tapagent.wake

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeGateTest {
    @Test fun waitsWhilePartialAccumulatesThenCommitsAfterQuiet() {
        val gate = WakeGate("hey ahmet", quietMs = 1200, pauseMs = 1500)
        assertEquals(WakeDirective.NONE, gate.onPartial("hey", 0).directive)
        assertEquals(WakeDirective.WAIT, gate.onPartial("hey ahmet", 200).directive)
        assertEquals(WakeDirective.WAIT, gate.onPartial("hey ahmet youtube", 600).directive)
        assertEquals(WakeDirective.WAIT, gate.tick(1000).directive)
        val d = gate.tick(1801)
        assertEquals(WakeDirective.COMMAND, d.directive)
        assertEquals("youtube", d.command)
    }

    @Test fun wakeOnlyBecomesCaptureAfterPause() {
        val gate = WakeGate("hey ahmet", quietMs = 1200, pauseMs = 1500)
        gate.onPartial("hey ahmet", 100)
        assertEquals(WakeDirective.WAIT, gate.tick(1000).directive)
        val d = gate.tick(1601)
        assertEquals(WakeDirective.CAPTURE, d.directive)
    }

    @Test fun finalResultWithRemainderIsCommandImmediately() {
        val gate = WakeGate("hey ahmet")
        val d = gate.onFinal("hey ahmet youtube'u aç", 50)
        assertEquals(WakeDirective.COMMAND, d.directive)
        assertEquals("youtube'u aç", d.command)
    }

    @Test fun finalResultWithoutPartialStillWakes() {
        val gate = WakeGate("hey ahmet")
        assertEquals(WakeDirective.CAPTURE, gate.onFinal("hey ahmet", 50).directive)
        assertEquals(WakeDirective.NONE, gate.onFinal("iyi geceler", 60).directive)
    }

    @Test fun finalResultUsesPartialRemainderWhenFinalRevisesText() {
        val gate = WakeGate("hey ahmet")
        gate.onPartial("hey ahmet youtube", 100)
        val d = gate.onFinal("hey ahmet", 400)
        assertEquals(WakeDirective.COMMAND, d.directive)
        assertEquals("youtube", d.command)
    }

    @Test fun resetClearsArmedState() {
        val gate = WakeGate("hey ahmet")
        gate.onPartial("hey ahmet youtube", 100)
        gate.reset()
        assertEquals(WakeDirective.NONE, gate.tick(5000).directive)
        assertEquals(WakeDirective.NONE, gate.onFinal("başka bir şey", 6000).directive)
    }
}
