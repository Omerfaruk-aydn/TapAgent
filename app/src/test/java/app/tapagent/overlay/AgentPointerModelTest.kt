package app.tapagent.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ajan işaretçisi modeli: dokunma, kaydırma, rozet, reduce-motion ve hatalı girdi. */
class AgentPointerModelTest {
    @Test fun tapExpandsFadesAndExpires() {
        val model = AgentPointerModel()
        model.tap(100f, 200f, 1_000L)
        val start = model.frame(1_000L)
        assertNotNull(start)
        assertEquals(AgentPointerModel.Kind.TAP, start!!.kind)
        assertEquals(100f, start.x, 0.001f)
        assertEquals(200f, start.y, 0.001f)
        assertEquals(1f, start.alpha, 0.001f)
        assertEquals(0.65f, start.scale, 0.001f)

        val mid = model.frame(1_210L)!!
        assertTrue("halka büyümeli", mid.scale > start.scale)
        assertTrue("alfa azalmalı", mid.alpha < start.alpha)
        assertEquals(0.5f, mid.progress, 0.01f)

        assertNull("süre bitince kare olmamalı", model.frame(1_420L))
        assertNull("temizlendikten sonra da boş", model.frame(1_450L))
    }

    @Test fun reduceMotionKeepsScaleStaticAndFades() {
        val model = AgentPointerModel(reduceMotion = true)
        model.tap(50f, 60f, 0L)
        val start = model.frame(0L)!!
        assertEquals(1f, start.scale, 0.001f)
        val mid = model.frame(150L)!!
        assertEquals("reduce-motion'da ölçek sabit kalmalı", 1f, mid.scale, 0.001f)
        assertTrue("yine de solarak kaybolmalı", mid.alpha < start.alpha)
        assertNull(model.frame(AgentPointerModel.TAP_STATIC_MS))
    }

    @Test fun swipeInterpolatesFromStartToEndWithEaseOutAndLingers() {
        val model = AgentPointerModel()
        model.swipe(0f, 100f, 400f, 100f, 300L, 1_000L)
        val start = model.frame(1_000L)!!
        assertEquals(AgentPointerModel.Kind.SWIPE, start.kind)
        assertEquals(0f, start.x, 0.001f)
        assertEquals(100f, start.y, 0.001f)
        assertEquals(1f, start.alpha, 0.001f)

        val mid = model.frame(1_150L)!!
        assertTrue("orta nokta başlangıçtan ileride olmalı", mid.x > 0f && mid.x < 400f)
        // ease-out: yarı sürede doğrusaldan (%50) daha ileride olmalı.
        assertTrue("ease-out yarıda %50'den ileride olmalı: ${mid.x}", mid.x > 200f)
        assertEquals(0.5f, mid.progress, 0.01f)

        val arrived = model.frame(1_300L)!!
        assertEquals(400f, arrived.x, 0.001f)
        assertEquals(1f, arrived.progress, 0.001f)

        val lingering = model.frame(1_400L)!!
        assertEquals(400f, lingering.x, 0.001f)
        assertTrue("varıştan sonra solmalı", lingering.alpha < 1f && lingering.alpha > 0f)

        assertNull("varış + bekleme bitince kare olmamalı", model.frame(1_520L))
    }

    @Test fun swipeDurationIsClampedAndInvalidCoordinatesIgnored() {
        val model = AgentPointerModel()
        model.swipe(0f, 0f, 100f, 0f, 0L, 0L)
        assertNotNull("sıfır süreli kaydırma bile minimum süre kadar görünmeli (0'da başlangıç karesi)", model.frame(0L))
        assertNotNull("min süre 120 ms -> 119 ms'de hâlâ görünür", model.frame(119L))
        assertNull(model.frame(120L + AgentPointerModel.SWIPE_LINGER_MS))

        model.clear()
        model.swipe(0f, 0f, 100f, 0f, 10_000L, 0L)
        assertNotNull("çok uzun süre 1200 ms'ye kırpılır", model.frame(1_100L))
        assertNull("1200 + linger sonrası biter", model.frame(1_200L + AgentPointerModel.SWIPE_LINGER_MS))

        model.clear()
        model.swipe(Float.NaN, 0f, 100f, 0f, 300L, 0L)
        assertNull("NaN koordinat yok sayılmalı", model.frame(0L))
        model.tap(Float.POSITIVE_INFINITY, 10f, 0L)
        assertNull("sonsuz koordinat yok sayılmalı", model.frame(0L))
        model.badge(AgentPointerModel.Kind.TEXT, "Yazıyor", Float.NaN, 0f, 0L)
        assertNull("geçersiz rozet konumu yok sayılmalı", model.frame(0L))
    }

    @Test fun badgeShowsLabelAndFadesAtTheEnd() {
        val model = AgentPointerModel()
        model.badge(AgentPointerModel.Kind.TEXT, "  Yazıyor  ", 540f, 1200f, 0L)
        val start = model.frame(0L)!!
        assertEquals(AgentPointerModel.Kind.TEXT, start.kind)
        assertEquals("Yazıyor", start.label)
        assertEquals(1f, start.alpha, 0.001f)
        val late = model.frame(630L)!!
        assertEquals("Yazıyor", late.label)
        assertTrue("son %30'da solmalı", late.alpha < 1f && late.alpha > 0f)
        assertNull(model.frame(AgentPointerModel.BADGE_MS))
    }

    @Test fun badgeLabelIsBounded() {
        val model = AgentPointerModel()
        val long = "x".repeat(200)
        model.badge(AgentPointerModel.Kind.KEY, long, 10f, 10f, 0L)
        val frame = model.frame(0L)!!
        assertEquals(AgentPointerModel.MAX_LABEL, frame.label!!.length)
    }

    @Test fun badgeRejectsTapAndSwipeKinds() {
        val model = AgentPointerModel()
        model.badge(AgentPointerModel.Kind.TAP, "olmaz", 10f, 10f, 0L)
        assertNull(model.frame(0L))
        model.badge(AgentPointerModel.Kind.SWIPE, "olmaz", 10f, 10f, 0L)
        assertNull(model.frame(0L))
    }

    @Test fun newActionRetargetsAndReplacesPreviousEffect() {
        val model = AgentPointerModel()
        model.tap(10f, 10f, 1_000L)
        assertEquals(AgentPointerModel.Kind.TAP, model.frame(1_100L)!!.kind)
        model.swipe(0f, 0f, 300f, 0f, 300L, 1_100L)
        val frame = model.frame(1_100L)!!
        assertEquals("yeni eylem öncekinin yerini almalı", AgentPointerModel.Kind.SWIPE, frame.kind)
        assertEquals(0f, frame.x, 0.001f)
        model.badge(AgentPointerModel.Kind.KEY, "Geri", 50f, 80f, 1_200L)
        val badge = model.frame(1_200L)!!
        assertEquals(AgentPointerModel.Kind.KEY, badge.kind)
        assertEquals("Geri", badge.label)
    }

    @Test fun clockGoingBackwardsClampsElapsedToStart() {
        val model = AgentPointerModel()
        model.tap(10f, 20f, 5_000L)
        val early = model.frame(4_000L)
        assertNotNull("saat geriye gitse bile eylem başlangıç karesiyle görünmeli", early)
        assertEquals(0f, early!!.progress, 0.001f)
        assertEquals(1f, early.alpha, 0.001f)
    }

    @Test fun clearHidesActiveEffect() {
        val model = AgentPointerModel()
        model.tap(10f, 20f, 0L)
        assertTrue(model.hasActive(10L))
        model.clear()
        assertNull(model.frame(10L))
        assertFalse(model.hasActive(10L))
    }
}
