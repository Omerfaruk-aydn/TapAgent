package app.tapagent.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeRecognizerPolicyTest {

    @Test
    fun cihazIciTanimaVarsaCevrimdisiYolSecilir() {
        assertEquals(
            WakeRecognizerMode.ON_DEVICE,
            WakeRecognizerPolicy.choose(onDeviceAvailable = true, systemAvailable = true)
        )
        assertEquals(
            WakeRecognizerMode.ON_DEVICE,
            WakeRecognizerPolicy.choose(onDeviceAvailable = true, systemAvailable = false)
        )
    }

    @Test
    fun cihazIciYoksaSistemTanrimasiSecilir() {
        assertEquals(
            WakeRecognizerMode.SYSTEM,
            WakeRecognizerPolicy.choose(onDeviceAvailable = false, systemAvailable = true)
        )
    }

    @Test
    fun ikiYolDaYoksaSecimYoktur() {
        assertNull(WakeRecognizerPolicy.choose(onDeviceAvailable = false, systemAvailable = false))
    }

    @Test
    fun cihazIciDilHatasindaSistemTanrimasiVarsaYedegeDusulur() {
        assertTrue(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = true,
                systemAvailable = true
            )
        )
    }

    @Test
    fun dilHatasiDegilseVeyaSistemYoksaYedegeDusulmez() {
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = false,
                systemAvailable = true
            )
        )
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = true,
                systemAvailable = false
            )
        )
    }

    @Test
    fun sistemModundaDilHatasindaTekrarYedekAranmaz() {
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.SYSTEM,
                languageError = true,
                systemAvailable = true
            )
        )
    }

    @Test
    fun cihazIciArdisikHatalardaSistemTanrimasinaDusulur() {
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = false,
                systemAvailable = true,
                consecutiveFailures = WakeRecognizerPolicy.ON_DEVICE_FAILURE_LIMIT - 1
            )
        )
        assertTrue(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = false,
                systemAvailable = true,
                consecutiveFailures = WakeRecognizerPolicy.ON_DEVICE_FAILURE_LIMIT
            )
        )
    }

    @Test
    fun sistemTanrimasiYoksaArdisikHatalardaYedegeDusulmez() {
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.ON_DEVICE,
                languageError = false,
                systemAvailable = false,
                consecutiveFailures = 5
            )
        )
    }

    @Test
    fun sistemModundaArdisikHatalardaTekrarYedekAranmaz() {
        assertFalse(
            WakeRecognizerPolicy.shouldFallBackToSystem(
                WakeRecognizerMode.SYSTEM,
                languageError = false,
                systemAvailable = true,
                consecutiveFailures = 5
            )
        )
    }
}
