package com.aistudio.localizador.location.manager

import android.location.Location
import android.util.Log
import com.aistudio.localizador.util.AppConstants
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class StationaryAnchorManager(
    private val speedThresholdMps: Double = 0.25,
    private val timeThresholdMillis: Long = 120_000L,
    private val accuracyAnchorThreshold: Float = 20f,
    private val anchorActivationDelayMs: Long = AppConstants.Location.ANCHOR_ACTIVATION_DELAY_MS,
    private val releaseDistanceMeters: Double = AppConstants.Location.ANCHOR_RELEASE_DISTANCE_METERS,
    private val accuracyThreshold: Float = AppConstants.Location.FORCE_STOP_ACCURACY_THRESHOLD_METERS
) {
    private var anchorLocation: Location? = null
    private var firstLowSpeedTimeMillis: Long? = null

    private var lastValidGpsTimestamp: Long = 0L
    private var isForcedStopTriggered: Boolean = false
    private val forceStopTimeoutMs: Long = AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS

    private var anchorLat: Double = 0.0
    private var anchorLon: Double = 0.0
    private var hasAnchor: Boolean = false
    private var candidateAnchorLat: Double? = null
    private var candidateAnchorLon: Double? = null

    fun processAnchor(currentLocation: Location): Location {
        val currentSpeed = if (currentLocation.hasSpeed()) currentLocation.speed.toDouble() else 0.0

        if (currentSpeed < speedThresholdMps) {
            if (firstLowSpeedTimeMillis == null) {
                firstLowSpeedTimeMillis = System.currentTimeMillis()
            } else {
                val durationStationary = System.currentTimeMillis() - firstLowSpeedTimeMillis!!

                if (durationStationary >= timeThresholdMillis && anchorLocation == null
                    && currentLocation.accuracy > accuracyAnchorThreshold) {
                    anchorLocation = currentLocation
                    Log.i("ANCHOR_MANAGER", "Auto-Stop: Anclaje fijado por rebote de senhal.")
                }
            }
        } else {
            if (currentSpeed > speedThresholdMps * 2) {
                firstLowSpeedTimeMillis = null
                if (anchorLocation != null) {
                    Log.i("ANCHOR_MANAGER", "Inercia rota. Anclaje liberado.")
                    reset()
                }
            }
        }

        return anchorLocation?.let { anchor ->
            Location(currentLocation).apply {
                latitude = anchor.latitude
                longitude = anchor.longitude
                speed = 0f
            }
        } ?: currentLocation
    }

    /**
     * Evalúa si la precisión se ha mantenido degradada por encima de [accuracyThreshold]
     * durante [forceStopTimeoutMs] (alineado al umbral de 5 minutos).
     *
     * Nota: En [com.aistudio.localizador.location.LocationService], el cierre por degradación
     * sostenida de señal se consolida a través del temporizador único de 5 minutos de
     * [StopWindowEvaluator], ya que Fase 1 descarta fixes con precisión > 50 m sin reiniciar
     * `lastRealMovementTimeMs`. Este método se conserva por compatibilidad de pruebas.
     */
    fun shouldForceStop(
        location: Location,
        currentTime: Long = System.currentTimeMillis()
    ): Boolean {
        if (location.accuracy <= accuracyThreshold) {
            lastValidGpsTimestamp = currentTime
            isForcedStopTriggered = false
            return false
        }

        if (lastValidGpsTimestamp == 0L) lastValidGpsTimestamp = currentTime

        val durationDegraded = currentTime - lastValidGpsTimestamp
        if (durationDegraded >= forceStopTimeoutMs && !isForcedStopTriggered) {
            isForcedStopTriggered = true
            Log.i("ANCHOR_MANAGER", "Guarda de 5min: Forzando Parada Automatica por degradacion de senhal")
            return true
        }

        return false
    }

    fun reset() {
        anchorLocation = null
        firstLowSpeedTimeMillis = null
        lastValidGpsTimestamp = 0L
        isForcedStopTriggered = false
        hasAnchor = false
        candidateAnchorLat = null
        candidateAnchorLon = null
    }

    fun processStationaryState(
        lat: Double,
        lon: Double,
        speed: Float,
        timestamp: Long = System.currentTimeMillis()
    ) {
        if (hasAnchor) {
            val distFromAnchor = haversineDistance(anchorLat, anchorLon, lat, lon)
            if (speed > speedThresholdMps * 2 || distFromAnchor >= releaseDistanceMeters) {
                hasAnchor = false
                firstLowSpeedTimeMillis = null
                candidateAnchorLat = null
                candidateAnchorLon = null
            }
            return
        }

        if (speed < speedThresholdMps) {
            val candLat = candidateAnchorLat
            val candLon = candidateAnchorLon
            if (firstLowSpeedTimeMillis == null || candLat == null || candLon == null) {
                firstLowSpeedTimeMillis = timestamp
                candidateAnchorLat = lat
                candidateAnchorLon = lon
            } else {
                val distFromCandidate = haversineDistance(candLat, candLon, lat, lon)
                if (distFromCandidate >= releaseDistanceMeters) {
                    // Desplazamiento lento acumulado: re-centrar candidato sin congelar marcha lenta
                    firstLowSpeedTimeMillis = timestamp
                    candidateAnchorLat = lat
                    candidateAnchorLon = lon
                } else if ((timestamp - firstLowSpeedTimeMillis!!) >= anchorActivationDelayMs) {
                    anchorLat = candLat
                    anchorLon = candLon
                    hasAnchor = true
                }
            }
        } else if (speed > speedThresholdMps * 2) {
            firstLowSpeedTimeMillis = null
            candidateAnchorLat = null
            candidateAnchorLon = null
            hasAnchor = false
        }
    }

    fun getResolvedCoordinate(lat: Double, lon: Double): Pair<Double, Double> {
        return if (hasAnchor) {
            Pair(anchorLat, anchorLon)
        } else {
            Pair(lat, lon)
        }
    }

    fun evaluateRelease(lat: Double, lon: Double, speed: Float): Boolean {
        return speed > speedThresholdMps * 2 ||
            (hasAnchor && haversineDistance(anchorLat, anchorLon, lat, lon) >= releaseDistanceMeters)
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
