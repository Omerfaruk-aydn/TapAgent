package app.tapagent.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppNameMatcherTest {
    private val apps = listOf(
        InstalledApp("YouTube", "com.google.android.youtube"),
        InstalledApp("YouTube Music", "com.google.android.apps.youtube.music"),
        InstalledApp("WhatsApp", "com.whatsapp"),
        InstalledApp("Ayarlar", "com.android.settings"),
        InstalledApp("Chrome", "com.android.chrome"),
        InstalledApp("Haritalar", "com.google.android.apps.maps")
    )

    @Test fun exactLabelMatches() {
        assertEquals("com.google.android.youtube", AppNameMatcher.best("youtube", apps)?.packageName)
        assertEquals("com.whatsapp", AppNameMatcher.best("WhatsApp", apps)?.packageName)
    }

    @Test fun suffixedSpokenQueryMatchesLabelPrefix() {
        assertEquals("com.google.android.youtube", AppNameMatcher.best("YouTube'u aç", apps)?.packageName)
    }

    @Test fun typoInSingleWordLabelIsTolerated() {
        assertEquals("com.android.settings", AppNameMatcher.best("ayarlr", apps)?.packageName)
    }

    @Test fun unrelatedWordDoesNotMatch() {
        assertNull(AppNameMatcher.best("hesap makinesi", apps))
        assertNull(AppNameMatcher.best("", apps))
    }
}
