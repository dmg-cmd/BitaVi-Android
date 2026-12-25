package com.aistudio.localizador.location.manager

import android.location.Location
import android.util.Log
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.ui.GeocoderUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

class ShortStopMarkManager @Inject constructor(
    private val repository: RouteRepository,
    private val geocoderUseCase: GeocoderUseCase,
    private val onStopPersisted: () -> Unit = {}
) {

    private val stateLock = Any()
    private var timeStartedStopping: Long = 0L
    private var isShortStopDetected: Boolean = false
    private var shortStopLat: Double = 0.0
    private var shortStopLon: Double = 0.0
    private var shortStopAddress: String = ""

    internal var managerScope: CoroutineScope = CoroutineScope(Dispatchers.IO)

    fun processCinematicInput(
        location: Location,
        speedKmh: Float,
        timestamp: Long,
        shortStopDelayMs: Long = 120000L,
        stopToleranceMs: Long = 180000L,
        stopSpeedThresholdKmh: Float = 1.0f
    ) {
        var coordsToGeocode: Pair<Double, Double>? = null
        var stopToPersist: PendingStop? = null

        synchronized(stateLock) {
            if (speedKmh <= stopSpeedThresholdKmh) {
                if (!isShortStopDetected) {
                    if (timeStartedStopping == 0L) {
                        timeStartedStopping = timestamp
                    } else if (timestamp - timeStartedStopping >= shortStopDelayMs) {
                        isShortStopDetected = true
                        shortStopLat = location.latitude
                        shortStopLon = location.longitude
                        shortStopAddress = ""
                        coordsToGeocode = shortStopLat to shortStopLon
                    }
                }
            } else {
                if (isShortStopDetected && timeStartedStopping > 0L) {
                    stopToPersist = PendingStop(
                        lat = shortStopLat,
                        lon = shortStopLon,
                        durationMs = maxOf(0L, timestamp - timeStartedStopping),
                        addressHint = shortStopAddress
                    )
                }
                resetEvaluationLocked()
            }
        }

        coordsToGeocode?.let { (lat, lon) -> triggerAsyncGeocoding(lat, lon) }
        stopToPersist?.let { pending -> persistShortStopAsFavorite(pending) }
    }

    /**
     * Devuelve la dirección pre-resuelta si hay una parada corta detectada y pendiente.
     */
    fun getPendingAddressHint(): String = synchronized(stateLock) {
        if (isShortStopDetected) shortStopAddress else ""
    }

    /**
     * Persiste la parada pendiente al cerrar una ruta sin reanudar movimiento.
     * Reinicia el estado antes de suspender para garantizar idempotencia.
     */
    suspend fun flushPendingStop(
        timestamp: Long,
        centroidOverride: Pair<Double, Double>? = null,
        routeId: Int? = null
    ): SavedLocation? {
        val pending = synchronized(stateLock) {
            if (!isShortStopDetected || timeStartedStopping <= 0L) {
                resetEvaluationLocked()
                return null
            }
            val captured = PendingStop(
                lat = centroidOverride?.first ?: shortStopLat,
                lon = centroidOverride?.second ?: shortStopLon,
                durationMs = maxOf(0L, timestamp - timeStartedStopping),
                addressHint = shortStopAddress
            )
            resetEvaluationLocked()
            captured
        }

        return try {
            val saved = repository.recordOrAccumulateStopFavorite(
                latitude = pending.lat,
                longitude = pending.lon,
                durationMs = pending.durationMs,
                timestamp = timestamp,
                addressHint = pending.addressHint
            )
            if (routeId != null && saved.id > 0) {
                repository.addFavoriteToRoute(routeId, saved.id)
            }
            onStopPersisted()
            saved
        } catch (e: Exception) {
            Log.e("BitaVi_ShortStop", "Fallo al vaciar parada pendiente en favoritos: $e")
            null
        }
    }

    private fun triggerAsyncGeocoding(lat: Double, lon: Double) {
        managerScope.launch {
            try {
                val details = geocoderUseCase.fetchLocationDetails(lat, lon)
                val resolved = details?.first ?: ""
                synchronized(stateLock) {
                    if (isShortStopDetected && shortStopLat == lat && shortStopLon == lon) {
                        shortStopAddress = resolved
                    }
                }
                Log.d("BitaVi_ShortStop", """Fase I: Direccion pre-resuelta: $resolved""")
            } catch (e: Exception) {
                Log.e("BitaVi_ShortStop", "Error al geocodificar la parada", e)
                synchronized(stateLock) {
                    if (isShortStopDetected && shortStopLat == lat && shortStopLon == lon) {
                        shortStopAddress = ""
                    }
                }
            }
        }
    }

    private fun persistShortStopAsFavorite(pending: PendingStop) {
        managerScope.launch {
            try {
                repository.recordOrAccumulateStopFavorite(
                    latitude = pending.lat,
                    longitude = pending.lon,
                    durationMs = pending.durationMs,
                    addressHint = pending.addressHint
                )
                onStopPersisted()
            } catch (e: Exception) {
                Log.e("BitaVi_ShortStop", "Fallo al persistir o acumular parada en favoritos: $e")
            }
        }
    }

    fun resetEvaluation() {
        synchronized(stateLock) {
            resetEvaluationLocked()
        }
    }

    private fun resetEvaluationLocked() {
        timeStartedStopping = 0L
        isShortStopDetected = false
        shortStopLat = 0.0
        shortStopLon = 0.0
        shortStopAddress = ""
    }

    fun clearAll() {
        resetEvaluation()
    }

    private data class PendingStop(
        val lat: Double,
        val lon: Double,
        val durationMs: Long,
        val addressHint: String
    )
}
