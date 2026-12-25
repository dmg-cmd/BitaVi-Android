package com.aistudio.localizador.location.manager

import com.aistudio.localizador.util.AppConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StopWindowEvaluatorTest {

    private lateinit var evaluator: StopWindowEvaluator

    @Before
    fun setUp() {
        evaluator = StopWindowEvaluator()
    }

    @Test
    fun `deriva en reposo no reinicia lastRealMovementTime, pasa a STOP_PENDING a 3m y confirma a 5m con centroide ponderado`() {
        val t0 = 1_000_000L
        evaluator.reset(t0)

        val baseLat = -34.60370
        val baseLon = -58.38160
        // Muestra inicial precisa
        val first = evaluator.onValidFix(
            lat = baseLat,
            lon = baseLon,
            accuracy = 2.0f,
            computedSpeedMps = 0.0,
            reportedSpeedMps = 0.0,
            nowMs = t0,
            isStationaryState = false,
            isAutoStopPendingFromPipeline = false
        )
        assertFalse(first.isRealMovement)
        assertEquals(t0, evaluator.lastRealMovementTimeMs)

        // Deriva de ~3 m y precisión variable (no debe reiniciar lastRealMovementTime)
        val drift1Lat = baseLat + (3.0 / 111_195.0)
        val drift2Lat = baseLat - (4.0 / 111_195.0)
        val samples = listOf(
            Triple(drift1Lat, 20.0f, t0 + 60_000L),
            Triple(drift2Lat, 10.0f, t0 + 180_000L),
            Triple(drift1Lat, 4.0f, t0 + 240_000L)
        )

        for ((lat, acc, ts) in samples) {
            val res = evaluator.onValidFix(
                lat = lat,
                lon = baseLon,
                accuracy = acc,
                computedSpeedMps = 0.1,
                reportedSpeedMps = 0.0,
                nowMs = ts,
                isStationaryState = false,
                isAutoStopPendingFromPipeline = false
            )
            assertFalse("Deriva dentro de radio no debe contarse como movimiento real", res.isRealMovement)
            assertEquals("lastRealMovementTimeMs no debe reiniciarse", t0, evaluator.lastRealMovementTimeMs)
        }

        // A los 3 minutos debe estar en STOP_PENDING
        assertEquals(StopEvaluationState.STOP_PENDING, evaluator.state)
        assertNull("No debe cerrar antes de los 5 minutos", evaluator.evaluateAutoStop(t0 + 299_000L))

        // A los 5 minutos exactos confirma quietud con centroide ponderado 1 / max(accuracy, 1.0)
        val tClose = t0 + AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS
        val decision = evaluator.evaluateAutoStop(tClose)
        assertNotNull(decision)
        assertTrue(decision!!.shouldClose)
        assertTrue(decision.confirmedStill)
        assertEquals(AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS, decision.stopDurationMs)
        assertEquals(4, decision.sampleCount)
        assertEquals(StopEvaluationState.AUTO_STOP_CONFIRMED, evaluator.state)

        val expectedWeights = listOf(1.0 / 2.0, 1.0 / 20.0, 1.0 / 10.0, 1.0 / 4.0)
        val expectedLats = listOf(baseLat, drift1Lat, drift2Lat, drift1Lat)
        val totalW = expectedWeights.sum()
        val expectedCentroidLat = expectedLats.indices.sumOf { expectedLats[it] * expectedWeights[it] } / totalW
        assertEquals(expectedCentroidLat, decision.centroidLat!!, 1e-8)
        assertEquals(baseLon, decision.centroidLon!!, 1e-8)
    }

    @Test
    fun `caminata lenta con pasos acumulados mayores a 10m reinicia lastRealMovementTime y no cierra ruta`() {
        val t0 = 500_000L
        evaluator.reset(t0)

        val baseLat = -34.60370
        val lon = -58.38160
        // Paso de 2.4 m cada 2 s (~1.2 m/s): en 6 pasos supera los 10 m acumulados
        val stepLat = 2.4 / 111_195.0
        var sawRealMovement = false
        for (i in 0..8) {
            val ts = t0 + (i * 2_000L)
            val res = evaluator.onValidFix(
                lat = baseLat + (stepLat * i),
                lon = lon,
                accuracy = 5.0f,
                computedSpeedMps = 1.2,
                reportedSpeedMps = 1.2,
                nowMs = ts,
                isStationaryState = false,
                isAutoStopPendingFromPipeline = false
            )
            if (res.isRealMovement) sawRealMovement = true
        }

        assertTrue("La caminata acumulada > 10m debe actualizar lastRealMovementTime", sawRealMovement)
        assertTrue(evaluator.lastRealMovementTimeMs > t0)
        assertEquals(StopEvaluationState.MOVING, evaluator.state)
        assertNull(evaluator.evaluateAutoStop(t0 + AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS))
    }

    @Test
    fun `si el centroide supera 25m del origen de parada no confirma quietud y re-ancla ventana`() {
        val t0 = 100_000L
        evaluator.reset(t0)

        val originLat = -34.60370
        val lon = -58.38160
        // Semilla de baja precisión (30m) seguida de muestras muy precisas desplazadas ~30m
        evaluator.seedOrigin(originLat, lon, accuracy = 30.0f, nowMs = t0)
        val shiftedLat = originLat + (30.0 / 111_195.0)
        repeat(5) { idx ->
            evaluator.onValidFix(
                lat = shiftedLat,
                lon = lon,
                accuracy = 2.0f,
                computedSpeedMps = 0.0,
                reportedSpeedMps = 0.0,
                nowMs = t0 + (idx + 1) * 10_000L,
                isStationaryState = true,
                isAutoStopPendingFromPipeline = false
            )
        }

        val tClose = t0 + AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS
        val decision = evaluator.evaluateAutoStop(tClose)
        assertNull("Con deriva de centroide > 25m no debe confirmar quietud ni cerrar", decision)
        assertEquals(StopEvaluationState.MOVING, evaluator.state)
        assertEquals(tClose, evaluator.lastRealMovementTimeMs)
    }

    @Test
    fun `isAutoStopPendingFromPipeline transiciona inmediatamente a STOP_PENDING sin reiniciar reloj`() {
        val t0 = 1_000L
        evaluator.reset(t0)
        evaluator.seedOrigin(-34.60370, -58.38160, accuracy = 5.0f, nowMs = t0)

        val res = evaluator.onValidFix(
            lat = -34.60371,
            lon = -58.38160,
            accuracy = 5.0f,
            computedSpeedMps = 0.0,
            reportedSpeedMps = 0.0,
            nowMs = t0 + 180_000L,
            isStationaryState = true,
            isAutoStopPendingFromPipeline = true
        )

        assertFalse(res.isRealMovement)
        assertEquals(StopEvaluationState.STOP_PENDING, res.state)
        assertEquals(t0, evaluator.lastRealMovementTimeMs)
    }
}
