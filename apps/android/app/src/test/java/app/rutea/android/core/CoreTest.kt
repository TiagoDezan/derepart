package app.rutea.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    @Test fun parsesSpanishLabel() {
        val (f, conf) = LabelParser.parse("DESTINATARIO\nLucía Romero\nC/ Real 40, 2ºB\n29130 Alhaurín de la Torre (Málaga)\nTel 612 345 678")
        assertEquals("29130", f.postalCode)
        assertTrue(f.phone?.replace(" ", "")?.contains("612345678") == true)
        assertTrue(f.street?.contains("Real") == true)
        assertEquals("40", f.number)
        assertTrue(conf > 0)
    }

    @Test fun decodesPolyline() {
        // Google's reference example.
        val pts = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].lat, 1e-5)
        assertEquals(-120.2, pts[0].lng, 1e-5)
        assertEquals(43.252, pts[2].lat, 1e-5)
    }

    @Test fun formatsInSpanish() {
        assertEquals("850 m", Fmt.distance(850.0))
        assertEquals("12,4 km", Fmt.distance(12_400.0))
        assertEquals("16 min", Fmt.duration(960.0))
        assertEquals("2 h 10", Fmt.duration(7_800.0))
        assertEquals("—", Fmt.distance(null))
    }

    @Test fun freePlanLimits() {
        assertEquals(10, PlanLimits.FREE_STOPS)
        assertEquals(setOf(OptimizationMode.BALANCED), PlanLimits.freeModes)
    }
}
