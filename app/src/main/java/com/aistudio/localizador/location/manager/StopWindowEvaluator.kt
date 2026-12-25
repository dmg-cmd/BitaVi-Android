package com.aistudio.localizador.location.manager

import com.aistudio.localizador.util.AppConstants
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Estado de la ventana de detección de quietud y cierre automático de ruta.
 */
enum class StopEvaluationState {
    MOVING,
    STOP_PENDING,
    AUTO_STOP_CONFIRMED
}

/**
 * Evaluador puro JVM de la ventana de parada automática.
 *
 * Desacopla el temporizador de cierre automático (5 minutos) de cualquier señal
 * de actividad de pantalla o heartbeats GPS crudos. Solo actualiza [lastRealMovementTimeMs]
 * cuando recibe un fix válido (que ya superó Fase 1, filtro cinemático y Capa A)
 * con desplazamiento real fuera del radio de parada/precisión.
 */
class StopWindowEvaluator(
    private val inactivityThresholdMs: Long = AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS,
    private val stopPendingThresholdMs: Long = AppConstants.Location.AUTO_STOP_PENDING_THRESHOLD_MILLIS,
    private val quietRadiusMeters: Double = AppConstants.Location.STOP_QUIET_RADIUS_METERS,
    private val minMovementRadiusMeters: Double = AppConstants.Location.STATIONARY_MAX_DRIFT_METERS,
    private val autoStopSpeedMps: Double = AppConstants.Location.AUTO_STOP_SPEED_MPS.toDouble(),
    private val maxSamples: Int = AppConstants.Location.STOP_WINDOW_MAX_SAMPLES
) {

    data class StopSample(
        val latitude: Double,
        val longitude: Double,
        val accuracy: Float,
        val timestampMs: Long
    )

    data class MovementClassification(
        val isRealMovement: Boolean,
        val state: StopEvaluationState,
        val distanceFromStopOriginMeters: Double
    )

    data class AutoStopDecision(
        val shouldClose: Boolean,
        val confirmedStill: Boolean,
        val centroidLat: Double?,
        val centroidLon: Double?,
        val stopDurationMs: Long,
        val centroidDriftMeters: Double,
        val sampleCount: Int
    )

    private val stopSamples = ArrayDeque<StopSample>()
    private var stopOriginLat: Double? = null
    private var stopOriginLon: Double? = null

    var lastRealMovementTimeMs: Long = 0L
        private set

    var stopStartTimeMs: Long = 0L
        private set

    var state: StopEvaluationState = StopEvaluationState.MOVING
        private set

    val sampleCount: Int
        get() = stopSamples.size

    fun reset(nowMs: Long) {
        lastRealMovementTimeMs = nowMs
        stopStartTimeMs = nowMs
        stopOriginLat = null
        stopOriginLon = null
        stopSamples.clear()
        state = StopEvaluationState.MOVING
    }

    fun seedOrigin(lat: Double, lon: Double, accuracy: Float, nowMs: Long) {
        stopOriginLat = lat
        stopOriginLon = lon
        stopStartTimeMs = nowMs
        lastRealMovementTimeMs = nowMs
        stopSamples.clear()
        if (accuracy > 0f) {
            appendSample(StopSample(lat, lon, accuracy, nowMs))
        }
        state = StopEvaluationState.MOVING
    }

    /**
     * Evalúa un fix válido (que ya superó Fase 1, validación cinemática y plausibilidad Capa A).
     */
    fun onValidFix(
        lat: Double,
        lon: Double,
        accuracy: Float,
        computedSpeedMps: Double,
        reportedSpeedMps: Double,
        nowMs: Long,
        isStationaryState: Boolean,
        isAutoStopPendingFromPipeline: Boolean
    ): MovementClassification {
        val originLat = stopOriginLat
        val originLon = stopOriginLon

        if (originLat == null || originLon == null) {
            stopOriginLat = lat
            stopOriginLon = lon
            stopStartTimeMs = nowMs
            lastRealMovementTimeMs = nowMs
            stopSamples.clear()
            if (accuracy > 0f) {
                appendSample(StopSample(lat, lon, accuracy, nowMs))
            }
            state = StopEvaluationState.MOVING
            return MovementClassification(
                isRealMovement = false,
                state = state,
                distanceFromStopOriginMeters = 0.0
            )
        }

        val distFromOrigin = haversineMeters(originLat, originLon, lat, lon)
        val movementRadiusMeters = maxOf(
            minMovementRadiusMeters,
            minOf(accuracy.toDouble().coerceAtLeast(0.0), quietRadiusMeters)
        )

        val isRealMovement = !isStationaryState &&
            distFromOrigin >= movementRadiusMeters &&
            (computedSpeedMps > autoStopSpeedMps ||
                reportedSpeedMps > autoStopSpeedMps ||
                distFromOrigin >= quietRadiusMeters)

        if (isRealMovement) {
            lastRealMovementTimeMs = maxOf(lastRealMovementTimeMs, nowMs)
            stopOriginLat = lat
            stopOriginLon = lon
            stopStartTimeMs = nowMs
            stopSamples.clear()
            if (accuracy > 0f) {
                appendSample(StopSample(lat, lon, accuracy, nowMs))
            }
            state = StopEvaluationState.MOVING
        } else {
            if (accuracy > 0f) {
                appendSample(StopSample(lat, lon, accuracy, nowMs))
            }
            if (isAutoStopPendingFromPipeline ||
                (nowMs - lastRealMovementTimeMs) >= stopPendingThresholdMs
            ) {
                state = StopEvaluationState.STOP_PENDING
            }
        }

        return MovementClassification(
            isRealMovement = isRealMovement,
            state = state,
            distanceFromStopOriginMeters = distFromOrigin
        )
    }

    /**
     * Evalúa en cada tick del temporizador si debe transicionar a [StopEvaluationState.STOP_PENDING]
     * (3 min) o confirmar el cierre automático de la ruta (5 min).
     */
    fun evaluateAutoStop(nowMs: Long): AutoStopDecision? {
        val elapsedSinceMovement = maxOf(0L, nowMs - lastRealMovementTimeMs)
        if (elapsedSinceMovement < inactivityThresholdMs) {
            if (elapsedSinceMovement >= stopPendingThresholdMs && state == StopEvaluationState.MOVING) {
                state = StopEvaluationState.STOP_PENDING
            }
            return null
        }

        val stopDurationMs = maxOf(0L, nowMs - stopStartTimeMs)
        val originLat = stopOriginLat
        val originLon = stopOriginLon

        if (stopSamples.isEmpty() && (originLat == null || originLon == null)) {
            state = StopEvaluationState.AUTO_STOP_CONFIRMED
            return AutoStopDecision(
                shouldClose = true,
                confirmedStill = false,
                centroidLat = null,
                centroidLon = null,
                stopDurationMs = stopDurationMs,
                centroidDriftMeters = 0.0,
                sampleCount = 0
            )
        }

        val (centroidLat, centroidLon) = computeWeightedCentroid()
            ?: (originLat!! to originLon!!)
        val refLat = originLat ?: centroidLat
        val refLon = originLon ?: centroidLon
        val driftMeters = haversineMeters(refLat, refLon, centroidLat, centroidLon)

        return if (driftMeters <= quietRadiusMeters) {
            state = StopEvaluationState.AUTO_STOP_CONFIRMED
            AutoStopDecision(
                shouldClose = true,
                confirmedStill = true,
                centroidLat = centroidLat,
                centroidLon = centroidLon,
                stopDurationMs = stopDurationMs,
                centroidDriftMeters = driftMeters,
                sampleCount = stopSamples.size
            )
        } else {
            // El centroide se desplazó más allá del umbral de quietud: re-anclar y reiniciar ventana
            stopOriginLat = centroidLat
            stopOriginLon = centroidLon
            lastRealMovementTimeMs = nowMs
            stopStartTimeMs = nowMs
            stopSamples.clear()
            state = StopEvaluationState.MOVING
            null
        }
    }

    private fun computeWeightedCentroid(): Pair<Double, Double>? {
        if (stopSamples.isEmpty()) return null
        var weightedLatSum = 0.0
        var weightedLonSum = 0.0
        var totalWeight = 0.0
        for (sample in stopSamples) {
            val weight = 1.0 / maxOf(sample.accuracy.toDouble(), 1.0)
            weightedLatSum += sample.latitude * weight
            weightedLonSum += sample.longitude * weight
            totalWeight += weight
        }
        if (totalWeight <= 0.0) return null
        return (weightedLatSum / totalWeight) to (weightedLonSum / totalWeight)
    }

    private fun appendSample(sample: StopSample) {
        if (maxSamples <= 0) return
        while (stopSamples.size >= maxSamples) {
            stopSamples.removeFirst()
        }
        stopSamples.addLast(sample)
    }

    companion object {
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }
    }
}
