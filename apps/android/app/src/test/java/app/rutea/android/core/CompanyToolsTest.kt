package app.rutea.android.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanyToolsTest {
    private fun stop(parcels: Int?, skills: List<String>?) = DeliveryDto(id = "$parcels", routeId = "r", formattedAddress = "Calle Real, 1", parcels = parcels, skills = skills)
    private fun found(c: GeocodeCandidate, status: String = "ok") = GeocodeResponse(status, c, listOf(c))
    private val larios = GeocodeCandidate("Calle Marqués de Larios, 5, 29015 Málaga", "Calle Marqués de Larios", "5", "29015", "Málaga", lat = 36.7, lng = -4.4, score = 0.95)
    private val row = ImportRowDto(2, "Carmen", street = "Calle Larios", number = "5", postalCode = "29015", city = "Malaga", notes = "Urgente", timeWindowStart = "09:00", parcels = 3, skills = listOf("Frío"))

    @Test fun skillsIgnoreAccentsAndCase() {
        assertTrue(Skill.has(listOf("Frío"), " FRIO "))
        assertEquals(listOf("Frío", "Grúa"), Skill.union(listOf(listOf("Grúa"), listOf("Frío", "grua"))))
    }

    @Test fun warnsAboutParcelsAndSkills() {
        val luis = CompanyMemberDto("1", "Luis", vehicle = VehicleIdentity(capacity = 8), skills = listOf("frio"))
        assertEquals(emptyList<String>(), loadProblems(luis, listOf(stop(7, listOf("Frío")), stop(null, null))))
        assertEquals(listOf("Son 9 bultos y en el vehículo de Luis caben 8.", "Luis no tiene: Grúa."), loadProblems(luis, listOf(stop(9, listOf("Grúa", "Frío")))))
        assertEquals(emptyList<String>(), loadProblems(luis.copy(vehicle = VehicleIdentity()), listOf(stop(900, null))))
    }

    @Test fun emptyCapacityReachesTheServer() {
        assertEquals(JsonNull, VehicleDto("a").body()["capacity"])
        assertEquals(JsonPrimitive(12), VehicleDto("a", capacity = 12).body()["capacity"])
        assertNull(VehicleDto("a").body()["plate"])
    }

    @Test fun clearAddressIsAddedAlone() {
        val d = row.delivery(found(larios))!!
        assertEquals("Calle Marqués de Larios", d.street)
        assertEquals(3, d.parcels)
        assertEquals(listOf("Frío"), d.skills)
        assertEquals("09:00", d.timeWindowStart)
        assertEquals(Priority.URGENT, d.priority)
        assertEquals("manual", d.source)
    }

    @Test fun doubtfulAddressWaitsForACheck() {
        assertNull(row.delivery(null))
        assertNull(row.delivery(found(larios, "ambiguous")))
        assertNull(row.delivery(found(larios.copy(score = 0.5))))
        assertNull(row.delivery(found(larios.copy(issues = listOf("number_missing")))))
        assertNull(row.delivery(found(larios.copy(postalCode = "28001"))))
        assertNull(row.delivery(found(larios.copy(street = "Calle Nueva"))))
        assertNull(row.copy(postalCode = null).delivery(found(larios.copy(city = "Madrid"))))
    }

    @Test fun reportAddsUp() {
        val t = DriverReportDto(delivered = 9, failed = 1, routes = 1) + DriverReportDto(delivered = 4, failed = 1, routes = 2, skipped = 1)
        assertEquals("87 %", t.rate)
        assertEquals(3, t.routes)
        assertNull(DriverReportDto(skipped = 2).rate)
    }

    @Test fun messageCarriesTheLink() {
        assertTrue(CustomerMessage.text(CustomerMessage.Moment.Here, "Calle Real, 1", "ES", link = "https://x/e/1").endsWith("\nSigue tu entrega aquí: https://x/e/1"))
        assertFalse(CustomerMessage.text(CustomerMessage.Moment.Here, "Calle Real, 1", "ES").contains("\n"))
    }

    @Test fun olderServersStillWork() {
        val d = json.decodeFromString<DeliveryDto>("""{"id":"1","routeId":"r","formattedAddress":"x"}""")
        assertEquals(StopLoad(), d.load)
        assertNull(d.sharedProof)
        assertNull(json.decodeFromString<DeliveryProof>("""{"id":"1","at":"2026-12-30T10:00:00Z","address":"x"}""").sendTo)
    }
}
