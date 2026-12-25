package com.aistudio.localizador.data.repository

import android.util.Log
import com.aistudio.localizador.data.db.RouteDao
import com.aistudio.localizador.data.model.LocationPoint
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.model.RouteFavoriteCrossRef
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RouteRepositoryStopLogicTest {

    private val routeDao: RouteDao = mockk(relaxed = true)
    private lateinit var repository: RouteRepository

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any()) } returns 0
        every { routeDao.getAllRoutesFlow() } returns flowOf(emptyList())
        every { routeDao.getAllSavedLocationsFlow() } returns flowOf(emptyList())
        repository = RouteRepository(routeDao)
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
        clearAllMocks()
    }

    @Test
    fun `stopActiveRoute_purges_stationary_route_with_gps_jitter_and_updates_existing_point_average`() = runTest {
        val route = Route(id = 10, name = "Auto-Ruta 2026-12-17", startTime = 1_000L, isActive = true)
        // Puntos en zigzag dentro de ~15 m del origen
        val pts = listOf(
            LocationPoint(id = 1, routeId = 10, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 0.2f, timestamp = 2_000L),
            LocationPoint(id = 2, routeId = 10, latitude = -34.60380, longitude = -58.38165, altitude = 20.0, speed = 0.4f, timestamp = 4_000L),
            LocationPoint(id = 3, routeId = 10, latitude = -34.60372, longitude = -58.38158, altitude = 20.0, speed = 0.3f, timestamp = 6_000L)
        )
        val existingFav = SavedLocation(
            id = 55,
            name = "Casa",
            address = "Calle Falsa 123",
            latitude = -34.60388, // ~20 m del centroide
            longitude = -58.38160,
            comment = "Mi punto original",
            timestamp = 500L
        )

        coEvery { routeDao.getRouteById(10) } returns route
        coEvery { routeDao.getLocationPointsForRoute(10) } returns pts
        coEvery { routeDao.getWaypointsForRoute(10) } returns emptyList()
        coEvery { routeDao.getAllSavedLocations() } returns listOf(existingFav)

        val autoStop = RouteRepository.AutoStopSummary(
            latitude = -34.60374,
            longitude = -58.38161,
            durationMs = 300_000L,
            timestamp = 301_000L
        )
        val saved = repository.stopActiveRoute(
            routeId = 10,
            distanceMeters = 65.0,
            autoStopSummary = autoStop
        )

        assertFalse("Una ruta estacionaria con jitter GPS no debe guardarse como ruta", saved)
        coVerify(exactly = 1) { routeDao.deleteWaypointsForRoute(10) }
        coVerify(exactly = 1) { routeDao.deleteLocationPointsForRoute(10) }
        coVerify(exactly = 1) { routeDao.deleteRouteById(10) }
        coVerify(exactly = 1) { routeDao.cleanOrphanedRelations() }
        coVerify(exactly = 0) { routeDao.insertSavedLocation(any()) }
        val updatedSlot = slot<SavedLocation>()
        coVerify(exactly = 1) { routeDao.updateSavedLocation(capture(updatedSlot)) }
        assertTrue(updatedSlot.captured.comment.contains("Mi punto original"))
        assertTrue(updatedSlot.captured.comment.contains("5 min 00 seg"))
        assertEquals(300_000L, RouteRepository.extractDurationMsFromComment(updatedSlot.captured.comment))
        coVerify(exactly = 0) { routeDao.addRouteFavoriteCrossRef(any()) }
        coVerify(exactly = 0) { routeDao.updateRoute(any()) }
    }

    @Test
    fun `stopActiveRoute_purges_stationary_route_and_creates_single_point_when_none_exists`() = runTest {
        val route = Route(id = 11, name = "Ruta Manual", startTime = 1_000L, isActive = true)
        val pts = listOf(
            LocationPoint(id = 1, routeId = 11, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 0.1f, timestamp = 2_000L),
            LocationPoint(id = 2, routeId = 11, latitude = -34.60375, longitude = -58.38162, altitude = 20.0, speed = 0.1f, timestamp = 8_000L)
        )

        coEvery { routeDao.getRouteById(11) } returns route
        coEvery { routeDao.getLocationPointsForRoute(11) } returns pts
        coEvery { routeDao.getWaypointsForRoute(11) } returns emptyList()
        coEvery { routeDao.getAllSavedLocations() } returns emptyList()
        coEvery { routeDao.insertSavedLocation(any()) } returns 99L

        val saved = repository.stopActiveRoute(routeId = 11, distanceMeters = 30.0)

        assertFalse(saved)
        coVerify(exactly = 1) { routeDao.deleteRouteById(11) }
        coVerify(exactly = 1) { routeDao.insertSavedLocation(any()) }
    }

    @Test
    fun `stopActiveRoute_saves_real_route_when_displacement_exceeds_50m`() = runTest {
        val route = Route(id = 12, name = "Auto-Ruta 2026-12-17", startTime = 1_000L, isActive = true)
        val pts = listOf(
            LocationPoint(id = 1, routeId = 12, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 4.0f, timestamp = 2_000L),
            LocationPoint(id = 2, routeId = 12, latitude = -34.60550, longitude = -58.38160, altitude = 20.0, speed = 5.0f, timestamp = 40_000L) // ~200 m
        )

        coEvery { routeDao.getRouteById(12) } returns route
        coEvery { routeDao.getLocationPointsForRoute(12) } returns pts
        coEvery { routeDao.getWaypointsForRoute(12) } returns emptyList()

        val saved = repository.stopActiveRoute(routeId = 12, distanceMeters = 200.0)

        assertTrue("Una ruta con desplazamiento real > 50m debe guardarse", saved)
        coVerify(exactly = 1) { routeDao.updateRoute(any()) }
        coVerify(exactly = 0) { routeDao.deleteRouteById(12) }
    }

    @Test
    fun `stopActiveRoute_preserves_short_route_when_user_added_waypoint`() = runTest {
        val route = Route(id = 13, name = "Ruta Corta", startTime = 1_000L, isActive = true)
        val pts = listOf(
            LocationPoint(id = 1, routeId = 13, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 1.0f, timestamp = 2_000L)
        )
        val wp = Waypoint(id = 1, routeId = 13, name = "Foto", description = "", latitude = -34.60370, longitude = -58.38160)

        coEvery { routeDao.getRouteById(13) } returns route
        coEvery { routeDao.getLocationPointsForRoute(13) } returns pts
        coEvery { routeDao.getWaypointsForRoute(13) } returns listOf(wp)

        val saved = repository.stopActiveRoute(routeId = 13, distanceMeters = 10.0)

        assertTrue("Una ruta con marcadores manuales debe conservarse", saved)
        coVerify(exactly = 1) { routeDao.updateRoute(any()) }
        coVerify(exactly = 0) { routeDao.deleteRouteById(13) }
    }

    @Test
    fun `recordOrAccumulateStopFavorite_averages_duration_and_counts_stops_within_60m`() = runTest {
        val existingFav = SavedLocation(
            id = 77,
            name = "Oficina",
            address = "Av. Corrientes 1000",
            latitude = -34.60370,
            longitude = -58.38160,
            comment = "Nota manual del usuario\n⏱️ Tiempo de parada: 5 min 00 seg",
            timestamp = 12345L
        )
        coEvery { routeDao.getAllSavedLocations() } returns listOf(existingFav)

        // Segunda parada (~35 m al norte) de 10 min -> promedio 7 min 30 seg (2 paradas)
        val second = repository.recordOrAccumulateStopFavorite(
            latitude = -34.60338,
            longitude = -58.38160,
            durationMs = 600_000L,
            timestamp = 500_000L
        )

        assertEquals(77, second.id)
        assertEquals("Oficina", second.name)
        assertTrue(second.comment.startsWith("Nota manual del usuario\n"))
        assertTrue(second.comment.contains("Promedio de parada: 7 min 30 seg (2 paradas)"))
        assertEquals(450_000L, RouteRepository.extractDurationMsFromComment(second.comment))
        assertEquals(2, RouteRepository.extractStopCountFromComment(second.comment))

        // Tercera parada de 15 min -> promedio (7.5*2 + 15)/3 = 10 min 00 seg (3 paradas)
        coEvery { routeDao.getAllSavedLocations() } returns listOf(second)
        val third = repository.recordOrAccumulateStopFavorite(
            latitude = -34.60350,
            longitude = -58.38160,
            durationMs = 900_000L,
            timestamp = 999_999L
        )

        assertTrue(third.comment.contains("Promedio de parada: 10 min 00 seg (3 paradas)"))
        assertEquals(600_000L, RouteRepository.extractDurationMsFromComment(third.comment))
        assertEquals(3, RouteRepository.extractStopCountFromComment(third.comment))
        coVerify(exactly = 0) { routeDao.insertSavedLocation(any()) }
        coVerify(exactly = 2) { routeDao.updateSavedLocation(any()) }
    }

    @Test
    fun `stopActiveRoute_real_route_with_autoStopSummary_saves_favorite_with_real_stop_duration_and_links_crossref`() = runTest {
        val routeStart = 1_000L
        val route = Route(id = 20, name = "Viaje Oficina", startTime = routeStart, isActive = true)
        val pts = listOf(
            LocationPoint(id = 1, routeId = 20, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 4.0f, timestamp = 2_000L),
            LocationPoint(id = 2, routeId = 20, latitude = -34.60600, longitude = -58.38160, altitude = 20.0, speed = 0.0f, timestamp = 2_700_000L)
        )
        val autoStop = RouteRepository.AutoStopSummary(
            latitude = -34.60602,
            longitude = -58.38161,
            durationMs = 300_000L, // 5 min reales de parada (no 45 min totales de ruta)
            addressHint = "Av. 9 de Julio 500",
            timestamp = 2_701_000L
        )

        coEvery { routeDao.getRouteById(20) } returns route
        coEvery { routeDao.getLocationPointsForRoute(20) } returns pts
        coEvery { routeDao.getWaypointsForRoute(20) } returns emptyList()
        coEvery { routeDao.getAllSavedLocations() } returns emptyList()
        coEvery { routeDao.insertSavedLocation(any()) } returns 88L

        val saved = repository.stopActiveRoute(
            routeId = 20,
            distanceMeters = 260.0,
            activityMode = "STOPPED",
            autoStopSummary = autoStop
        )

        assertTrue(saved)
        coVerify(exactly = 1) { routeDao.updateRoute(any()) }
        val favSlot = slot<SavedLocation>()
        coVerify(exactly = 1) { routeDao.insertSavedLocation(capture(favSlot)) }
        assertEquals(autoStop.latitude, favSlot.captured.latitude, 1e-8)
        assertEquals(autoStop.longitude, favSlot.captured.longitude, 1e-8)
        assertEquals(300_000L, RouteRepository.extractDurationMsFromComment(favSlot.captured.comment))
        coVerify(exactly = 1) {
            routeDao.addRouteFavoriteCrossRef(RouteFavoriteCrossRef(routeId = 20, favoriteId = 88))
        }
    }

    @Test
    fun `stopActiveRoute_stationary_route_with_autoStopSummary_uses_stop_duration_instead_of_route_duration`() = runTest {
        val route = Route(id = 21, name = "Estacionaria Larga", startTime = 1_000L, isActive = true)
        val pts = listOf(
            LocationPoint(id = 1, routeId = 21, latitude = -34.60370, longitude = -58.38160, altitude = 20.0, speed = 0.0f, timestamp = 2_000L)
        )
        val autoStop = RouteRepository.AutoStopSummary(
            latitude = -34.60371,
            longitude = -58.38162,
            durationMs = 300_000L,
            timestamp = 3_600_000L
        )

        coEvery { routeDao.getRouteById(21) } returns route
        coEvery { routeDao.getLocationPointsForRoute(21) } returns pts
        coEvery { routeDao.getWaypointsForRoute(21) } returns emptyList()
        coEvery { routeDao.getAllSavedLocations() } returns emptyList()
        coEvery { routeDao.insertSavedLocation(any()) } returns 91L

        val saved = repository.stopActiveRoute(
            routeId = 21,
            distanceMeters = 5.0,
            autoStopSummary = autoStop
        )

        assertFalse(saved)
        val favSlot = slot<SavedLocation>()
        coVerify(exactly = 1) { routeDao.insertSavedLocation(capture(favSlot)) }
        assertEquals(autoStop.latitude, favSlot.captured.latitude, 1e-8)
        assertEquals(autoStop.longitude, favSlot.captured.longitude, 1e-8)
        assertEquals(300_000L, RouteRepository.extractDurationMsFromComment(favSlot.captured.comment))
        coVerify(exactly = 0) { routeDao.addRouteFavoriteCrossRef(any()) }
        coVerify(exactly = 1) { routeDao.deleteRouteById(21) }
    }

    @Test
    fun `stopActiveRoute_uses_accuracy_weighted_centroid_for_stationary_route`() = runTest {
        val route = Route(id = 14, name = "Estacionaria Ponderada", startTime = 1_000L, isActive = true)
        val pPreciso = LocationPoint(
            id = 1, routeId = 14, latitude = -34.60370, longitude = -58.38160,
            altitude = 20.0, speed = 0.0f, timestamp = 2_000L, accuracy = 2.0f
        )
        val pRuidoso = LocationPoint(
            id = 2, routeId = 14, latitude = -34.60390, longitude = -58.38180,
            altitude = 20.0, speed = 0.0f, timestamp = 8_000L, accuracy = 20.0f
        )

        coEvery { routeDao.getRouteById(14) } returns route
        coEvery { routeDao.getLocationPointsForRoute(14) } returns listOf(pPreciso, pRuidoso)
        coEvery { routeDao.getWaypointsForRoute(14) } returns emptyList()
        coEvery { routeDao.getAllSavedLocations() } returns emptyList()
        coEvery { routeDao.insertSavedLocation(any()) } returns 120L

        val saved = repository.stopActiveRoute(routeId = 14, distanceMeters = 15.0)
        assertFalse(saved)

        val favSlot = slot<SavedLocation>()
        coVerify(exactly = 1) { routeDao.insertSavedLocation(capture(favSlot)) }

        val w1 = 1.0 / 2.0
        val w2 = 1.0 / 20.0
        val expectedLat = (pPreciso.latitude * w1 + pRuidoso.latitude * w2) / (w1 + w2)
        val expectedLon = (pPreciso.longitude * w1 + pRuidoso.longitude * w2) / (w1 + w2)
        assertEquals(expectedLat, favSlot.captured.latitude, 1e-8)
        assertEquals(expectedLon, favSlot.captured.longitude, 1e-8)
    }
}
