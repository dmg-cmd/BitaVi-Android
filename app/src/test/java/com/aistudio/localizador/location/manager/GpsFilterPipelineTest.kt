package com.aistudio.localizador.location.manager

import com.aistudio.localizador.location.manager.TrackingSessionManager.BufferPoint
import io.mockk.clearAllMocks
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class GpsFilterPipelineTest {

    private lateinit var pipeline: GpsFilterPipeline
    private lateinit var cinematicFilter: CinematicFilterManager
    private lateinit var stationaryAnchor: StationaryAnchorManager

    @Before
    fun setUp() {
        cinematicFilter = CinematicFilterManager(
            maxAllowedSpeedMps = 50.0,
            autoStopSpeedMps = 0.5
        )
        stationaryAnchor = StationaryAnchorManager()
        pipeline = GpsFilterPipeline(cinematicFilter, stationaryAnchor)
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun `cuando ingresa un punto con velocidad aberrante el pipeline lo descarta`() {
        val t0 = 1000L
        val latBase = -34.6037
        val lonBase = -58.3816

        val p0 = BufferPoint(latBase, lonBase, 5f, 10f, 0.0, t0)
        val res0 = pipeline.processLocation(p0)
        assertNotNull("El primer punto debe establecer la semilla y ser procesado", res0)

        val t1 = t0 + 1000L
        val latAberrante = latBase + 0.1
        val pAberrante = BufferPoint(latAberrante, lonBase, 5f, 10f, 0.0, t1)

        val resAberrante = pipeline.processLocation(pAberrante)
        assertNull("El pipeline debe purgar coordenadas que violen los limites cinematicos", resAberrante)
    }

    @Test
    fun `cuando la velocidad decae sostenidamente por 3 minutos se activa el auto stop`() {
        val lat = -34.6037
        val lon = -58.3816
        var currentTimestamp = 10000L

        pipeline.processLocation(BufferPoint(lat, lon, 3f, 5.0f, 0.0, currentTimestamp))
        assertFalse("El auto-stop no debe estar activo al inicio", pipeline.shouldTriggerAutoStop())

        currentTimestamp += 1000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        assertFalse("El auto-stop no debe activarse instantaneamente", pipeline.shouldTriggerAutoStop())

        currentTimestamp += 120000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        assertFalse("El auto-stop no debe activarse a los 2 minutos", pipeline.shouldTriggerAutoStop())

        currentTimestamp += 60000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        assertTrue("El auto-stop debe activarse exactamente a los 3 minutos", pipeline.shouldTriggerAutoStop())
    }

    @Test
    fun `cuando el usuario reanuda marcha por encima del umbral se cancela el auto stop`() {
        val lat = -34.6037
        val lon = -58.3816
        var currentTimestamp = 10000L

        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        currentTimestamp += 180000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        currentTimestamp += 180000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 0.1f, 0.0, currentTimestamp))
        assertTrue(pipeline.shouldTriggerAutoStop())

        currentTimestamp += 5000L
        pipeline.processLocation(BufferPoint(lat, lon, 3f, 2.5f, 0.0, currentTimestamp))
        assertFalse("La maquina de estados debe desactivar el auto-stop si el usuario acelera", pipeline.shouldTriggerAutoStop())
    }


    @Test
    fun `drift prolongado en interiores debe congelar coordenadas`() {
        val latBase = -34.6037
        val lonBase = -58.3816
        var currentTimestamp = 1000L

        val p0 = BufferPoint(latBase, lonBase, 5f, 0.1f, 0.0, currentTimestamp)
        pipeline.processLocation(p0)

        // Permanecer estacionario >= 15_000 ms para consolidar el anclaje
        currentTimestamp += 15500L
        pipeline.processLocation(BufferPoint(latBase, lonBase, 5f, 0.05f, 0.0, currentTimestamp))

        repeat(10) { i ->
            currentTimestamp += 1000L
            val driftLat = latBase + (0.00001 * i)
            val driftLon = lonBase + (0.00001 * i)

            val driftPoint = BufferPoint(
                latitude = driftLat,
                longitude = driftLon,
                accuracy = 25f,
                speed = 0.05f,
                altitude = 0.0,
                timestamp = currentTimestamp
            )

            val result = pipeline.processLocation(driftPoint)

            if (result != null) {
                assertEquals("La latitud debe mantenerse anclada para anular la deriva", latBase, result.latitude, 0.00005)
                assertEquals("La longitud debe mantenerse anclada para anular la deriva", lonBase, result.longitude, 0.00005)
            }
        }
    }

    @Test
    fun `caminata lenta con velocidad reportada en cero avanzando mas de 15 metros no queda anclada`() {
        val latBase = -34.6037
        val lonBase = -58.3816
        var ts = 1_000L
        val stepLat = 6.0 / 111195.0 // 6 metros por muestra (< 15s por ciclo y acumulando > 15m)

        repeat(6) { idx ->
            val targetLat = latBase + (stepLat * idx)
            val res = pipeline.processLocation(
                BufferPoint(
                    latitude = targetLat,
                    longitude = lonBase,
                    accuracy = 15f,
                    speed = 0.0f,
                    altitude = 20.0,
                    timestamp = ts
                )
            )
            if (idx == 0) {
                assertNull("La primera muestra sin velocidad ni punto previo se retiene como candidata", res)
            } else {
                assertNotNull("Cada punto en caminata lenta debe procesarse", res)
                assertEquals("No debe congelar la latitud al avanzar con speed=0f", targetLat, res!!.latitude, 0.000001)
            }
            ts += 4_000L
        }
    }

    @Test
    fun `reconexion tras larga perdida de senhal no debe descartar punto valido`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        val p0 = BufferPoint(latBase, lonBase, 5f, 10f, 0.0, 1000L)
        pipeline.processLocation(p0)

        val tReconexion = 1000L + 301000L
        val latReconexion = -34.6130
        val lonReconexion = -58.3900

        val pReconexion = BufferPoint(
            latitude = latReconexion,
            longitude = lonReconexion,
            accuracy = 5f,
            speed = 10f,
            altitude = 15.0,
            timestamp = tReconexion
        )

        val result = pipeline.processLocation(pReconexion)

        assertNotNull("El punto tras cold-start prolongado debe ser procesado exitosamente", result)
        assertEquals("La latitud debe actualizarse a la nueva referencia real", latReconexion, result!!.latitude, 0.0001)
        assertEquals("La longitud debe actualizarse a la nueva referencia real", lonReconexion, result.longitude, 0.0001)
    }

    @Test
    fun `deriva urbana en reposo se suprime tras 30s y se reanuda al salir mas de 25m`() {
        val latBase = -34.60370
        val lonBase = -58.38160
        var ts = 1_000L

        // 5 muestras estáticas durante 32s -> entra en modo estacionario y devuelve el centroide
        var lastResult: BufferPoint? = null
        repeat(5) {
            lastResult = pipeline.processLocation(BufferPoint(latBase, lonBase, 5f, 0.05f, 10.0, ts))
            ts += 8_000L
        }
        assertNotNull("La muestra de confirmación debe devolverse para persistir el centroide", lastResult)
        assertTrue(pipeline.stationaryMode.isStationary.value)
        assertEquals(0f, lastResult!!.speed, 0.001f)

        // Deriva urbana de ~5m en reposo debe suprimirse (retorna null)
        val driftRes = pipeline.processLocation(
            BufferPoint(latBase + (5.0 / 111_195.0), lonBase, 12f, 0.05f, 10.0, ts)
        )
        assertNull("La deriva en reposo debe devolver null para no persistir", driftRes)

        // Movimiento real > 25m con velocidad >= 0.3 m/s debe liberar el modo estacionario
        val movedLat = latBase + (30.0 / 111_195.0)
        val exitRes = pipeline.processLocation(
            BufferPoint(movedLat, lonBase, 6f, 1.5f, 10.0, ts + 2_000L)
        )
        assertNotNull("Al salir >25m con movimiento real debe volver a persistir", exitRes)
        assertFalse(pipeline.stationaryMode.isStationary.value)
    }

}