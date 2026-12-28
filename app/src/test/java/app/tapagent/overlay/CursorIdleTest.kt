package app.tapagent.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CursorIdleTest {
    @Test
    fun baslangictaAciSifirdir() {
        val idle = CursorIdle()
        assertEquals(0f, idle.angle(0L), 1e-4f)
    }

    @Test
    fun yerlesmedenSonraTamGucleSallanir() {
        val idle = CursorIdle()
        // Çeyrek periyotta sin(2π/4)=1, sin(π)=0 → -3.5 derece.
        assertEquals(-3.5f, idle.angle(CursorIdle.PERIOD_MS / 4), 0.02f)
    }

    @Test
    fun aciHerZamanSinirlarIcindeKalir() {
        val idle = CursorIdle()
        var now = 0L
        while (now < 20_000L) {
            val angle = idle.angle(now)
            assertTrue("açı sınırı aştı: $angle", abs(angle) <= 4.3f)
            now += 37L
        }
    }

    @Test
    fun hareketSalinimiSondururVeDuraklatir() {
        val idle = CursorIdle()
        idle.move(1200L, 1000L)
        // Solma 150 ms içinde tamamlanır.
        assertEquals(0f, idle.angle(1350L), 1e-4f)
        assertEquals(0f, idle.angle(1800L), 1e-4f)
        // resumeAt = 1200 + 1000 + 240 = 2440; sonrasında 480 ms içinde yeniden güçlenir.
        val rising = abs(idle.angle(2440L + 240L))
        val full = abs(idle.angle(2440L + 480L + CursorIdle.PERIOD_MS / 4))
        assertTrue("salınım yeniden güçlenmeli", full > rising)
    }

    @Test
    fun artArdaHareketAciyiSicratmazVeDuraklamayiUzatir() {
        val idle = CursorIdle()
        idle.move(1100L, 500L)
        val before = idle.angle(1300L)
        idle.move(1300L, 500L)
        assertEquals(before, idle.angle(1300L), 1e-4f)
        // İlk hareketin resumeAt'ı 1840 idi; ikinci hareket 2040'a uzattı.
        assertEquals(0f, idle.angle(1900L), 1e-4f)
    }

    @Test
    fun resetSonrasiYenidenBaslangicEgrisiUygulanir() {
        val idle = CursorIdle()
        idle.move(5000L, 1000L)
        idle.reset()
        assertEquals(0f, idle.angle(0L), 1e-4f)
        assertEquals(-3.5f, idle.angle(CursorIdle.PERIOD_MS / 4), 0.02f)
    }
}
