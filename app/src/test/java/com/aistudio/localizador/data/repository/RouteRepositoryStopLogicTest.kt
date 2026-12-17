package com.aistudio.localizador.data.repository

import android.util.Log
import com.aistudio.localizador.data.db.RouteDao
import com.aistudio.localizador.data.model.LocationPoint
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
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
    fun `stopActiveRoute_purges_stationary_route_with_gps_jitter_and_keeps_existing_point_untouched`() = runTest {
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

        val saved = repository.stopActiveRoute(routeId = 10, distanceMeters = 65.0)

        assertFalse("Una ruta estacionaria con jitter GPS no debe guardarse como ruta", saved)
        coVerify(exactly = 1) { routeDao.deleteWaypointsForRoute(10) }
        coVerify(exactly = 1) { routeDao.deleteLocationPointsForRoute(10) }
        coVerify(exactly = 1) { routeDao.deleteRouteById(10) }
        coVerify(exactly = 1) { routeDao.cleanOrphanedRelations() }
        coVerify(exactly = 0) { routeDao.insertSavedLocation(any()) }
        coVerify(exactly = 0) { routeDao.updateSavedLocation(any()) }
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
    fun `recordOrAccumulateStopFavorite_does_not_modify_existing_favorite_within_60m`() = runTest {
        val existingFav = SavedLocation(
            id = 77,
            name = "Oficina",
            address = "Av. Corrientes 1000",
            latitude = -34.60370,
            longitude = -58.38160,
            comment = "Comentario original intacto",
            timestamp = 12345L
        )
        coEvery { routeDao.getAllSavedLocations() } returns listOf(existingFav)

        // ~35 m al norte
        val result = repository.recordOrAccumulateStopFavorite(
            latitude = -34.60338,
            longitude = -58.38160,
            durationMs = 300_000L,
            timestamp = 999_999L
        )

        assertEquals(existingFav, result)
        coVerify(exactly = 0) { routeDao.insertSavedLocation(any()) }
        coVerify(exactly = 0) { routeDao.updateSavedLocation(any()) }
    }
}
