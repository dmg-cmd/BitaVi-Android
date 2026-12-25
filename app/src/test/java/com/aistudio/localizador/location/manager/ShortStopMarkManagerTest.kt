package com.aistudio.localizador.location.manager

import android.location.Location
import android.util.Log
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.ui.GeocoderUseCase
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ShortStopMarkManagerTest {

    private val repository: RouteRepository = mockk(relaxed = true)
    private val geocoderUseCase: GeocoderUseCase = mockk()
    private lateinit var manager: ShortStopMarkManager

    private val shortStopDelay = 120000L
    private val stopTolerance = 180000L

    @Before
    fun setUp() {
        manager = ShortStopMarkManager(repository, geocoderUseCase)
        mockkStatic(Log::class)
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.i(any<String>(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    @Test
    fun `cuando el dispositivo esta en reposo pero no supera el tiempo limite no dispara insercion`() {
        val mockLocation = mockk<Location>(relaxed = true)

        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 1000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 50000L, shortStopDelay, stopTolerance)

        coVerify(exactly = 0) { repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `cuando supera el tiempo limite y reanuda el movimiento persiste de forma exitosa`() = runTest {
        val scheduler = coroutineContext[TestCoroutineScheduler]!!
        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Gran Via 5", "Espana", "Madrid")
        val mockLocation = mockk<Location>(relaxed = true)
        every { mockLocation.latitude } returns 40.4167
        every { mockLocation.longitude } returns -3.7037

        manager.managerScope = CoroutineScope(StandardTestDispatcher(scheduler))
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 1000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 130000L, shortStopDelay, stopTolerance)

        manager.processCinematicInput(mockLocation, speedKmh = 5.0f, timestamp = 140000L, shortStopDelay, stopTolerance)

        scheduler.advanceUntilIdle()
        coVerify(exactly = 1) {
            repository.recordOrAccumulateStopFavorite(
                latitude = 40.4167,
                longitude = -3.7037,
                durationMs = any(),
                timestamp = any(),
                addressHint = any()
            )
        }
    }

    @Test
    fun `cuando se reanuda sin haber superado el tiempo limite no persiste nada`() = runTest {
        val scheduler = coroutineContext[TestCoroutineScheduler]!!
        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Gran Via 5", "Espana", "Madrid")
        val mockLocation = mockk<Location>(relaxed = true)
        every { mockLocation.latitude } returns 40.4167
        every { mockLocation.longitude } returns -3.7037

        manager.managerScope = CoroutineScope(StandardTestDispatcher(scheduler))
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 1000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(mockLocation, speedKmh = 5.0f, timestamp = 50000L, shortStopDelay, stopTolerance)

        scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `resetEvaluation limpia el estado interno`() = runTest {
        val scheduler = coroutineContext[TestCoroutineScheduler]!!
        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Gran Via 5", "Espana", "Madrid")
        val mockLocation = mockk<Location>(relaxed = true)
        every { mockLocation.latitude } returns 40.4167
        every { mockLocation.longitude } returns -3.7037

        manager.managerScope = CoroutineScope(StandardTestDispatcher(scheduler))
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 1000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 130000L, shortStopDelay, stopTolerance)

        manager.resetEvaluation()

        manager.processCinematicInput(mockLocation, speedKmh = 5.0f, timestamp = 140000L, shortStopDelay, stopTolerance)

        scheduler.advanceUntilIdle()
        coVerify(exactly = 0) { repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `flushPendingStop persiste parada pendiente sin reanudar y es idempotente`() = runTest {
        val scheduler = coroutineContext[TestCoroutineScheduler]!!
        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Av. Reforma 100", "Mexico", "CDMX")
        val savedFav = SavedLocation(
            id = 42,
            name = "Av. Reforma 100",
            latitude = 19.4326,
            longitude = -99.1332
        )
        coEvery {
            repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any())
        } returns savedFav

        val mockLocation = mockk<Location>(relaxed = true)
        every { mockLocation.latitude } returns 19.4300
        every { mockLocation.longitude } returns -99.1300

        manager.managerScope = CoroutineScope(StandardTestDispatcher(scheduler))
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 1_000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(mockLocation, speedKmh = 0.0f, timestamp = 130_000L, shortStopDelay, stopTolerance)
        scheduler.advanceUntilIdle()

        val firstFlush = manager.flushPendingStop(
            timestamp = 301_000L,
            centroidOverride = 19.4326 to -99.1332,
            routeId = 7
        )
        assertNotNull(firstFlush)
        assertEquals(42, firstFlush!!.id)
        coVerify(exactly = 1) {
            repository.recordOrAccumulateStopFavorite(
                latitude = 19.4326,
                longitude = -99.1332,
                durationMs = 300_000L,
                timestamp = 301_000L,
                addressHint = "Av. Reforma 100"
            )
        }
        coVerify(exactly = 1) { repository.addFavoriteToRoute(7, 42) }

        // Segundo flush y movimiento posterior no deben persistir de nuevo
        val secondFlush = manager.flushPendingStop(timestamp = 350_000L, routeId = 7)
        assertNull(secondFlush)
        manager.processCinematicInput(mockLocation, speedKmh = 10.0f, timestamp = 360_000L, shortStopDelay, stopTolerance)
        scheduler.advanceUntilIdle()
        coVerify(exactly = 1) { repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `parada detectada en ruta previa no se arrastra tras resetEvaluation al iniciar nueva ruta`() = runTest {
        val scheduler = coroutineContext[TestCoroutineScheduler]!!
        coEvery { geocoderUseCase.fetchLocationDetails(any(), any()) } returns Triple("Calle 1", "Argentina", "CABA")
        val locRuta1 = mockk<Location>(relaxed = true)
        every { locRuta1.latitude } returns -34.6037
        every { locRuta1.longitude } returns -58.3816

        manager.managerScope = CoroutineScope(StandardTestDispatcher(scheduler))
        manager.processCinematicInput(locRuta1, speedKmh = 0.0f, timestamp = 1_000L, shortStopDelay, stopTolerance)
        manager.processCinematicInput(locRuta1, speedKmh = 0.0f, timestamp = 150_000L, shortStopDelay, stopTolerance)
        scheduler.advanceUntilIdle()

        // Fin de ruta 1 / inicio de ruta 2
        manager.resetEvaluation()

        val locRuta2 = mockk<Location>(relaxed = true)
        every { locRuta2.latitude } returns -34.7000
        every { locRuta2.longitude } returns -58.4000
        val flushed = manager.flushPendingStop(timestamp = 200_000L, routeId = 2)
        assertNull(flushed)
        manager.processCinematicInput(locRuta2, speedKmh = 6.0f, timestamp = 210_000L, shortStopDelay, stopTolerance)
        scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { repository.recordOrAccumulateStopFavorite(any(), any(), any(), any(), any()) }
    }
}
