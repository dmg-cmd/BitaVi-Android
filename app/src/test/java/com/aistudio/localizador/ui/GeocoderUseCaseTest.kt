package com.aistudio.localizador.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeocoderUseCaseTest {

    private val context: Context = mockk(relaxed = true)
    private val connectivityManager: ConnectivityManager = mockk(relaxed = true)
    private val network: Network = mockk()
    private val capabilities: NetworkCapabilities = mockk(relaxed = true)

    private lateinit var geocoderUseCase: GeocoderUseCase

    @Before
    fun setUp() {
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
        geocoderUseCase = GeocoderUseCase(context)
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun `con datos moviles sin wifi bloquea isWifiConnected y fetchAddress pero permite hasInternetConnectivity`() {
        every { connectivityManager.activeNetwork } returns network
        every { connectivityManager.getNetworkCapabilities(network) } returns capabilities
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns false
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        assertFalse(geocoderUseCase.isWifiConnected())
        assertTrue(geocoderUseCase.hasInternetConnectivity())
        assertNull(geocoderUseCase.fetchAddress(-34.6037, -58.3816))
    }

    @Test
    fun `sin red activa isWifiConnected es falso y fetchAddress y fetchLocationDetails retornan null`() {
        every { connectivityManager.activeNetwork } returns null

        assertFalse(geocoderUseCase.isWifiConnected())
        assertNull(geocoderUseCase.fetchAddress(-34.6037, -58.3816))
        assertNull(geocoderUseCase.fetchLocationDetails(-34.6037, -58.3816))
    }

    @Test
    fun `con wifi e internet sin datos moviles isWifiConnected es verdadero`() {
        every { connectivityManager.activeNetwork } returns network
        every { connectivityManager.getNetworkCapabilities(network) } returns capabilities
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns false
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        assertTrue(geocoderUseCase.isWifiConnected())
    }

    @Test
    fun `con wifi y transporte celular simultaneo isWifiConnected es falso`() {
        every { connectivityManager.activeNetwork } returns network
        every { connectivityManager.getNetworkCapabilities(network) } returns capabilities
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        assertFalse(geocoderUseCase.isWifiConnected())
        assertTrue(geocoderUseCase.hasInternetConnectivity())
    }

    @Test
    fun `con datos moviles hasInternetConnectivity es verdadero pero resolveLocation con requireWifiOnly devuelve null`() = runTest {
        every { connectivityManager.activeNetwork } returns network
        every { connectivityManager.getNetworkCapabilities(network) } returns capabilities
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns false
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns true
        every { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns true

        assertTrue(geocoderUseCase.hasInternetConnectivity())
        assertNull(geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = true))
    }

    @Test
    fun `sin red activa resolveLocation devuelve null sin fabricar Desconocido`() = runTest {
        every { connectivityManager.activeNetwork } returns null

        assertFalse(geocoderUseCase.hasInternetConnectivity())
        assertNull(geocoderUseCase.resolveLocation(-34.6037, -58.3816, requireWifiOnly = false))
    }

    @Test
    fun `coordenadas invalidas en fetchLocationDetails devuelven null`() {
        assertNull(geocoderUseCase.fetchLocationDetails(0.0, 0.0))
    }
}
