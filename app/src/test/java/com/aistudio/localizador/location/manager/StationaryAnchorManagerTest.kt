package com.aistudio.localizador.location.manager

import android.location.Location
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StationaryAnchorManagerTest {

    private lateinit var anchorManager: StationaryAnchorManager

    @Before
    fun setUp() {
        anchorManager = StationaryAnchorManager()
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun `un solo punto con velocidad baja no debe congelar inmediatamente la posicion`() {
        val latFija = -34.6037
        val lonFija = -58.3816

        anchorManager.processStationaryState(latFija, lonFija, speed = 0.1f, timestamp = 1_000L)

        val latSiguiente = -34.6038
        val lonSiguiente = -58.3817
        val resuelta = anchorManager.getResolvedCoordinate(latSiguiente, lonSiguiente)

        assertEquals(latSiguiente, resuelta.first, 0.00001)
        assertEquals(lonSiguiente, resuelta.second, 0.00001)
    }

    @Test
    fun `cuando la velocidad baja se sostiene por 15 segundos dentro de 15 metros se congela la posicion`() {
        val latFija = -34.6037
        val lonFija = -58.3816

        anchorManager.processStationaryState(latFija, lonFija, speed = 0.1f, timestamp = 1_000L)
        anchorManager.processStationaryState(latFija + 0.00002, lonFija, speed = 0.1f, timestamp = 16_500L)

        val latDrift = -34.60375
        val lonDrift = -58.38165
        val coordenadaProcesada = anchorManager.getResolvedCoordinate(latDrift, lonDrift)

        assertEquals("La latitud procesada debe retornar la de anclaje tras 15s", latFija, coordenadaProcesada.first, 0.00001)
        assertEquals("La longitud procesada debe retornar la de anclaje tras 15s", lonFija, coordenadaProcesada.second, 0.00001)
    }

    @Test
    fun `al desplazarse mas de 15 metros el anclaje debe liberarse incluso con velocidad cero`() {
        val latFija = -34.6037
        val lonFija = -58.3816
        anchorManager.processStationaryState(latFija, lonFija, speed = 0.0f, timestamp = 1_000L)
        anchorManager.processStationaryState(latFija, lonFija, speed = 0.0f, timestamp = 17_000L)

        val latLejana = latFija + (20.0 / 111195.0)
        assertTrue(
            "evaluateRelease debe liberar el ancla al superar 15m aunque speed == 0f",
            anchorManager.evaluateRelease(latLejana, lonFija, speed = 0.0f)
        )

        anchorManager.processStationaryState(latLejana, lonFija, speed = 0.0f, timestamp = 20_000L)
        val resuelta = anchorManager.getResolvedCoordinate(latLejana, lonFija)
        assertEquals(latLejana, resuelta.first, 0.00001)
        assertEquals(lonFija, resuelta.second, 0.00001)
    }

    @Test
    fun `when moving fast el anclaje debe liberarse por velocidad`() {
        val latFija = -34.6037
        val lonFija = -58.3816
        anchorManager.processStationaryState(latFija, lonFija, speed = 0.1f, timestamp = 1_000L)
        anchorManager.processStationaryState(latFija, lonFija, speed = 0.1f, timestamp = 17_000L)

        assertTrue(anchorManager.evaluateRelease(latFija, lonFija, speed = 4.5f))
    }

    @Test
    fun `shouldForceStop no dispara parada con precision de 35m dentro del techo de bolsillo`() {
        val loc = mockk<Location>()
        every { loc.accuracy } returns 35f

        assertFalse("Precision de 35m <= 50m no debe disparar forceStop", anchorManager.shouldForceStop(loc))
    }
}