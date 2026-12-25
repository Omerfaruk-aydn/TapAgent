package app.tapagent.agent

import app.tapagent.data.CustomAction
import app.tapagent.data.CustomCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomCommandMatcherTest {
    private val commands = listOf(
        CustomCommand("c1", "işe git", CustomAction.OPEN_APP, "Haritalar"),
        CustomCommand("c2", "müzik aç", CustomAction.OPEN_URL, "https://music.example")
    )

    @Test fun matchesAccentInsensitivePhraseInsideSentence() {
        assertEquals("c1", CustomCommandMatcher.match("lütfen işe git", commands)?.id)
        assertEquals("c1", CustomCommandMatcher.match("İŞE GİT", commands)?.id)
    }

    @Test fun matchesSecondCommand() {
        assertEquals("c2", CustomCommandMatcher.match("bana müzik aç", commands)?.id)
    }

    @Test fun doesNotMatchUnrelatedOrEmpty() {
        assertNull(CustomCommandMatcher.match("youtube'u aç", commands))
        assertNull(CustomCommandMatcher.match("", commands))
    }
}

class AgentToolsTest {
    @Test fun schemaCoversEveryToolName() {
        val schema = AgentTools.schema()
        val names = (0 until schema.length()).map { schema.getJSONObject(it).getJSONObject("function").getString("name") }
        assertEquals(AgentTools.names(), names)
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun requiredParametersAreDeclared() {
        val schema = AgentTools.schema()
        for (i in 0 until schema.length()) {
            val fn = schema.getJSONObject(i).getJSONObject("function")
            val params = fn.getJSONObject("parameters")
            val props = params.getJSONObject("properties")
            if (params.has("required")) {
                val required = params.getJSONArray("required")
                for (k in 0 until required.length()) {
                    assertTrue(
                        "${fn.getString("name")} eksik parametre: ${required.getString(k)}",
                        props.has(required.getString(k))
                    )
                }
            }
        }
    }

    @Test fun pressKeyOnlyAllowsThreeSystemKeys() {
        val schema = AgentTools.schema()
        val fn = (0 until schema.length()).map { schema.getJSONObject(it).getJSONObject("function") }
            .first { it.getString("name") == AgentTools.PRESS_KEY }
        val enum = fn.getJSONObject("parameters").getJSONObject("properties").getJSONObject("key").getJSONArray("enum")
        assertEquals(listOf("back", "home", "recents"), (0 until enum.length()).map { enum.getString(it) })
    }
}

class LatencyTraceTest {
    @Test fun computesSpansFromMarks() {
        var now = 1000L
        val trace = LatencyTrace("ses", wakeAt = 1000L, now = { now })
        now = 1100L; trace.markCaptureStart()
        now = 1900L; trace.markCaptureEnd()
        now = 1950L; trace.markThinkStart()
        now = 2250L; trace.markFirstToken()
        now = 2450L; trace.markThinkEnd()
        now = 2500L; trace.finish()
        val m = trace.marks()
        assertEquals("ses", m.source)
        assertEquals(100L, m.wakeToCaptureMs)
        assertEquals(800L, m.captureMs)
        assertEquals(300L, m.firstTokenMs)
        assertEquals(500L, m.thinkMs)
        assertEquals(1500L, m.totalMs)
        val text = m.format()
        assertTrue(text.contains("wake→mikrofon=100ms"))
        assertTrue(text.contains("toplam=1500ms"))
    }

    @Test fun missingMarksAreNull() {
        val trace = LatencyTrace("kısmi", wakeAt = 500L, now = { 800L })
        trace.finish()
        val m = trace.marks()
        assertNull(m.wakeToCaptureMs)
        assertNull(m.captureMs)
        assertEquals(300L, m.totalMs)
    }
}
