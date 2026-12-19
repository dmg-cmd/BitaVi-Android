package com.aistudio.localizador.data.repository

import android.util.Log
import com.aistudio.localizador.data.db.RouteDao
import com.aistudio.localizador.data.model.GeocodeQueue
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
import org.junit.Before
import org.junit.Test

class GeocodeQueueTest {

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
    fun `addSavedLocation encola automaticamente cuando faltan direccion ciudad o pais`() = runTest {
        coEvery { routeDao.insertSavedLocation(any()) } returns 42L
        coEvery { routeDao.enqueueGeocode(any()) } returns 1L

        val id = repository.addSavedLocation(
            name = "Parada 2026-12-19 10:00",
            address = "GPS: -34.60370, -58.38160",
            latitude = -34.6037,
            longitude = -58.3816
        )

        assertEquals(42L, id)
        coVerify(exactly = 1) {
            routeDao.enqueueGeocode(match {
                it.entityType == GeocodeQueue.TYPE_SAVED_LOCATION &&
                    it.entityId == 42 &&
                    it.latitude == -34.6037 &&
                    it.longitude == -58.3816
            })
        }
    }

    @Test
    fun `addSavedLocation no encola cuando nombre direccion ciudad y pais ya estan resueltos`() = runTest {
        coEvery { routeDao.insertSavedLocation(any()) } returns 43L

        val id = repository.addSavedLocation(
            name = "Oficina",
            address = "Av. Corrientes 1234",
            latitude = -34.6037,
            longitude = -58.3816,
            country = "Argentina",
            city = "Buenos Aires"
        )

        assertEquals(43L, id)
        coVerify(exactly = 0) { routeDao.enqueueGeocode(any()) }
    }

    @Test
    fun `addWaypoint devuelve id Long y encola cuando nombre o descripcion son genericos o vacios`() = runTest {
        coEvery { routeDao.insertWaypoint(any()) } returns 101L
        coEvery { routeDao.enqueueGeocode(any()) } returns 2L

        val id = repository.addWaypoint(
            routeId = 7,
            name = "Parada",
            description = "",
            latitude = -34.6037,
            longitude = -58.3816
        )

        assertEquals(101L, id)
        coVerify(exactly = 1) {
            routeDao.enqueueGeocode(match {
                it.entityType == GeocodeQueue.TYPE_WAYPOINT &&
                    it.entityId == 101 &&
                    it.latitude == -34.6037 &&
                    it.longitude == -58.3816
            })
        }
    }

    @Test
    fun `recordOrAccumulateStopFavorite encola nuevo favorito automatico en geocode_queue`() = runTest {
        coEvery { routeDao.getAllSavedLocations() } returns emptyList()
        coEvery { routeDao.insertSavedLocation(any()) } returns 88L
        coEvery { routeDao.enqueueGeocode(any()) } returns 3L

        val created = repository.recordOrAccumulateStopFavorite(
            latitude = -34.6037,
            longitude = -58.3816,
            durationMs = 120_000L,
            timestamp = 1_700_000_000_000L
        )

        assertEquals(88, created.id)
        coVerify(exactly = 1) {
            routeDao.enqueueGeocode(match {
                it.entityType == GeocodeQueue.TYPE_SAVED_LOCATION &&
                    it.entityId == 88
            })
        }
    }

    @Test
    fun `operaciones de cola y waypoints delegan correctamente en RouteDao`() = runTest {
        val item = GeocodeQueue(
            id = 5L,
            entityType = GeocodeQueue.TYPE_WAYPOINT,
            entityId = 10,
            latitude = -34.6,
            longitude = -58.4
        )
        val wp = Waypoint(id = 10, routeId = 1, name = "Mirador", description = "Desc", latitude = -34.6, longitude = -58.4)
        coEvery { routeDao.enqueueGeocodeBatch(listOf(item)) } returns listOf(5L)
        coEvery { routeDao.getPendingGeocode(20) } returns listOf(item)
        coEvery { routeDao.countPendingGeocode() } returns 1
        coEvery { routeDao.getWaypointById(10) } returns wp
        coEvery { routeDao.getSavedLocationById(20) } returns SavedLocation(
            id = 20, name = "Casa", latitude = -34.6, longitude = -58.4
        )

        assertEquals(listOf(5L), repository.enqueueGeocodeBatch(listOf(item)))
        assertEquals(listOf(item), repository.getPendingGeocode(20))
        assertEquals(1, repository.countPendingGeocode())
        assertEquals(wp, repository.getWaypointById(10))

        repository.updateWaypoint(wp.copy(name = "Actualizado"))
        repository.markGeocodeAttempt(5L, "Timeout", 100L)
        repository.markGeocodeResolved(5L, "Calle 1", "Buenos Aires", "Argentina", 200L)
        repository.removeFromGeocodeQueue(5L)

        coVerify(exactly = 1) { routeDao.updateWaypoint(match { it.name == "Actualizado" }) }
        coVerify(exactly = 1) { routeDao.markGeocodeAttempt(5L, "Timeout", 100L) }
        coVerify(exactly = 1) { routeDao.markGeocodeResolved(5L, "Calle 1", "Buenos Aires", "Argentina", 200L) }
        coVerify(exactly = 1) { routeDao.removeFromGeocodeQueue(5L) }
    }
}
