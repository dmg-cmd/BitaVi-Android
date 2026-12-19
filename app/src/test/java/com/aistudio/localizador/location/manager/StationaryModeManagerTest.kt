package com.aistudio.localizador.location.manager

import com.aistudio.localizador.util.AppConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StationaryModeManagerTest {

    private lateinit var manager: StationaryModeManager

    @Before
    fun setUp() {
        manager = StationaryModeManager()
    }

    @Test
    fun `descarta muestras con precision mayor a 30 metros`() {
        val accepted = manager.processSample(
            lat = -34.6037,
            lon = -58.3816,
            accuracy = AppConstants.Location.STATIONARY_ACCURACY_THRESHOLD_METERS + 1.0f,
            speedMps = 0.0,
            timestampMs = 1_000L
        )

        assertFalse("Debe descartar muestras con accuracy > 30m", accepted)
        assertFalse(manager.isStationary.value)
        assertNull(manager.stationaryCenter.value)
    }

    @Test
    fun `confirma modo estacionario tras 5 muestras y 30 segundos y suprime heartbeats por 5 minutos`() {
        val latBase = -34.60370
        val lonBase = -58.38160
        // Desplazamientos de ~2-4 metros dentro del radio máximo de deriva (10m)
        val offsets = listOf(
            0.0 to 0.0,
            0.00001 to 0.00001,
            -0.00001 to 0.00001,
            0.00002 to -0.00001,
            -0.00001 to -0.00001
        )
        val accuracies = listOf(5.0f, 10.0f, 8.0f, 20.0f, 5.0f)

        var ts = 10_000L
        for (i in 0 until 4) {
            val res = manager.processSample(
                lat = latBase + offsets[i].first,
                lon = lonBase + offsets[i].second,
                accuracy = accuracies[i],
                speedMps = 0.1,
                timestampMs = ts
            )
            assertFalse("Las muestras candidatas previas a confirmar no deben persistirse", res)
            assertFalse("No debe entrar en estacionario antes de cumplir 5 muestras y 30s", manager.isStationary.value)
            ts += 8_000L
        }

        // Muestra #5 a los +32s (>= 30s): debe confirmar parada y devolver true UNA sola vez
        val confirmResult = manager.processSample(
            lat = latBase + offsets[4].first,
            lon = lonBase + offsets[4].second,
            accuracy = accuracies[4],
            speedMps = 0.05,
            timestampMs = ts
        )
        assertTrue("Al confirmar estacionario debe devolver true una sola vez para persistir el centroide", confirmResult)
        assertTrue(manager.isStationary.value)

        // Verificar cálculo exacto del centroide ponderado por 1 / max(accuracy, 1.0)
        val weights = accuracies.map { 1.0 / maxOf(it.toDouble(), 1.0) }
        val totalW = weights.sum()
        val expectedLat = offsets.indices.sumOf { (latBase + offsets[it].first) * weights[it] } / totalW
        val expectedLon = offsets.indices.sumOf { (lonBase + offsets[it].second) * weights[it] } / totalW
        val center = manager.stationaryCenter.value
        assertNotNull(center)
        assertEquals(expectedLat, center!!.first, 1e-8)
        assertEquals(expectedLon, center.second, 1e-8)

        // Siguientes muestras estáticas dentro de 5 min deben suprimirse (false)
        val suppressed1 = manager.processSample(
            lat = latBase + 0.00003,
            lon = lonBase + 0.00002,
            accuracy = 12.0f,
            speedMps = 0.0,
            timestampMs = ts + 10_000L
        )
        val suppressed2 = manager.processSample(
            lat = latBase - 0.00002,
            lon = lonBase + 0.00003,
            accuracy = 15.0f,
            speedMps = 0.1,
            timestampMs = ts + 299_000L
        )
        assertFalse("Debe suprimir muestras estáticas a los 10s", suppressed1)
        assertFalse("Debe suprimir muestras estáticas a los 299s (< 300s)", suppressed2)

        // A los 300s (5 min) permite un heartbeat
        val heartbeat = manager.processSample(
            lat = latBase,
            lon = lonBase,
            accuracy = 10.0f,
            speedMps = 0.0,
            timestampMs = ts + 300_000L
        )
        assertTrue("Debe permitir persistir heartbeat tras 5 minutos", heartbeat)
        assertTrue("El heartbeat no debe sacar del modo estacionario", manager.isStationary.value)
    }

    @Test
    fun `salida por histeresis requiere distancia mayor o igual a 25m y velocidad mayor o igual a 0_3 mps`() {
        val latBase = -34.60370
        val lonBase = -58.38160
        var ts = 0L

        // Confirmar modo estacionario
        repeat(5) {
            manager.processSample(latBase, lonBase, 5.0f, 0.0, ts)
            ts += 8_000L
        }
        assertTrue(manager.isStationary.value)

        // Salto de ~30m pero velocidad baja (0.1 m/s): NO debe salir
        val lat30m = latBase + (30.0 / 111_195.0)
        val stayBySpeed = manager.processSample(lat30m, lonBase, 10.0f, 0.1, ts)
        assertFalse("No debe salir de estacionario si speed < 0.3 m/s", stayBySpeed)
        assertTrue(manager.isStationary.value)

        // Velocidad alta (1.2 m/s) pero distancia corta (~15m): NO debe salir
        val lat15m = latBase + (15.0 / 111_195.0)
        val stayByDist = manager.processSample(lat15m, lonBase, 10.0f, 1.2, ts + 2_000L)
        assertFalse("No debe salir de estacionario si dist < 25m", stayByDist)
        assertTrue(manager.isStationary.value)

        // Distancia >= 25m (~30m) Y velocidad >= 0.3 m/s (1.2 m/s): SÍ debe salir
        val exited = manager.processSample(lat30m, lonBase, 8.0f, 1.2, ts + 4_000L)
        assertTrue("Debe salir y persistir al superar 25m con velocidad >= 0.3 m/s", exited)
        assertFalse(manager.isStationary.value)
        assertNull(manager.stationaryCenter.value)
    }

    @Test
    fun `forceExitStationary reinicia estado y centroide`() {
        var ts = 0L
        repeat(5) {
            manager.processSample(-34.60370, -58.38160, 6.0f, 0.0, ts)
            ts += 8_000L
        }
        assertTrue(manager.isStationary.value)
        assertNotNull(manager.stationaryCenter.value)

        manager.forceExitStationary()

        assertFalse(manager.isStationary.value)
        assertNull(manager.stationaryCenter.value)
    }

    @Test
    fun `velocidad real durante acumulacion reinicia candidato y retorna true`() {
        val latBase = -34.60370
        val lonBase = -58.38160

        val candidate1 = manager.processSample(latBase, lonBase, 5.0f, 0.0, 1_000L)
        assertFalse("Primera muestra candidata en reposo no debe persistirse", candidate1)

        val candidate2 = manager.processSample(latBase + 0.00001, lonBase, 6.0f, 0.1, 9_000L)
        assertFalse("Segunda muestra candidata en reposo no debe persistirse", candidate2)

        val moving = manager.processSample(latBase + 0.00020, lonBase, 6.0f, 1.0, 15_000L)
        assertTrue("Con velocidad real >= 0.3 m/s debe reiniciar candidato y persistir", moving)
        assertFalse(manager.isStationary.value)

        // Tras el reinicio, una nueva muestra lenta vuelve a actuar como candidata #1 (false)
        val afterReset = manager.processSample(latBase + 0.00021, lonBase, 6.0f, 0.0, 20_000L)
        assertFalse(afterReset)
    }
}
