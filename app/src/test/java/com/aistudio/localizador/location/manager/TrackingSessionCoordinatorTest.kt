package com.aistudio.localizador.location.manager

import android.util.Log
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.location.delegate.LocationPersistenceDelegate
import com.aistudio.localizador.util.AppConstants
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class TrackingSessionCoordinatorTest {

    private val persistenceDelegate: LocationPersistenceDelegate = mockk(relaxed = true)
    private val repository: RouteRepository = mockk(relaxed = true)
    private val shortStopMarkManager: ShortStopMarkManager = mockk(relaxed = true)
    private lateinit var sessionManager: TrackingSessionManager
    private lateinit var filterPipeline: GpsFilterPipeline
    private lateinit var stopWindowEvaluator: StopWindowEvaluator
    private lateinit var coordinator: TrackingSessionCoordinator

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.i(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0

        sessionManager = TrackingSessionManager(repository)
        filterPipeline = GpsFilterPipeline(
            CinematicFilterManager(
                maxAllowedSpeedMps = AppConstants.Location.MAX_SPEED_METERS_PER_SECOND.toDouble(),
                autoStopSpeedMps = AppConstants.Location.AUTO_STOP_SPEED_MPS.toDouble()
            ),
            StationaryAnchorManager(),
            StationaryModeManager()
        )
        stopWindowEvaluator = StopWindowEvaluator()
        coordinator = TrackingSessionCoordinator(
            persistenceDelegate = persistenceDelegate,
            sessionManager = sessionManager,
            filterPipeline = filterPipeline,
            stopWindowEvaluator = stopWindowEvaluator,
            shortStopMarkManager = shortStopMarkManager
        )
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
        clearAllMocks()
    }

    @Test
    fun `fixes continuos con deriva y baja precision estando quieto no agregan puntos falsos y cierran a los 5m con duracion real de parada`() = runTest {
        val routeStart = 1_000_000L
        val stopStart = routeStart + (40 * 60_000L) // La ruta llevaba 40 min activa
        coEvery { persistenceDelegate.getRouteById(10) } returns Route(
            id = 10,
            name = "Ruta Real",
            startTime = routeStart,
            distanceMeters = 1_500.0,
            isActive = true
        )
        coEvery { persistenceDelegate.getPreviousPoints(10) } returns emptyList()
        coEvery { persistenceDelegate.stopActiveRoute(any(), any(), any(), any()) } returns true

        val persistedCount = AtomicInteger(0)
        coEvery {
            persistenceDelegate.addLocationPoint(any(), any(), any(), any(), any(), any())
        } coAnswers {
            persistedCount.incrementAndGet()
        }

        coordinator.startSession(routeId = 10, nowMs = stopStart)

        val baseLat = -34.60370
        val baseLon = -58.38160
        // Primer fix válido con speed=0.0f: StationaryModeManager lo retiene como candidato sin persistir
        val firstRes = coordinator.processFix(
            fix = TrackingSessionCoordinator.GeoFix(baseLat, baseLon, 20.0, 0.0f, 4.0f, stopStart),
            isTracking = true,
            nowMs = stopStart
        )
        assertFalse("El primer candidato en reposo (speed=0) no debe persistirse aún", firstRes.persisted)
        assertEquals(0, persistedCount.get())

        // Durante 5 minutos: deriva de 3-6 m y ráfagas de baja precisión (45-80 m)
        val driftOffsets = listOf(3.0, -4.0, 5.0, -3.5, 4.5, 2.0)
        for (i in 1..29) {
            val ts = stopStart + (i * 10_000L)
            val isBadAccuracy = (i % 4 == 0)
            val accuracy = if (isBadAccuracy) (if (i % 8 == 0) 80.0f else 45.0f) else 6.0f
            val offsetMeters = driftOffsets[i % driftOffsets.size]
            val res = coordinator.processFix(
                fix = TrackingSessionCoordinator.GeoFix(
                    latitude = baseLat + (offsetMeters / 111_195.0),
                    longitude = baseLon,
                    altitude = 20.0,
                    speed = 0.1f,
                    accuracy = accuracy,
                    timestamp = ts
                ),
                isTracking = true,
                nowMs = ts
            )
            assertFalse("No debe contarse deriva/baja precisión como movimiento real en t=$ts", res.isRealMovement)
        }

        // No debe haberse agregado ningún punto falso (a lo sumo 1 centroide consolidado)
        assertTrue(
            "Se esperaba como máximo 1 punto (centroide estacionario consolidado), se insertaron ${persistedCount.get()}",
            persistedCount.get() <= 1
        )
        assertEquals(stopStart, stopWindowEvaluator.lastRealMovementTimeMs)

        // A los 5 minutos exactos desde el inicio de la parada (NO los 45 min totales de la ruta)
        val closeTime = stopStart + AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS
        val decision = coordinator.evaluateAutoStopTick(nowMs = closeTime)
        assertNotNull("Debe confirmar cierre automático a los 5 minutos", decision)
        assertTrue(decision!!.shouldClose)
        assertTrue(decision.confirmedStill)
        assertEquals(
            "La duración enviada debe ser la de la parada (5 min), no la duración total de la ruta (45 min)",
            AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS,
            decision.stopDurationMs
        )

        val stopRes = coordinator.stopSession(
            activityModeName = "STOPPED",
            autoStopSummary = RouteRepository.AutoStopSummary(
                latitude = decision.centroidLat!!,
                longitude = decision.centroidLon!!,
                durationMs = decision.stopDurationMs,
                timestamp = closeTime
            ),
            nowMs = closeTime
        )
        assertTrue(stopRes.wasActive)
        assertTrue(stopRes.routeSaved)
        coVerify(exactly = 1) {
            persistenceDelegate.stopActiveRoute(
                routeId = 10,
                distanceMeters = any(),
                activityMode = "STOPPED",
                autoStopSummary = match { it.durationMs == AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS }
            )
        }
    }

    @Test
    fun `startSession conserva initialDistanceOverride aunque existingRoute tenga distanceMeters cero`() = runTest {
        coEvery { persistenceDelegate.getRouteById(22) } returns Route(
            id = 22,
            name = "Auto-Ruta Backfill",
            startTime = 1_000L,
            distanceMeters = 0.0,
            isActive = true
        )
        coEvery { persistenceDelegate.getPreviousPoints(22) } returns emptyList()

        val result = coordinator.startSession(
            routeId = 22,
            initialDistanceOverride = 142.5,
            nowMs = 5_000L
        )

        assertEquals(142.5, result.totalDistanceMeters, 0.001)
        assertEquals(142.5, sessionManager.getTotalDistance(), 0.001)
    }

    @Test
    fun `concurrencia al cerrar garantiza idempotencia y cero inserciones tras stopActiveRoute`() = runTest {
        coEvery { persistenceDelegate.getRouteById(33) } returns Route(
            id = 33,
            name = "Ruta Concurrente",
            startTime = 1_000L,
            distanceMeters = 0.0,
            isActive = true
        )
        coEvery { persistenceDelegate.getPreviousPoints(33) } returns emptyList()

        val stopStarted = AtomicBoolean(false)
        val insertsAfterStop = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)
        val stopEntered = CompletableDeferred<Unit>()

        coEvery {
            persistenceDelegate.addLocationPoint(any(), any(), any(), any(), any(), any())
        } coAnswers {
            if (stopStarted.get()) {
                insertsAfterStop.incrementAndGet()
            }
            delay(1)
        }
        coEvery {
            persistenceDelegate.stopActiveRoute(any(), any(), any(), any())
        } coAnswers {
            stopStarted.set(true)
            stopCalls.incrementAndGet()
            stopEntered.complete(Unit)
            delay(10)
            true
        }

        coordinator.startSession(routeId = 33, nowMs = 1_000L)

        val baseLat = -34.60370
        val baseLon = -58.38160
        val fixJobs = (0 until 50).map { i ->
            launch(Dispatchers.Default) {
                val ts = 2_000L + (i * 2_000L)
                coordinator.processFix(
                    fix = TrackingSessionCoordinator.GeoFix(
                        latitude = baseLat + (i * (8.0 / 111_195.0)),
                        longitude = baseLon,
                        altitude = 15.0,
                        speed = 4.0f,
                        accuracy = 5.0f,
                        timestamp = ts
                    ),
                    isTracking = true,
                    nowMs = ts
                )
            }
        }

        val stop1 = async(Dispatchers.Default) {
            delay(2)
            coordinator.stopSession(activityModeName = "WALKING", nowMs = 120_000L)
        }
        val stop2 = async(Dispatchers.Default) {
            delay(2)
            coordinator.stopSession(activityModeName = "WALKING", nowMs = 120_000L)
        }

        val stopResults = awaitAll(stop1, stop2)
        fixJobs.forEach { it.join() }

        assertEquals("stopActiveRoute debe ejecutarse exactamente una vez", 1, stopCalls.get())
        assertEquals(
            "Solo una de las llamadas concurrentes a stopSession debe ver la sesión activa",
            1,
            stopResults.count { it.wasActive }
        )
        assertEquals(
            "No debe insertarse ningún punto en Room después de iniciar stopActiveRoute",
            0,
            insertsAfterStop.get()
        )
    }
}
