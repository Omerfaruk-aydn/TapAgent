package app.tapagent.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningSoundMuterTest {

    private class FakeControl(
        var stream: Int = 5,
        var volume: Int = 8,
        var muted: Boolean = false,
        var muteWorks: Boolean = true
    ) : ListeningSoundMuter.StreamControl {
        val muteCalls = mutableListOf<Pair<Int, Boolean>>()

        override fun beepStream(): Int = stream
        override fun volume(stream: Int): Int = volume
        override fun isMuted(stream: Int): Boolean = muted
        override fun setMuted(stream: Int, muted: Boolean): Boolean {
            muteCalls += stream to muted
            if (!muteWorks) return false
            this.muted = muted
            return true
        }
    }

    @Test
    fun muteBipAkisiniBirKezSusturur() {
        val control = FakeControl()
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.mute()
        assertEquals(listOf(5 to true), control.muteCalls)
        assertTrue(control.muted)
        assertTrue(muter.isMuting)
    }

    @Test
    fun restoreAkisiGeriAcarVeIkinciCagriBirSeyYapmaz() {
        val control = FakeControl()
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        muter.restore()
        assertEquals(listOf(5 to true, 5 to false), control.muteCalls)
        assertFalse(control.muted)
        assertFalse(muter.isMuting)
    }

    @Test
    fun zatenSusturulmusAkimdaDokunulmaz() {
        val control = FakeControl(muted = true)
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        assertTrue(control.muteCalls.isEmpty())
        assertTrue(control.muted) // kullanıcının kendi susturması açılmadı
        assertFalse(muter.isMuting)
    }

    @Test
    fun sesiSifirOlanAkimdaDokunulmaz() {
        val control = FakeControl(volume = 0)
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        assertTrue(control.muteCalls.isEmpty())
        assertEquals(0, control.volume)
    }

    @Test
    fun akisCozulemezseHicbirSeyYapilmaz() {
        val control = FakeControl(stream = 0)
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        assertTrue(control.muteCalls.isEmpty())
    }

    @Test
    fun susturmaBasarisizsaRestoreAcmaCagrisiYapmazSonrakiMuteTekrarDener() {
        val control = FakeControl(muteWorks = false)
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        assertEquals(listOf(5 to true), control.muteCalls)
        assertFalse(muter.isMuting)
        control.muteWorks = true
        muter.mute()
        assertEquals(listOf(5 to true, 5 to true), control.muteCalls)
        assertTrue(control.muted)
        assertTrue(muter.isMuting)
    }

    @Test
    fun restoreSonrasiYenidenSusturulabilir() {
        val control = FakeControl()
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        muter.mute()
        assertEquals(listOf(5 to true, 5 to false, 5 to true), control.muteCalls)
        assertTrue(control.muted)
    }

    @Test
    fun cihazinBildirdigiAkisNumarasiAynenKullanilir() {
        val control = FakeControl(stream = 2)
        val muter = ListeningSoundMuter(control)
        muter.mute()
        muter.restore()
        assertEquals(listOf(2 to true, 2 to false), control.muteCalls)
    }
}
