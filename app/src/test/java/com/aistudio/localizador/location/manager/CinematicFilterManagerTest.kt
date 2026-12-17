package com.aistudio.localizador.location.manager

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CinematicFilterManagerTest {

    private lateinit var filterManager: CinematicFilterManager

    @Before
    fun setUp() {
        filterManager = CinematicFilterManager()
    }

    @After
    fun tearDown() {
    }

    @Test
    fun `cuando la velocidad calculada supera el limite de inercia el punto debe ser rechazado`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        val latSaltoAberrante = -35.9000
        val lonSaltoAberrante = -59.5000

        val esValido = filterManager.evaluateAndProcess(
            lat = latSaltoAberrante,
            lon = lonSaltoAberrante,
            accuracy = 10f,
            timestamp = 3000L,
            speed = 10f
        )

        assertFalse("El punto aberrante deberia haber sido filtrado por velocidad excesiva", esValido)
    }

    @Test
    fun `cuando la distancia y velocidad son coherentes el punto debe ser aceptado`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        val latCoherente = -34.6038
        val lonCoherente = -58.3817

        val esValido = filterManager.evaluateAndProcess(
            lat = latCoherente,
            lon = lonCoherente,
            accuracy = 5f,
            timestamp = 5000L,
            speed = 2f
        )

        assertTrue("El punto coherente dentro de limites cinematicos deberia ser aceptado", esValido)
    }

    @Test
    fun `cuando la velocidad decae sostenidamente por 3 minutos se activa el auto stop`() {
        var currentTimestamp = 10000L

        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 5f)
        assertFalse("Auto-stop no debe estar activo al inicio", filterManager.isAutoStopActive())

        currentTimestamp += 1000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        assertFalse("Auto-stop no debe activarse instantaneamente", filterManager.isAutoStopActive())

        currentTimestamp += 120000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        assertFalse("Auto-stop no debe activarse a los 2 minutos", filterManager.isAutoStopActive())

        currentTimestamp += 60000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        assertTrue("Auto-stop debe activarse a los 3 minutos exactos", filterManager.isAutoStopActive())
    }

    @Test
    fun `cuando el usuario reanuda marcha se cancela el auto stop`() {
        var currentTimestamp = 10000L

        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        currentTimestamp += 180000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        currentTimestamp += 180000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 0.1f)
        assertTrue(filterManager.isAutoStopActive())

        currentTimestamp += 5000L
        filterManager.evaluateAndProcess(-34.6037, -58.3816, 5f, currentTimestamp, 2.5f)
        assertFalse("Auto-stop debe cancelarse al reanudar marcha", filterManager.isAutoStopActive())
    }

    @Test
    fun `superando 250 kmh con altitud mayor a 100m debe activar perfil FLIGHT y aceptar puntos de jet`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        // ~500m en 2s = 250 m/s (~900 km/h) con altitud de crucero 3000m
        val latJet = latBase + (500.0 / 111195.0)
        val esValido = filterManager.evaluateAndProcess(
            lat = latJet,
            lon = lonBase,
            accuracy = 60f,
            timestamp = 3000L,
            speed = 100f,
            altitudeMeters = 3000.0
        )

        assertTrue("Un punto de jet comercial a 250 m/s debe ser aceptado en FLIGHT", esValido)
        assertEquals("El perfil debe conmutar a FLIGHT", KineticProfile.FLIGHT, filterManager.getCurrentProfile())
    }

    @Test
    fun `en perfil FLIGHT no se dispara auto stop por velocidad baja con altitud alta`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        val latJet = latBase + (500.0 / 111195.0)
        filterManager.evaluateAndProcess(latJet, lonBase, 60f, 3000L, 100f, altitudeMeters = 3000.0)
        assertEquals("El perfil debe conmutar a FLIGHT", KineticProfile.FLIGHT, filterManager.getCurrentProfile())

        // Turbulencia: velocidad instantanea baja pero a altitud de crucero -> no auto-stop
        var currentTimestamp = 5000L
        repeat(4) {
            currentTimestamp += 60000L
            filterManager.evaluateAndProcess(latJet, lonBase, 60f, currentTimestamp, 0.1f, altitudeMeters = 3000.0)
        }

        assertFalse("El auto-stop debe permanecer suprimido en perfil FLIGHT", filterManager.isAutoStopActive())
    }

    @Test
    fun `al descender bajo 200 kmh y 100m el perfil vuelve a TERRESTRIAL y vuelve a filtrar velocidades de jet`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        val latJet = latBase + (500.0 / 111195.0)
        filterManager.evaluateAndProcess(latJet, lonBase, 60f, 3000L, 100f, altitudeMeters = 3000.0)
        assertEquals("El perfil debe conmutar a FLIGHT", KineticProfile.FLIGHT, filterManager.getCurrentProfile())

        // Descenso a nivel de tierra: velocidad y altitud bajas -> regresa a TERRESTRIAL
        filterManager.evaluateAndProcess(latJet, lonBase, 5f, 6000L, 0.5f, altitudeMeters = 0.0)
        assertEquals("El perfil debe regresar a TERRESTRIAL tras aterrizar", KineticProfile.TERRESTRIAL, filterManager.getCurrentProfile())

        // Un nuevo salto de jet a nivel de tierra debe ser rechazado
        // (desde latJet, ~300m en 3s = 100 m/s > 45 -> debe purgarse)
        val latSalto = latBase + (200.0 / 111195.0)
        val esValido = filterManager.evaluateAndProcess(
            lat = latSalto,
            lon = lonBase,
            accuracy = 60f,
            timestamp = 9000L,
            speed = 100f,
            altitudeMeters = 0.0
        )

        assertFalse("Un salto de 200 m/s en TERRESTRIAL debe seguir siendo filtrado", esValido)
    }

    @Test
    fun `a nivel de tierra una velocidad de jet debe ser rechazada sin activar FLIGHT`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        val latSalto = latBase + (400.0 / 111195.0)
        val esValido = filterManager.evaluateAndProcess(
            lat = latSalto,
            lon = lonBase,
            accuracy = 60f,
            timestamp = 3000L,
            speed = 100f,
            altitudeMeters = 0.0
        )

        assertFalse("Un punto a 200 m/s sin altitud no debe activar FLIGHT y debe ser filtrado", esValido)
        assertEquals("El perfil debe permanecer TERRESTRIAL", KineticProfile.TERRESTRIAL, filterManager.getCurrentProfile())
    }

    @Test
    fun `despegue de avion con ascenso vertical conmuta inmediatamente a perfil FLIGHT`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        // Punto de despegue: 150m en 2s = 75 m/s (270 km/h) con ascenso a 45m de altitud
        val latDespegue = latBase + (150.0 / 111195.0)
        val esValido = filterManager.evaluateAndProcess(
            lat = latDespegue,
            lon = lonBase,
            accuracy = 50f,
            timestamp = 3000L,
            speed = 75f,
            altitudeMeters = 45.0
        )

        assertTrue("El punto de despegue con ascenso vertical debe ser aceptado", esValido)
        assertEquals("El perfil debe conmutar inmediatamente a FLIGHT", KineticProfile.FLIGHT, filterManager.getCurrentProfile())
    }

    @Test
    fun `desbloqueo cinematico activa FLIGHT ante aceleracion continua de vuelo sin crear lineas rectas discontinuas`() {
        val latBase = -34.6037
        val lonBase = -58.3816

        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L)

        // Primer punto a 72.5 m/s (~261 km/h) a 35m altitud
        val lat1 = latBase + (145.0 / 111195.0)
        filterManager.evaluateAndProcess(lat1, lonBase, 50f, 3000L, 72.5f, altitudeMeters = 35.0)

        // Segundo punto continuo de aceleración a 85 m/s (~306 km/h) a 80m altitud
        val lat2 = lat1 + (170.0 / 111195.0)
        val esValido = filterManager.evaluateAndProcess(lat2, lonBase, 50f, 5000L, 85f, altitudeMeters = 80.0)

        assertTrue("El desbloqueo cinemático debe aceptar el segundo punto en ascenso", esValido)
        assertEquals("El perfil debe consolidarse en FLIGHT", KineticProfile.FLIGHT, filterManager.getCurrentProfile())
    }

    @Test
    fun `valvula de escape de 30 segundos reancla referencia si el filtro estaba bloqueado por salto`() {
        val latBase = -34.6037
        val lonBase = -58.3816
        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1_000L)

        // Salto inicial aberrante rechazado (~11 km en 2 s)
        val latLejana = latBase + 0.1
        assertFalse(
            filterManager.evaluateAndProcess(latLejana, lonBase, accuracy = 10f, timestamp = 3_000L, speed = 8f)
        )

        // A los 33s (> 30_000ms desde el primer rechazo) entra una lectura coherente -> desbloquea
        val aceptado = filterManager.evaluateAndProcess(
            lat = latLejana + 0.0001,
            lon = lonBase,
            accuracy = 12f,
            timestamp = 33_000L,
            speed = 8f
        )
        assertTrue("Tras 30 s de bloqueos con lectura terrestre coherente debe re-anclar y aceptar", aceptado)
    }

    @Test
    fun `mediana adaptativa acepta tramos estables de 30m rechaza pico de 45m y se adapta gradualmente`() {
        var ts = 1_000L
        // Serie estable con precisión ~6m
        repeat(4) {
            assertTrue(filterManager.isAccuracyPlausible(6f, ts, isFlight = false))
            ts += 2_000L
        }

        // Pico súbito a 45m (supera max(6 * 2.5, 20) = 20m) -> rechazado
        assertFalse(
            "Un pico súbito a 45m tras serie de 6m debe rechazarse",
            filterManager.isAccuracyPlausible(45f, ts, isFlight = false)
        )
        ts += 2_000L

        // Nuevo filtro con lecturas estables de bolsillo ~30m -> se aceptan desde la transición adaptada
        val pocketFilter = CinematicFilterManager()
        var tsPocket = 1_000L
        repeat(5) {
            assertTrue(
                "Lecturas estables de 30m en entorno urbano deben aceptarse",
                pocketFilter.isAccuracyPlausible(30f, tsPocket, isFlight = false)
            )
            tsPocket += 2_000L
        }

        // Adaptación gradual hacia ~32m tras un bloque previo de ~10m
        val adaptiveFilter = CinematicFilterManager()
        var tsAdapt = 1_000L
        repeat(3) {
            assertTrue(adaptiveFilter.isAccuracyPlausible(10f, tsAdapt, isFlight = false))
            tsAdapt += 2_000L
        }
        // Las muestras de transición elevan la mediana hasta permitir 32m sostenidos
        adaptiveFilter.isAccuracyPlausible(24f, tsAdapt, isFlight = false)
        tsAdapt += 2_000L
        adaptiveFilter.isAccuracyPlausible(24f, tsAdapt, isFlight = false)
        tsAdapt += 2_000L
        adaptiveFilter.isAccuracyPlausible(24f, tsAdapt, isFlight = false)
        tsAdapt += 2_000L
        assertTrue(
            "Una vez que la mediana móvil sube a 24m debe aceptar lecturas de 32m",
            adaptiveFilter.isAccuracyPlausible(32f, tsAdapt, isFlight = false)
        )
    }

    @Test
    fun `velocidad de autopista o tren de 180 kmh a nivel de tierra se acepta en TERRESTRIAL sin activar FLIGHT`() {
        val latBase = -34.6037
        val lonBase = -58.3816
        filterManager.seedReferencePoint(latBase, lonBase, timestamp = 1000L, altitudeMeters = 10.0)

        // 100m en 2s = 50 m/s (180 km/h) a nivel de tierra (10m)
        val latAltaVelocidad = latBase + (100.0 / 111195.0)
        val aceptado = filterManager.evaluateAndProcess(
            lat = latAltaVelocidad,
            lon = lonBase,
            accuracy = 12f,
            timestamp = 3000L,
            speed = 50f,
            altitudeMeters = 10.0
        )

        assertTrue("Una velocidad terrestre de 180 km/h debe aceptarse dentro del nuevo límite de 250 km/h", aceptado)
        assertEquals("A 180 km/h y 10m de altitud debe permanecer en perfil TERRESTRIAL", KineticProfile.TERRESTRIAL, filterManager.getCurrentProfile())
    }
}
