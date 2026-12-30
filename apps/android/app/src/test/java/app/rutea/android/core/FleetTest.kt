package app.rutea.android.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class FleetTest {
    private fun fleet(role: String) = DemoFleet().apply {
        DemoBackend.sampleRoute(LatLng(36.6, -4.5)).let { store[it.id] = it }
        fill(role)
    }

    @Test fun onlyWhatChangesIsSent() {
        assertEquals("""{"driverId":null}""", CompanyRouteChange(driver = CompanyRouteChange.Driver(null)).body().toString())
        assertEquals("""{"driverId":"ana","departTime":"09:00"}""", CompanyRouteChange(CompanyRouteChange.Driver("ana"), departTime = "09:00").body().toString())
        assertTrue(CompanyRouteChange().isEmpty)
    }

    /** As the server writes them; older servers send neither the company nor the plate. */
    @Test fun readsTheServer() {
        val r = json.decodeFromString<RouteSummaryDto>("""{"id":"r","name":"Centro","status":"planned","optimizationMode":"balanced","deliveriesTotal":5,"deliveriesDone":0,"deliveriesFailed":0,"createdAt":"2026-12-30T08:00:00.000Z","company":{"id":"c","name":"Reparto Sur"},"driver":null,"scheduledOn":"2026-12-30","departTime":"08:30"}""")
        assertEquals("Reparto Sur", r.company?.name)
        assertNull(r.driver)
        assertEquals("5 paradas · sale a las 08:30", r.progressText)
        val m = json.decodeFromString<CompanyMemberDto>("""{"userId":"u","name":"Ana","email":"a@b.c","role":"driver","shareLocation":true,"vehicle":{"type":"van","plate":"1234 BCD","brand":"Renault","model":"Kangoo"}}""")
        assertEquals("Renault Kangoo", m.vehicle.name)
        assertEquals("Furgoneta", VehicleIdentity(VehicleType.VAN, brand = "").name)
        assertFalse(json.decodeFromString<PublicConfigDto>("""{"vehicles":["car"]}""").fleet)
        assertNull(json.decodeFromString<VehicleDto>("""{"id":"v","name":"x","type":"car"}""").plate)
    }

    @Test fun daysAndMoments() {
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(listOf("Ayer", "Hoy", "Mañana", "Viernes, 1 de enero"), listOf(-1L, 0, 1, 2).map { Day.label(today.plusDays(it), today) })
        val now = Instant.parse("2026-12-30T10:00:00Z")
        assertEquals("hace 20 s", Day.ago(now.minusSeconds(20), now))
        assertEquals("hace 4 min", Day.ago(now.minusSeconds(250), now))
        assertEquals("hace 0 s", Day.ago(now.plusSeconds(5), now))  // the phone's clock may be behind
    }

    @Test fun splitsAndReturnsRoutes() = runBlocking {
        val f = fleet("manager")
        val pieces = f.previewSplit("c", "fleet-tarde", listOf("ana", "luis"))
        assertEquals(listOf(4, 4), pieces.map { it.deliveryIds.size })
        assertEquals(f.route("fleet-tarde").deliveries.map { it.id }.toSet(), pieces.flatMap { it.deliveryIds }.toSet())
        f.split("c", "fleet-tarde", pieces)
        val today = f.companyRoutes("c", LocalDate.now())
        assertEquals(5, today.size)
        assertTrue(today.all { it.driver != null })
        f.removeMember("c", "carla")
        assertNull(f.companyRoutes("c", LocalDate.now()).first { it.name == "Fuengirola" }.driver)
        // Luis doesn't share where he is.
        assertEquals(listOf("ana"), f.positions("c").map { it.driver.id })
    }

    private fun DemoFleet.route(id: String) = store.getValue(id)

    @Test fun planDecidesWhatAManagerCanDo() {
        fun company(plan: String) = json.decodeFromString<CompanyDto>("""{"id":"c","name":"Sur","role":"owner","shareLocation":false,"plan":$plan}""")
        fun plan(active: Boolean, max: Int, drivers: Int) = """{"active":$active,"maxDrivers":$max,"drivers":$drivers,"until":null,"store":null}"""
        assertFalse(company(plan(false, 0, 0)).canPlan)
        assertTrue(company(plan(true, 5, 5)).canPlan)
        assertTrue(company(plan(true, 5, 5)).plan!!.isFull)
        assertFalse(company(plan(true, 5, 6)).canPlan)
        assertTrue(company("null").canPlan) // a driver is told nothing about it
    }
}
