package com.aistudio.localizador.domain.usecase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.aistudio.localizador.data.model.GeocodeQueue
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.ui.GeocodeResult
import com.aistudio.localizador.ui.GeocoderUseCase
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class WifiGeocodeFavoritesUseCaseTest {

    private val context: Context = mockk(relaxed = true)
    private val repository: RouteRepository = mockk(relaxed = true)
    private val geocoderUseCase: GeocoderUseCase = mockk()
    private val connectivityManager: ConnectivityManager = mockk(relaxed = true)
    private val networkCapabilities: NetworkCapabilities = mockk(relaxed = true)

    private lateinit var useCase: WifiGeocodeFavoritesUseCase

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.i(any<String>(), any<String>()) } returns 0
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0

        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
        coEvery { repository.getAllSavedLocationsSync() } returns emptyList()
        useCase = WifiGeocodeFavoritesUseCase(context, repository, geocoderUseCase)
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    private fun mockWifiConnected() {
        val mockNetwork = mockk<Network>()
        every { connectivityManager.activeNetwork } returns mockNetwork
        every { connectivityManager.getNetworkCapabilities(mockNetwork) } returns networkCapabilities
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns false
        every { networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true
    }

    @Test
    fun `cuando no hay wifi no intenta geocodificar ni actualiza favoritos`() = runTest {
        every { connectivityManager.activeNetwork } returns null

        val result = useCase.execute()

        assertEquals(0, result)
        coVerify(exactly = 0) { repository.updateSavedLocation(any()) }
        coVerify(exactly = 0) { geocoderUseCase.resolveLocation(any(), any(), any()) }
    }

    @Test
    fun `cuando hay solo datos moviles no intenta geocodificar ni actualiza favoritos`() = runTest {
        val mockNetwork = mockk<Network>()
        every { connectivityManager.activeNetwork } returns mockNetwork
        every { connectivityManager.getNetworkCapabilities(mockNetwork) } returns networkCapabilities
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns false
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        every { networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        val result = useCase.execute()

        assertEquals(0, result)
        coVerify(exactly = 0) { geocoderUseCase.resolveLocation(any(), any(), any()) }
        coVerify(exactly = 0) { repository.updateSavedLocation(any()) }
    }

    @Test
    fun `procesa favorito desde geocode_queue y actualiza titulo sin prefijo Parada`() = runTest {
        mockWifiConnected()

        val pendingStop = SavedLocation(
            id = 1,
            name = "Parada 2026-10-21 12:30",
            address = "GPS: -34.60370, -58.38160",
            latitude = -34.6037,
            longitude = -58.3816,
            iconCategory = "AUTOMATIC"
        )
        val queueItem = GeocodeQueue(
            id = 10L,
            entityType = GeocodeQueue.TYPE_SAVED_LOCATION,
            entityId = 1,
            latitude = -34.6037,
            longitude = -58.3816
        )
        coEvery { repository.getPendingGeocode(20) } returnsMany listOf(listOf(queueItem), emptyList())
        coEvery { repository.getSavedLocationById(1) } returns pendingStop
        coEvery { geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = true) } returns GeocodeResult(
            address = "Av. Corrientes 1234, CABA",
            city = "Buenos Aires",
            country = "Argentina"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateSavedLocation(match {
                it.name == "Av. Corrientes 1234" &&
                    it.address == "Av. Corrientes 1234, CABA" &&
                    it.city == "Buenos Aires" &&
                    it.country == "Argentina"
            })
        }
        coVerify(exactly = 1) {
            repository.markGeocodeResolved(10L, "Av. Corrientes 1234, CABA", "Buenos Aires", "Argentina", any())
        }
    }

    @Test
    fun `procesa waypoint desde geocode_queue y actualiza nombre y descripcion`() = runTest {
        mockWifiConnected()

        val wp = Waypoint(
            id = 5,
            routeId = 2,
            name = "Parada",
            description = "",
            latitude = -31.4201,
            longitude = -64.1888
        )
        val queueItem = GeocodeQueue(
            id = 20L,
            entityType = GeocodeQueue.TYPE_WAYPOINT,
            entityId = 5,
            latitude = -31.4201,
            longitude = -64.1888
        )
        coEvery { repository.getPendingGeocode(20) } returnsMany listOf(listOf(queueItem), emptyList())
        coEvery { repository.getWaypointById(5) } returns wp
        coEvery { geocoderUseCase.resolveLocation(-31.4201, -64.1888, requireWifiOnly = true) } returns GeocodeResult(
            address = "Av. Hipólito Yrigoyen 325",
            city = "Córdoba",
            country = "Argentina"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateWaypoint(match {
                it.name == "Av. Hipólito Yrigoyen 325" &&
                    it.description == "Av. Hipólito Yrigoyen 325, Córdoba, Argentina"
            })
        }
        coVerify(exactly = 1) {
            repository.markGeocodeResolved(20L, "Av. Hipólito Yrigoyen 325", "Córdoba", "Argentina", any())
        }
    }

    @Test
    fun `cuando resolveLocation devuelve null registra intento fallido y no marca como resuelto`() = runTest {
        mockWifiConnected()

        val queueItem = GeocodeQueue(
            id = 30L,
            entityType = GeocodeQueue.TYPE_SAVED_LOCATION,
            entityId = 9,
            latitude = -34.6037,
            longitude = -58.3816
        )
        coEvery { repository.getPendingGeocode(20) } returns listOf(queueItem)
        coEvery { geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = true) } returns null

        val updatedCount = useCase.execute()

        assertEquals(0, updatedCount)
        coVerify(exactly = 1) { repository.markGeocodeAttempt(30L, any(), any()) }
        coVerify(exactly = 0) { repository.markGeocodeResolved(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { repository.updateSavedLocation(any()) }
    }

    @Test
    fun `cuando esta fuera de ciudad y no hay calle coloca la localidad sin prefijo Parada`() = runTest {
        mockWifiConnected()

        val ruralStop = SavedLocation(
            id = 2,
            name = "Parada 2026-10-21 14:00",
            address = "GPS: -31.40000, -64.18000",
            latitude = -31.4,
            longitude = -64.18,
            iconCategory = "AUTOMATIC"
        )
        val queueItem = GeocodeQueue(
            id = 11L,
            entityType = GeocodeQueue.TYPE_SAVED_LOCATION,
            entityId = 2,
            latitude = -31.4,
            longitude = -64.18
        )
        coEvery { repository.getPendingGeocode(20) } returnsMany listOf(listOf(queueItem), emptyList())
        coEvery { repository.getSavedLocationById(2) } returns ruralStop
        coEvery { geocoderUseCase.resolveLocation(-31.4, -64.18, requireWifiOnly = true) } returns GeocodeResult(
            address = "",
            city = "Capilla del Monte",
            country = "Argentina"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateSavedLocation(match {
                it.name == "Capilla del Monte" &&
                    it.city == "Capilla del Monte" &&
                    it.country == "Argentina"
            })
        }
    }

    @Test
    fun `si se pierde el wifi a mitad del lote procesa el primero y se detiene antes del segundo`() = runTest {
        val mockNetwork = mockk<Network>()
        every { connectivityManager.activeNetwork } returns mockNetwork
        every { connectivityManager.getNetworkCapabilities(mockNetwork) } returns networkCapabilities
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returnsMany listOf(
            true, // check inicial en execute()
            true, // while loop
            true, // check antes del item 1
            false // check antes del item 2 -> pérdida de Wi-Fi
        )
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns false
        every { networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        val p1 = SavedLocation(
            id = 7,
            name = "Parada 2026-12-10 10:00",
            address = "GPS: -34.60370, -58.38160",
            latitude = -34.6037,
            longitude = -58.3816,
            iconCategory = "AUTOMATIC"
        )
        val q1 = GeocodeQueue(id = 71L, entityType = GeocodeQueue.TYPE_SAVED_LOCATION, entityId = 7, latitude = -34.6037, longitude = -58.3816)
        val q2 = GeocodeQueue(id = 72L, entityType = GeocodeQueue.TYPE_SAVED_LOCATION, entityId = 8, latitude = -34.61, longitude = -58.39)

        coEvery { repository.getPendingGeocode(20) } returns listOf(q1, q2)
        coEvery { repository.getSavedLocationById(7) } returns p1
        coEvery { geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = true) } returns GeocodeResult(
            address = "Av. Corrientes 500, CABA",
            city = "Buenos Aires",
            country = "Argentina"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) { geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = true) }
        coVerify(exactly = 0) { geocoderUseCase.resolveLocation(-34.61, -58.39, requireWifiOnly = true) }
        coVerify(exactly = 1) { repository.updateSavedLocation(any()) }
    }
}
