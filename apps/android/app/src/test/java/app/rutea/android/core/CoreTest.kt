package app.rutea.android.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreTest {
    @Test fun streetTypeInFull() {
        assertEquals("Calle Granada", LabelParser.parse("Marta Ruiz\nCalle Granada 20\n29015 Málaga").first.street)
        assertEquals("Avenida Andalucía", LabelParser.parse("Avda. Andalucía 12").first.street)
        assertEquals("Calle Real", LabelParser.parse("CALLE Real 40").first.street)
    }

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

    @Test fun anyStopCanBeNext() {
        fun stop(id: String, sequence: Int?, status: DeliveryStatus) =
            DemoBackend.delivery("r", NewDelivery(street = id, formattedAddress = id, lat = 36.6, lng = -4.5)).copy(id = id, sequence = sequence, status = status, etaAt = "x")
        val r = DemoBackend.sampleRoute(LatLng(36.6, -4.5)).copy(
            status = RouteStatus.IN_PROGRESS,
            deliveries = listOf(
                stop("a", 1, DeliveryStatus.DELIVERED), stop("b", 2, DeliveryStatus.EN_ROUTE), stop("c", 3, DeliveryStatus.PENDING),
                stop("d", 4, DeliveryStatus.PENDING), stop("e", null, DeliveryStatus.PENDING),
            ),
        )
        val moved = r.movedToFront("d")
        assertEquals("d", moved.current?.id)
        assertEquals(listOf("a", "d", "b", "c", "e"), moved.ordered.map { it.id })
        assertEquals(listOf(1, 2, 3, 4, 5), moved.ordered.map { it.sequence })
        assertEquals("x", moved.ordered[0].etaAt)
        assertNull(moved.ordered[1].etaAt)
        assertEquals("e", r.movedToFront("e").current?.id)
        assertEquals(r, r.movedToFront("a")) // already delivered
        assertEquals(r, r.movedToFront("b")) // already next
    }

    @Test fun freePlanLimits() {
        assertEquals(10, PlanLimits.FREE_STOPS)
        assertEquals(setOf(OptimizationMode.BALANCED), PlanLimits.freeModes)
    }

    @Test fun phonesGetTheCountryCode() {
        assertEquals("34600112233", CustomerMessage.international("600 11 22 33", "ES"))
        assertEquals("34600112233", CustomerMessage.international("34 600 11 22 33", "ES"))
        assertEquals("4915112345678", CustomerMessage.international("0151 12345678", "DE"))
        assertEquals("393331234567", CustomerMessage.international("+39 333 1234567", "ES"))
        assertEquals("33612345678", CustomerMessage.international("0033612345678", "ES"))
        assertNull(CustomerMessage.international("600112233", "XX"))
        assertNull(CustomerMessage.international("112", "ES"))
    }

    @Test fun messageSpeaksTheRecipientsLanguage() {
        val at = java.time.Instant.parse("2026-12-10T17:05:00Z")
        val zone = java.time.ZoneId.of("Europe/Madrid")
        assertEquals("Hola, soy tu repartidor. Llego a Calle Real, 4 sobre las 18:05.", CustomerMessage.text(CustomerMessage.Moment.Arriving(at), "Calle Real, 4", "ES", zone))
        assertEquals("Hallo, hier ist Ihr Paketbote. Ich bin jetzt hier: Hauptstr. 1.", CustomerMessage.text(CustomerMessage.Moment.Here, "Hauptstr. 1", "DE", zone))
    }

    @Test fun sameBuildingSameMemory() {
        val key = PlaceMemory.key("Calle San Miguel", "15", "29620", "Torremolinos")
        assertEquals(key, PlaceMemory.key("C/ SAN MIGUEL", "15", "29620", null))
        assertNotEquals(key, PlaceMemory.key("Calle San Miguel", "17", "29620", "Torremolinos"))
        assertNotEquals(key, PlaceMemory.key("Calle San Miguel", "15", "29007", "Málaga"))
        assertNull(PlaceMemory.key(" ", "15", "29620", null))
    }

    @Test fun spreadsheetNeverRunsFormulas() {
        assertEquals("\"'=1+1\"", DaySummary.cell("=1+1"))
        assertEquals("\"Bar \"\"El Sol\"\"\"", DaySummary.cell("Bar \"El Sol\""))
    }

    @Test fun googleMapsRouteKeepsTheOrder() {
        assertNull(RouteExport.url(emptyList()))
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&travelmode=driving&destination=3.0,-3.0&waypoints=1.0,-1.0%7C2.0,-2.0",
            RouteExport.url(listOf(LatLng(1.0, -1.0), LatLng(2.0, -2.0), LatLng(3.0, -3.0))),
        )
    }

    private fun step(type: String, modifier: String? = null, road: String? = null, exit: Int? = null, lat: Double = 0.0, lng: Double = 0.0) =
        DirectionsDto.Step(type, modifier, road, exit, 100.0, lat, lng)

    @Test fun maneuversAreSaidInSpanish() {
        assertNull(Directions.text(step("new name", "straight", "Calle Real")))
        assertNull(Directions.text(step("exit roundabout", "right")))
        assertEquals("Gira a la izquierda por Calle Real" to ManeuverIcon.LEFT, Directions.text(step("turn", "left", "Calle Real")))
        assertEquals("En la rotonda, toma la segunda salida" to ManeuverIcon.ROUNDABOUT, Directions.text(step("rotary", "right", exit = 2)))
        assertEquals("En la rotonda, continúa" to ManeuverIcon.ROUNDABOUT, Directions.text(step("roundabout", "right", exit = 12)))
        assertEquals("10 metros", Directions.spoken(3.0))
        assertEquals("350 metros", Directions.spoken(340.0))
        assertEquals("1 kilómetro", Directions.spoken(1020.0))
        assertEquals("2,4 kilómetros", Directions.spoken(2410.0))
    }

    /** A road used twice (there and back): the driver's place must not jump to the way back. */
    @Test fun guidanceFollowsARoadUsedTwice() {
        val path = GuidancePath(
            listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.02), LatLng(0.0, 0.0)), 300.0,
            listOf(step("depart"), step("turn", "uturn", lat = 0.0, lng = 0.02), step("arrive")),
        )
        assertEquals(2 * 2226.0, path.length, 20.0)
        assertEquals(556.0, path.locate(LatLng(0.0, 0.005), 500.0).progress, 10.0)
        assertEquals(path.length - 556.0, path.locate(LatLng(0.0, 0.005), path.length - 600).progress, 10.0)
        assertEquals(listOf(ManeuverIcon.U_TURN, ManeuverIcon.ARRIVE), path.maneuvers.map { it.icon })
        assertEquals(path.length / 2, path.maneuvers[0].at, 10.0)
    }

    @Test fun reviewAfterThreeRoutesThenEveryTen() {
        var n = Nudges()
        fun finish(vararg ids: Int) { ids.forEach { n = n.finished("r$it") } }
        finish(1, 2, 2, 2)
        assertEquals(false, n.asksReview(100))  // the same route counts once
        finish(3)
        assertTrue(n.asksReview(100))
        n = n.reviewed(100)
        finish(*(4..12).toList().toIntArray())
        assertEquals(false, n.asksReview(400))
        finish(13)
        assertEquals(false, n.asksReview(159))
        assertTrue(n.asksReview(160))
    }

    @Test fun proOfferedOnTheThirdDayThenWeekly() {
        var n = Nudges().opened(1).opened(1).opened(2)
        assertEquals(false, n.offersPro(2))
        n = n.opened(9)
        assertTrue(n.offersPro(9))
        assertEquals(false, n.finished("a").reviewed(9).offersPro(9))  // one thing a day
        n = n.offered(9).opened(10).opened(11).opened(12)
        assertEquals(false, n.offersPro(12))
        assertTrue(n.offersPro(16))
        assertEquals(false, Nudges().opened(1).opened(2).offered(2).opened(20).offersPro(20))  // hardly used since
    }

    @Test fun vehicleOfTheRoute() {
        val base = """{"id":"r","name":"R","status":"planned","optimizationMode":"balanced","createdAt":"2026-12-30T08:00:00Z","vehicle":"""
        val truck = json.decodeFromString<RouteDto>(base + """{"type":"truck","truck":{"heightM":3.8,"widthM":null,"lengthM":null,"weightT":18}}}""").vehicle!!
        assertEquals(VehicleType.TRUCK, truck.type)
        assertEquals(3.8, truck.truck!!.heightM!!, 0.0)
        assertNull(truck.truck.widthM)
        // A type from a newer server must not break the route.
        assertEquals(VehicleType.CAR, json.decodeFromString<RouteDto>("$base{\"type\":\"boat\"}}").vehicle!!.type)
        assertEquals(listOf(VehicleType.CAR, VehicleType.TRUCK), PublicConfigDto(listOf("car", "boat", "truck")).types)
        assertEquals(false, VehicleType.TRUCK in PublicConfigDto().types)
        assertTrue(RouteExport.url(listOf(LatLng(1.0, 2.0)), VehicleType.BICYCLE)!!.contains("travelmode=bicycling"))
    }

    @Test fun timeWindows() {
        assertEquals("09:00–14:00", TimeWindow("09:00", "14:00").label)
        assertEquals("hasta las 14:00", TimeWindow(end = "14:00").label)
        assertNull(TimeWindow().label)
        assertEquals(false, TimeWindow("14:00", "14:00").valid)
        assertTrue(TimeWindow("14:00").valid)
    }

    @Test fun savedPlaceKeepsItsName() {
        val shop = PlaceSuggestion("Ferretería Sol", "", "Calle Real", "40", "29130", "Alhaurín de la Torre", lat = 1.0, lng = 2.0)
        assertEquals("Ferretería Sol", SavedPlaceDto(kind = PlaceKind.OTHER).at(shop).label)
        assertEquals("Nave 2", SavedPlaceDto(label = "Nave 2").at(shop).label)
        assertEquals("Almacén", SavedPlaceDto(kind = PlaceKind.WAREHOUSE).at(shop.copy(name = "Calle Real, 40")).label)
    }
}
