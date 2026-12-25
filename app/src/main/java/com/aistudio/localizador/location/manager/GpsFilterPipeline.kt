package com.aistudio.localizador.location.manager

import android.location.Location

import com.aistudio.localizador.location.manager.TrackingSessionManager.BufferPoint

class GpsFilterPipeline(
    private val cinematicFilter: CinematicFilterManager,
    private val stationaryAnchor: StationaryAnchorManager,
    val stationaryMode: StationaryModeManager = StationaryModeManager()
) {

    data class PipelineEvaluation(
        val passedKinematicFilter: Boolean,
        val shouldPersist: Boolean,
        val resolvedPoint: BufferPoint?,
        val isStationary: Boolean,
        val isAutoStopPending: Boolean,
        val computedSpeedMps: Double,
        val kineticProfile: KineticProfile
    )

    fun evaluateLocation(rawPoint: BufferPoint): PipelineEvaluation {
        val isPointValid = cinematicFilter.evaluateAndProcess(
            lat = rawPoint.latitude,
            lon = rawPoint.longitude,
            accuracy = rawPoint.accuracy,
            timestamp = rawPoint.timestamp,
            speed = rawPoint.speed,
            altitudeMeters = rawPoint.altitude
        )

        val profile = cinematicFilter.getCurrentProfile()
        if (!isPointValid) {
            return PipelineEvaluation(
                passedKinematicFilter = false,
                shouldPersist = false,
                resolvedPoint = null,
                isStationary = false,
                isAutoStopPending = cinematicFilter.isAutoStopActive(),
                computedSpeedMps = cinematicFilter.lastComputedSpeedMps,
                kineticProfile = profile
            )
        }

        val isFlight = profile == KineticProfile.FLIGHT
        var shouldPersist = true
        if (!isFlight) {
            // Usar velocidad reportada antes de entrar en reposo para no bloquear
            // la detección por jitter; si el chip reporta 0 pero hay desplazamiento
            // real (>= 1.2 m/s) o ya existe centroide estacionario, usar la calculada.
            val effectiveSpeedMps = when {
                rawPoint.speed > 0f -> rawPoint.speed.toDouble()
                stationaryMode.stationaryCenter.value != null -> cinematicFilter.lastComputedSpeedMps
                cinematicFilter.lastComputedSpeedMps >= 1.2 -> cinematicFilter.lastComputedSpeedMps
                else -> 0.0
            }
            shouldPersist = stationaryMode.processSample(
                lat = rawPoint.latitude,
                lon = rawPoint.longitude,
                accuracy = rawPoint.accuracy,
                speedMps = effectiveSpeedMps,
                timestampMs = rawPoint.timestamp
            )
        }

        if (shouldPersist) {
            stationaryAnchor.processStationaryState(
                lat = rawPoint.latitude,
                lon = rawPoint.longitude,
                speed = rawPoint.speed,
                timestamp = rawPoint.timestamp
            )
        }

        // Prioridad de coordenadas: stationaryCenter > stationaryAnchor > rawPoint
        val isCurrentlyStationary = !isFlight && stationaryMode.isStationary.value
        val stationaryCenter = stationaryMode.stationaryCenter.value
        val resolvedCoordinate = if (isCurrentlyStationary && stationaryCenter != null) {
            stationaryCenter
        } else {
            stationaryAnchor.getResolvedCoordinate(
                lat = rawPoint.latitude,
                lon = rawPoint.longitude
            )
        }

        val resolvedPoint = rawPoint.copy(
            latitude = resolvedCoordinate.first,
            longitude = resolvedCoordinate.second,
            speed = if (isCurrentlyStationary) 0f else rawPoint.speed
        )

        return PipelineEvaluation(
            passedKinematicFilter = true,
            shouldPersist = shouldPersist,
            resolvedPoint = resolvedPoint,
            isStationary = isCurrentlyStationary,
            isAutoStopPending = cinematicFilter.isAutoStopActive(),
            computedSpeedMps = cinematicFilter.lastComputedSpeedMps,
            kineticProfile = profile
        )
    }

    fun processLocation(rawPoint: BufferPoint): BufferPoint? {
        val evaluation = evaluateLocation(rawPoint)
        return if (evaluation.passedKinematicFilter && evaluation.shouldPersist) {
            evaluation.resolvedPoint
        } else {
            null
        }
    }

    fun shouldTriggerAutoStop(): Boolean = cinematicFilter.isAutoStopActive()

    fun getCurrentProfile(): KineticProfile = cinematicFilter.getCurrentProfile()

    fun reset() {
        cinematicFilter.reset()
        stationaryAnchor.reset()
        stationaryMode.forceExitStationary()
    }

    fun shouldForceStop(location: Location): Boolean = stationaryAnchor.shouldForceStop(location)

    fun isAccuracyPlausible(accuracy: Float, timestamp: Long): Boolean =
        cinematicFilter.isAccuracyPlausible(
            accuracy = accuracy,
            timestamp = timestamp,
            isFlight = cinematicFilter.getCurrentProfile() == KineticProfile.FLIGHT
        )
}
