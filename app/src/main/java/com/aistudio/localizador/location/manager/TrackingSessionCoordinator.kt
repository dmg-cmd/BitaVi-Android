package com.aistudio.localizador.location.manager

import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.location.delegate.LocationPersistenceDelegate
import com.aistudio.localizador.util.AppConstants
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Coordinador serializado de la sesión de seguimiento GPS (puro JVM).
 *
 * Protege con un único [Mutex] el acceso a `lastValidPoint`, `lastPersistedPoint`,
 * `lastComputedSpeedMps`, `filterPipeline`, `stopWindowEvaluator`, `sessionManager`
 * y las operaciones de persistencia de puntos/cierre de ruta, evitando carreras entre
 * `LocationHandlerThread` y los despachos en `Dispatchers.IO`.
 */
class TrackingSessionCoordinator(
    private val persistenceDelegate: LocationPersistenceDelegate,
    private val sessionManager: TrackingSessionManager,
    private val filterPipeline: GpsFilterPipeline,
    private val stopWindowEvaluator: StopWindowEvaluator,
    private val shortStopMarkManager: ShortStopMarkManager,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    data class GeoFix(
        val latitude: Double,
        val longitude: Double,
        val altitude: Double,
        val speed: Float,
        val accuracy: Float,
        val timestamp: Long
    )

    data class SessionStartResult(
        val totalDistanceMeters: Double,
        val restoredPoint: GeoFix?
    )

    data class FixProcessingResult(
        val passedKinematicAndPlausibility: Boolean,
        val resolvedFix: GeoFix?,
        val computedSpeedMps: Float,
        val kineticProfile: KineticProfile,
        val isStationary: Boolean,
        val isRealMovement: Boolean,
        val stopState: StopEvaluationState,
        val persisted: Boolean,
        val totalDistanceMeters: Double,
        val activeRouteId: Int?
    )

    data class SessionStopResult(
        val wasActive: Boolean,
        val routeSaved: Boolean,
        val finalDistanceMeters: Double
    )

    private val trackingMutex = Mutex()
    private var isSessionActive: Boolean = false
    private var lastValidPoint: GeoFix? = null
    private var lastPersistedPoint: GeoFix? = null
    private var lastComputedSpeedMps: Float = 0f
    private var stationaryConsolidationPersisted: Boolean = false

    suspend fun startSession(
        routeId: Int,
        initialDistanceOverride: Double? = null,
        nowMs: Long = clock()
    ): SessionStartResult = trackingMutex.withLock {
        val existingRoute = persistenceDelegate.getRouteById(routeId)
        val previousPoints = persistenceDelegate.getPreviousPoints(routeId)
        val effectiveDistance = maxOf(
            existingRoute?.distanceMeters ?: 0.0,
            initialDistanceOverride ?: 0.0
        )

        sessionManager.startSession(routeId.toLong())
        sessionManager.setInitialDistance(effectiveDistance)

        filterPipeline.reset()
        stopWindowEvaluator.reset(nowMs)
        shortStopMarkManager.resetEvaluation()
        stationaryConsolidationPersisted = false
        lastComputedSpeedMps = 0f

        if (previousPoints.isNotEmpty()) {
            val lastPoint = previousPoints.last()
            val restored = GeoFix(
                latitude = lastPoint.latitude,
                longitude = lastPoint.longitude,
                altitude = lastPoint.altitude,
                speed = lastPoint.speed,
                accuracy = lastPoint.accuracy,
                timestamp = lastPoint.timestamp
            )
            lastValidPoint = restored
            lastPersistedPoint = restored
            stopWindowEvaluator.seedOrigin(
                lat = restored.latitude,
                lon = restored.longitude,
                accuracy = restored.accuracy,
                nowMs = nowMs
            )
        } else {
            lastValidPoint = null
            lastPersistedPoint = null
        }

        isSessionActive = true
        SessionStartResult(
            totalDistanceMeters = sessionManager.getTotalDistance(),
            restoredPoint = lastValidPoint
        )
    }

    suspend fun processFix(
        fix: GeoFix,
        isTracking: Boolean,
        nowMs: Long = clock()
    ): FixProcessingResult = trackingMutex.withLock {
        val currentProfile = filterPipeline.getCurrentProfile()
        val isAeronauticTransition =
            (fix.speed > AppConstants.Location.FLIGHT_TRIGGER_SPEED_MPS) ||
                (fix.altitude > AppConstants.Location.FLIGHT_MIN_ALTITUDE_METERS)
        val maxInitialAccuracy = if (currentProfile == KineticProfile.FLIGHT || isAeronauticTransition) {
            AppConstants.Location.FLIGHT_MAX_ACCURACY_METERS
        } else {
            AppConstants.Location.MAX_POCKET_ACCURACY_METERS
        }

        // Fase 1: descartar fixes de baja precisión sin reiniciar la ventana de parada
        if (fix.accuracy <= 0f || fix.accuracy > maxInitialAccuracy) {
            return@withLock discardedResult(currentProfile)
        }

        val rawTimestamp = if (fix.timestamp > 0L) fix.timestamp else nowMs

        // Capa A: plausibilidad estadística (se invoca una única vez por fix)
        if (!filterPipeline.isAccuracyPlausible(fix.accuracy, rawTimestamp)) {
            return@withLock discardedResult(filterPipeline.getCurrentProfile())
        }

        // Fase 2: filtrado cinemático y evaluación estacionaria
        val rawBp = TrackingSessionManager.BufferPoint(
            latitude = fix.latitude,
            longitude = fix.longitude,
            accuracy = fix.accuracy,
            speed = fix.speed,
            altitude = fix.altitude,
            timestamp = rawTimestamp
        )
        val evaluation = filterPipeline.evaluateLocation(rawBp)
        if (!evaluation.passedKinematicFilter) {
            return@withLock discardedResult(evaluation.kineticProfile)
        }

        val resolvedBp = evaluation.resolvedPoint ?: rawBp
        val isStationaryState = evaluation.isStationary
        val resolvedFix = GeoFix(
            latitude = resolvedBp.latitude,
            longitude = resolvedBp.longitude,
            altitude = fix.altitude,
            speed = if (isStationaryState) 0f else fix.speed,
            accuracy = fix.accuracy,
            timestamp = rawTimestamp
        )

        val previousValid = lastValidPoint
        val computedSpeedMps = if (previousValid != null) {
            val dist = StopWindowEvaluator.haversineMeters(
                previousValid.latitude,
                previousValid.longitude,
                resolvedFix.latitude,
                resolvedFix.longitude
            )
            val deltaMs = resolvedFix.timestamp - previousValid.timestamp
            if (deltaMs > 0L) {
                (dist / (deltaMs / 1000.0)).toFloat()
            } else if (fix.speed > 0f) {
                fix.speed
            } else {
                0f
            }
        } else if (fix.speed > 0f) {
            fix.speed
        } else {
            0f
        }
        lastComputedSpeedMps = computedSpeedMps

        val classification = stopWindowEvaluator.onValidFix(
            lat = fix.latitude,
            lon = fix.longitude,
            accuracy = fix.accuracy,
            computedSpeedMps = computedSpeedMps.toDouble(),
            reportedSpeedMps = fix.speed.toDouble(),
            nowMs = nowMs,
            isStationaryState = isStationaryState,
            isAutoStopPendingFromPipeline = evaluation.isAutoStopPending
        )

        val activeRouteIdLong = sessionManager.getActiveRouteId()
        if (!isTracking || !isSessionActive || activeRouteIdLong == null) {
            if (resolvedFix.accuracy <= AppConstants.Location.MAX_POCKET_ACCURACY_METERS) {
                lastValidPoint = resolvedFix
            }
            return@withLock FixProcessingResult(
                passedKinematicAndPlausibility = true,
                resolvedFix = resolvedFix,
                computedSpeedMps = computedSpeedMps,
                kineticProfile = evaluation.kineticProfile,
                isStationary = isStationaryState,
                isRealMovement = classification.isRealMovement,
                stopState = classification.state,
                persisted = false,
                totalDistanceMeters = sessionManager.getTotalDistance(),
                activeRouteId = null
            )
        }

        val routeId = activeRouteIdLong.toInt()
        val hasRecentRealMovementWindow =
            stopWindowEvaluator.state == StopEvaluationState.MOVING &&
                (nowMs - stopWindowEvaluator.lastRealMovementTimeMs) < AppConstants.Location.STATIONARY_CONFIRMATION_TIME_MS &&
                computedSpeedMps > AppConstants.Location.AUTO_STOP_SPEED_MPS

        // Odómetro y avance de lastValidPoint (suprimidos durante quietud/deriva)
        var distanceStep = 0.0
        if (!isStationaryState) {
            val stepMeters = if (previousValid != null) {
                StopWindowEvaluator.haversineMeters(
                    previousValid.latitude,
                    previousValid.longitude,
                    resolvedFix.latitude,
                    resolvedFix.longitude
                )
            } else {
                0.0
            }

            val shouldAdvanceReference = previousValid == null ||
                classification.isRealMovement ||
                (hasRecentRealMovementWindow && stepMeters >= AppConstants.Location.MIN_DISTANCE_THRESHOLD_METERS)

            if (shouldAdvanceReference) {
                distanceStep = stepMeters
                lastValidPoint = resolvedFix
            }
        }

        if (distanceStep > 0.0) {
            sessionManager.addDistanceFromStep(distanceStep)
            val totalDist = sessionManager.getTotalDistance()
            val currentRoute = persistenceDelegate.getRouteById(routeId)
            if (currentRoute != null) {
                persistenceDelegate.updateRoute(currentRoute.copy(distanceMeters = totalDist))
            }
        }

        // Capa B: persistencia de puntos sin insertar deriva falsa ni heartbeats en reposo
        val lastPersisted = lastPersistedPoint
        val shouldPersistPoint = if (isStationaryState) {
            evaluation.shouldPersist &&
                !stationaryConsolidationPersisted &&
                stopWindowEvaluator.state != StopEvaluationState.STOP_PENDING
        } else if (evaluation.shouldPersist) {
            if (classification.isRealMovement) {
                stationaryConsolidationPersisted = false
            }
            if (lastPersisted == null) {
                true
            } else {
                val hasRecentRealMovement = classification.isRealMovement || hasRecentRealMovementWindow
                val distFromLastPersisted = StopWindowEvaluator.haversineMeters(
                    lastPersisted.latitude,
                    lastPersisted.longitude,
                    resolvedFix.latitude,
                    resolvedFix.longitude
                )
                val elapsedSinceLastPersisted = rawTimestamp - lastPersisted.timestamp
                hasRecentRealMovement && (
                    distFromLastPersisted >= AppConstants.Location.MIN_PERSIST_DISTANCE_METERS ||
                        (classification.isRealMovement && elapsedSinceLastPersisted >= AppConstants.Location.PERSIST_HEARTBEAT_INTERVAL_MS)
                    )
            }
        } else {
            false
        }

        var persisted = false
        if (shouldPersistPoint) {
            persistenceDelegate.addLocationPoint(
                routeId = routeId,
                latitude = resolvedFix.latitude,
                longitude = resolvedFix.longitude,
                altitude = resolvedFix.altitude,
                speed = if (isStationaryState) 0f else resolvedFix.speed,
                accuracy = resolvedFix.accuracy
            )
            lastPersistedPoint = resolvedFix
            persisted = true
            if (isStationaryState) {
                stationaryConsolidationPersisted = true
            }
        }

        FixProcessingResult(
            passedKinematicAndPlausibility = true,
            resolvedFix = resolvedFix,
            computedSpeedMps = computedSpeedMps,
            kineticProfile = evaluation.kineticProfile,
            isStationary = isStationaryState,
            isRealMovement = classification.isRealMovement,
            stopState = classification.state,
            persisted = persisted,
            totalDistanceMeters = sessionManager.getTotalDistance(),
            activeRouteId = routeId
        )
    }

    suspend fun evaluateAutoStopTick(
        nowMs: Long = clock()
    ): StopWindowEvaluator.AutoStopDecision? = trackingMutex.withLock {
        if (!isSessionActive || sessionManager.getActiveRouteId() == null) {
            return@withLock null
        }
        if (filterPipeline.getCurrentProfile() == KineticProfile.FLIGHT) {
            return@withLock null
        }
        stopWindowEvaluator.evaluateAutoStop(nowMs)
    }

    suspend fun stopSession(
        activityModeName: String,
        autoStopSummary: RouteRepository.AutoStopSummary? = null,
        flushShortStopOnManual: Boolean = true,
        nowMs: Long = clock()
    ): SessionStopResult = withContext(NonCancellable) {
        trackingMutex.withLock {
            val routeIdLong = sessionManager.getActiveRouteId()
            if (!isSessionActive && routeIdLong == null) {
                return@withLock SessionStopResult(
                    wasActive = false,
                    routeSaved = false,
                    finalDistanceMeters = 0.0
                )
            }

            val routeId = routeIdLong?.toInt()
            val finalDistance = sessionManager.getTotalDistance()

            // Marcar inactividad de forma atómica antes de suspender en I/O
            isSessionActive = false
            sessionManager.stopSession()

            val routeSaved = if (routeId != null) {
                if (autoStopSummary != null) {
                    val resolvedHint = autoStopSummary.addressHint.ifBlank {
                        shortStopMarkManager.getPendingAddressHint()
                    }
                    shortStopMarkManager.resetEvaluation()
                    persistenceDelegate.stopActiveRoute(
                        routeId = routeId,
                        distanceMeters = finalDistance,
                        activityMode = activityModeName,
                        autoStopSummary = autoStopSummary.copy(addressHint = resolvedHint)
                    )
                } else {
                    val saved = persistenceDelegate.stopActiveRoute(
                        routeId = routeId,
                        distanceMeters = finalDistance,
                        activityMode = activityModeName,
                        autoStopSummary = null
                    )
                    if (flushShortStopOnManual && saved) {
                        shortStopMarkManager.flushPendingStop(timestamp = nowMs, routeId = routeId)
                    }
                    shortStopMarkManager.resetEvaluation()
                    saved
                }
            } else {
                shortStopMarkManager.resetEvaluation()
                false
            }

            lastPersistedPoint = null
            lastValidPoint = null
            lastComputedSpeedMps = 0f
            stationaryConsolidationPersisted = false
            filterPipeline.reset()
            stopWindowEvaluator.reset(nowMs)

            SessionStopResult(
                wasActive = true,
                routeSaved = routeSaved,
                finalDistanceMeters = finalDistance
            )
        }
    }

    suspend fun getLastComputedSpeedMps(): Float = trackingMutex.withLock {
        lastComputedSpeedMps
    }

    suspend fun clearSessionReferences(nowMs: Long = clock()) = trackingMutex.withLock {
        isSessionActive = false
        lastValidPoint = null
        lastPersistedPoint = null
        lastComputedSpeedMps = 0f
        stationaryConsolidationPersisted = false
        filterPipeline.reset()
        stopWindowEvaluator.reset(nowMs)
        shortStopMarkManager.resetEvaluation()
    }

    private fun discardedResult(profile: KineticProfile): FixProcessingResult = FixProcessingResult(
        passedKinematicAndPlausibility = false,
        resolvedFix = null,
        computedSpeedMps = lastComputedSpeedMps,
        kineticProfile = profile,
        isStationary = filterPipeline.stationaryMode.isStationary.value,
        isRealMovement = false,
        stopState = stopWindowEvaluator.state,
        persisted = false,
        totalDistanceMeters = sessionManager.getTotalDistance(),
        activeRouteId = sessionManager.getActiveRouteId()?.toInt()
    )
}
