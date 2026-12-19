package com.aistudio.localizador.location.manager

import com.aistudio.localizador.util.AppConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.*

/**
 * Gestor de estado estacionario que consolida el ruido GPS en reposo en un único
 * centroide ponderado por precisión (1 / max(accuracy, 1.0)) y suprime la persistencia
 * repetitiva hasta detectar movimiento real sostenido con histéresis.
 */
class StationaryModeManager(
    private val accuracyThresholdMeters: Float = AppConstants.Location.STATIONARY_ACCURACY_THRESHOLD_METERS,
    private val maxDriftMeters: Double = AppConstants.Location.STATIONARY_MAX_DRIFT_METERS,
    private val confirmationSamples: Int = AppConstants.Location.STATIONARY_CONFIRMATION_SAMPLES,
    private val confirmationTimeMs: Long = AppConstants.Location.STATIONARY_CONFIRMATION_TIME_MS,
    private val exitHysteresisMeters: Double = AppConstants.Location.STATIONARY_HYSTERESIS_EXIT_METERS,
    private val minSpeedMps: Double = AppConstants.Location.STATIONARY_MIN_SPEED_MPS,
    private val heartbeatSuppressMs: Long = AppConstants.Location.STATIONARY_HEARTBEAT_SUPPRESS_MS
) {

    private val _isStationary = MutableStateFlow(false)
    val isStationary: StateFlow<Boolean> = _isStationary.asStateFlow()

    private val _stationaryCenter = MutableStateFlow<Pair<Double, Double>?>(null)
    val stationaryCenter: StateFlow<Pair<Double, Double>?> = _stationaryCenter.asStateFlow()

    private var weightedLatSum: Double = 0.0
    private var weightedLonSum: Double = 0.0
    private var totalWeight: Double = 0.0
    private var candidateSampleCount: Int = 0
    private var candidateStartTimestampMs: Long? = null
    private var lastPersistedAt: Long = 0L

    /**
     * Evalúa una nueva muestra GPS y determina si debe persistirse.
     *
     * @return `true` si la muestra debe persistirse (incluyendo UNA sola vez al confirmar
     * la entrada en modo estacionario y luego tras cada ventana [heartbeatSuppressMs]),
     * o `false` si debe descartarse/suprimirse.
     */
    fun processSample(
        lat: Double,
        lon: Double,
        accuracy: Float,
        speedMps: Double,
        timestampMs: Long
    ): Boolean {
        // Descartar muestras con precisión degradada o inválida
        if (accuracy <= 0f || accuracy > accuracyThresholdMeters) {
            return false
        }

        if (_isStationary.value) {
            val center = _stationaryCenter.value
            if (center == null) {
                forceExitStationary()
                return true
            }

            val distFromCenter = haversineDistance(center.first, center.second, lat, lon)
            // Salida por histéresis: distancia >= 25m Y velocidad >= 0.3 m/s
            if (distFromCenter >= exitHysteresisMeters && speedMps >= minSpeedMps) {
                forceExitStationary()
                return true
            }

            // Supresión de heartbeats mientras continúa en reposo
            if (timestampMs - lastPersistedAt >= heartbeatSuppressMs) {
                lastPersistedAt = timestampMs
                return true
            }

            return false
        }

        // Aún no está en modo estacionario
        if (speedMps >= minSpeedMps) {
            resetCandidate()
            return true
        }

        val weight = 1.0 / max(accuracy.toDouble(), 1.0)

        if (candidateSampleCount == 0) {
            initCandidate(lat, lon, weight, timestampMs)
            return false
        }

        val currentCenterLat = weightedLatSum / totalWeight
        val currentCenterLon = weightedLonSum / totalWeight
        val drift = haversineDistance(currentCenterLat, currentCenterLon, lat, lon)

        if (drift > maxDriftMeters) {
            // La muestra excede el radio permitido de deriva con baja velocidad: reiniciar candidato
            initCandidate(lat, lon, weight, timestampMs)
            return false
        }

        weightedLatSum += lat * weight
        weightedLonSum += lon * weight
        totalWeight += weight
        candidateSampleCount++

        val startTime = candidateStartTimestampMs ?: timestampMs
        if (candidateSampleCount >= confirmationSamples &&
            (timestampMs - startTime) >= confirmationTimeMs
        ) {
            _stationaryCenter.value = Pair(
                weightedLatSum / totalWeight,
                weightedLonSum / totalWeight
            )
            _isStationary.value = true
            lastPersistedAt = timestampMs
            // Devolver true UNA sola vez para persistir el centroide consolidado
            return true
        }

        return false
    }

    /**
     * Fuerza la salida inmediata del modo estacionario y limpia todos los acumuladores.
     */
    fun forceExitStationary() {
        _isStationary.value = false
        _stationaryCenter.value = null
        lastPersistedAt = 0L
        resetCandidate()
    }

    private fun initCandidate(lat: Double, lon: Double, weight: Double, timestampMs: Long) {
        weightedLatSum = lat * weight
        weightedLonSum = lon * weight
        totalWeight = weight
        candidateSampleCount = 1
        candidateStartTimestampMs = timestampMs
    }

    private fun resetCandidate() {
        weightedLatSum = 0.0
        weightedLonSum = 0.0
        totalWeight = 0.0
        candidateSampleCount = 0
        candidateStartTimestampMs = null
    }

    private fun haversineDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }
}
