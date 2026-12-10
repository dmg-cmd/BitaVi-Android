package com.aistudio.localizador.domain.usecase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.repository.RouteRepository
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
        coVerify(exactly = 0) { geocoderUseCase.fetchLocationDetails(any(), any()) }
        coVerify(exactly = 0) { repository.updateSavedLocation(any()) }
    }

    @Test
    fun `cuando hay wifi actualiza el titulo solo con la direccion sin prefijo Parada`() = runTest {
        mockWifiConnected()

        val pendingStop = SavedLocation(
            id = 1,
            name = "Parada 2026-10-21 12:30",
            address = "GPS: -34.60370, -58.38160",
            latitude = -34.6037,
            longitude = -58.3816,
            iconCategory = "AUTOMATIC"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(pendingStop)
        coEvery { geocoderUseCase.fetchLocationDetails(-34.6037, -58.3816) } returns Triple(
            "Av. Corrientes 1234, CABA",
            "Argentina",
            "Buenos Aires"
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
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(ruralStop)
        coEvery { geocoderUseCase.fetchLocationDetails(-31.4, -64.18) } returns Triple(
            "GPS: -31.40000, -64.18000",
            "Argentina",
            "Capilla del Monte"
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
    fun `punto manual con nombre personalizado conserva su nombre y completa direccion ciudad y pais`() = runTest {
        mockWifiConnected()

        val manualPoint = SavedLocation(
            id = 3,
            name = "Casa de Juan",
            address = "GPS: -34.60370, -58.38160",
            latitude = -34.6037,
            longitude = -58.3816,
            country = "Desconocido",
            city = "Desconocida",
            iconCategory = "DEFAULT"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(manualPoint)
        coEvery { geocoderUseCase.fetchLocationDetails(-34.6037, -58.3816) } returns Triple(
            "Av. Santa Fe 2450, CABA",
            "Argentina",
            "Buenos Aires"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateSavedLocation(match {
                it.name == "Casa de Juan" &&
                    it.address == "Av. Santa Fe 2450, CABA" &&
                    it.city == "Buenos Aires" &&
                    it.country == "Argentina"
            })
        }
    }

    @Test
    fun `punto rapido en ruta actualiza nombre direccion ciudad y pais`() = runTest {
        mockWifiConnected()

        val quickPoint = SavedLocation(
            id = 4,
            name = "Punto en Ruta - 15:10:00",
            address = "Ubicacion en ruta (15:10:00)",
            latitude = -32.9468,
            longitude = -60.6393,
            country = "Desconocido",
            city = "Desconocida",
            iconCategory = "DEFAULT"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(quickPoint)
        coEvery { geocoderUseCase.fetchLocationDetails(-32.9468, -60.6393) } returns Triple(
            "Bv. Oroño 900, Rosario",
            "Argentina",
            "Rosario"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateSavedLocation(match {
                it.name == "Bv. Oroño 900" &&
                    it.address == "Bv. Oroño 900, Rosario" &&
                    it.city == "Rosario" &&
                    it.country == "Argentina"
            })
        }
    }

    @Test
    fun `punto con calle conocida pero lugar desconocido completa ciudad y pais manteniendo nombre y direccion`() = runTest {
        mockWifiConnected()

        val partialPoint = SavedLocation(
            id = 5,
            name = "Mirador del Lago",
            address = "Ruta 38 Km 82",
            latitude = -31.42,
            longitude = -64.49,
            country = "Desconocido",
            city = "Desconocida",
            iconCategory = "DEFAULT"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(partialPoint)
        coEvery { geocoderUseCase.fetchLocationDetails(-31.42, -64.49) } returns Triple(
            "Ruta Nacional 38, Villa Carlos Paz",
            "Argentina",
            "Villa Carlos Paz"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) {
            repository.updateSavedLocation(match {
                it.name == "Mirador del Lago" &&
                    it.address == "Ruta 38 Km 82" &&
                    it.city == "Villa Carlos Paz" &&
                    it.country == "Argentina"
            })
        }
    }

    @Test
    fun `punto ya resuelto completamente no vuelve a consultar geocodificador ni actualizar`() = runTest {
        mockWifiConnected()

        val resolvedPoint = SavedLocation(
            id = 6,
            name = "Oficina Central",
            address = "Av. 9 de Julio 1000",
            latitude = -34.60,
            longitude = -58.38,
            country = "Argentina",
            city = "Buenos Aires",
            iconCategory = "DEFAULT"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(resolvedPoint)

        val updatedCount = useCase.execute()

        assertEquals(0, updatedCount)
        coVerify(exactly = 0) { geocoderUseCase.fetchLocationDetails(any(), any()) }
        coVerify(exactly = 0) { repository.updateSavedLocation(any()) }
    }

    @Test
    fun `si se pierde el wifi a mitad del lote procesa el primero y se detiene antes del segundo`() = runTest {
        val mockNetwork = mockk<Network>()
        every { connectivityManager.activeNetwork } returns mockNetwork
        every { connectivityManager.getNetworkCapabilities(mockNetwork) } returns networkCapabilities
        every { networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returnsMany listOf(
            true, // check inicial en execute()
            true, // check antes del punto 1
            false // check antes del punto 2 -> pérdida de Wi-Fi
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
        val p2 = SavedLocation(
            id = 8,
            name = "Parada 2026-12-10 11:00",
            address = "GPS: -34.61000, -58.39000",
            latitude = -34.61,
            longitude = -58.39,
            iconCategory = "AUTOMATIC"
        )
        coEvery { repository.getAllSavedLocationsSync() } returns listOf(p1, p2)
        coEvery { geocoderUseCase.fetchLocationDetails(-34.6037, -58.3816) } returns Triple(
            "Av. Corrientes 500, CABA",
            "Argentina",
            "Buenos Aires"
        )

        val updatedCount = useCase.execute()

        assertEquals(1, updatedCount)
        coVerify(exactly = 1) { geocoderUseCase.fetchLocationDetails(-34.6037, -58.3816) }
        coVerify(exactly = 0) { geocoderUseCase.fetchLocationDetails(-34.61, -58.39) }
        coVerify(exactly = 1) { repository.updateSavedLocation(any()) }
    }
}
