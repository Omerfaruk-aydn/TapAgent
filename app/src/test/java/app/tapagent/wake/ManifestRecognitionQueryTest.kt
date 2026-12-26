package app.tapagent.wake

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Android 11+ paket görünürlüğü kuralları (targetSdk 35): SpeechRecognizer'ın sistem tanıma
 * servisini sorgulayabilmesi için manifestte android.speech.RecognitionService intent'i gerekir.
 * Bu sorgu eksikse cihaz-içi/sistem tanıma "yok" görünür ve uyandırma hiç çalışmaz.
 */
class ManifestRecognitionQueryTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun manifestFile(): File {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("AndroidManifest.xml bulunamadı: ${candidates.joinToString { it.absolutePath }}")
    }

    private fun queryIntents(): List<Pair<Set<String>, Set<String>>> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = factory.newDocumentBuilder().parse(manifestFile())
        val queries = doc.getElementsByTagName("queries")
        assertTrue("manifestte <queries> öğesi yok", queries.length > 0)
        val result = mutableListOf<Pair<Set<String>, Set<String>>>()
        for (q in 0 until queries.length) {
            val intents = (queries.item(q) as Element).getElementsByTagName("intent")
            for (i in 0 until intents.length) {
                val intent = intents.item(i) as Element
                val actions = intent.getElementsByTagName("action")
                val categories = intent.getElementsByTagName("category")
                val actionNames = (0 until actions.length)
                    .map { (actions.item(it) as Element).getAttributeNS(androidNs, "name") }
                    .toSet()
                val categoryNames = (0 until categories.length)
                    .map { (categories.item(it) as Element).getAttributeNS(androidNs, "name") }
                    .toSet()
                result.add(actionNames to categoryNames)
            }
        }
        return result
    }

    @Test
    fun manifestQueriesAndroid11PlusIcinKonusmaTanimaServisiniGorur() {
        val intents = queryIntents()
        assertTrue(
            "Android 11+ paket görünürlüğü için <queries><intent><action android:name=\"android.speech.RecognitionService\" /></intent></queries> gerekli",
            intents.any { (actions, _) -> "android.speech.RecognitionService" in actions }
        )
    }

    @Test
    fun manifestQueriesUygulamaBaslaticilariIcinMainLauncherSorgusunuKorur() {
        val intents = queryIntents()
        assertTrue(
            "AppCatalog için MAIN/LAUNCHER sorgusu korunmalı",
            intents.any { (actions, categories) ->
                "android.intent.action.MAIN" in actions &&
                    "android.intent.category.LAUNCHER" in categories
            }
        )
    }
}
