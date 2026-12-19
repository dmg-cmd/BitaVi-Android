package com.aistudio.localizador.domain.usecase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.aistudio.localizador.data.model.GeocodeQueue
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import com.aistudio.localizador.data.repository.RouteRepository
import com.aistudio.localizador.ui.GeocodeResult
import com.aistudio.localizador.ui.GeocoderUseCase
import com.aistudio.localizador.util.AppConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

class WifiGeocodeFavoritesUseCase(
    private val context: Context,
    private val repository: RouteRepository,
    private val geocoderUseCase: GeocoderUseCase
) {

    private val executionMutex = Mutex()

    companion object {
        private const val TAG = "WifiGeocodeFavs"
        private const val GEOCODE_DELAY_MS = 1000L
        private const val BATCH_SIZE = 20
        private val STOP_NAME_REGEX = Regex("""^Parada\s+\d{4}.*""")
    }

    fun isWifiConnected(): Boolean {
        return try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNetwork = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false

            val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            val isCellular = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            isWifi && !isCellular && hasInternet
        } catch (e: Exception) {
            Log.e(TAG, "Error al comprobar estado de red Wi-Fi: ${e.message}")
            false
        }
    }

    internal fun hasGenericName(fav: SavedLocation): Boolean {
        return fav.name.isBlank() ||
            fav.name.matches(STOP_NAME_REGEX) ||
            fav.name.startsWith("Parada 20") ||
            (fav.iconCategory == "AUTOMATIC" && fav.name.startsWith("Parada", ignoreCase = true)) ||
            fav.name.startsWith("Punto en Ruta", ignoreCase = true) ||
            fav.name.startsWith("GPS:", ignoreCase = true) ||
            fav.name.equals("Desconocido", ignoreCase = true) ||
            fav.name.equals("Desconocida", ignoreCase = true)
    }

    internal fun hasUnresolvedAddress(fav: SavedLocation): Boolean {
        return fav.address.isBlank() ||
            fav.address.startsWith("GPS:", ignoreCase = true) ||
            fav.address.contains("Desconocid", ignoreCase = true) ||
            fav.address.startsWith("Ubicacion en ruta", ignoreCase = true) ||
            fav.address.startsWith("Ubicación en ruta", ignoreCase = true) ||
            fav.address.startsWith("Sin dirección", ignoreCase = true) ||
            fav.address.startsWith("Sin direccion", ignoreCase = true)
    }

    internal fun hasUnresolvedCountry(fav: SavedLocation): Boolean {
        return fav.country.isBlank() ||
            fav.country.equals("Desconocido", ignoreCase = true) ||
            fav.country.equals("Sin País", ignoreCase = true) ||
            fav.country.equals("Sin Pais", ignoreCase = true)
    }

    internal fun hasUnresolvedCity(fav: SavedLocation): Boolean {
        return fav.city.isBlank() ||
            fav.city.equals("Desconocida", ignoreCase = true) ||
            fav.city.equals("Desconocido", ignoreCase = true) ||
            fav.city.equals("General", ignoreCase = true)
    }

    internal fun isPendingGeocode(fav: SavedLocation): Boolean {
        if (!AppConstants.Geofencing.isWithinBounds(fav.latitude, fav.longitude)) {
            return false
        }
        return hasGenericName(fav) ||
            hasUnresolvedAddress(fav) ||
            hasUnresolvedCountry(fav) ||
            hasUnresolvedCity(fav)
    }

    suspend fun hasPendingLocations(): Boolean = withContext(Dispatchers.IO) {
        repository.countPendingGeocode() > 0 ||
            repository.getAllSavedLocationsSync().any { isPendingGeocode(it) }
    }

    internal fun hasGenericWaypointName(wp: Waypoint): Boolean {
        return wp.name.isBlank() ||
            wp.name.matches(STOP_NAME_REGEX) ||
            wp.name.startsWith("Parada", ignoreCase = true) ||
            wp.name.startsWith("Waypoint", ignoreCase = true) ||
            wp.name.startsWith("Punto", ignoreCase = true) ||
            wp.name.startsWith("GPS:", ignoreCase = true) ||
            wp.name.contains("Desconocid", ignoreCase = true)
    }

    private fun isValidResolvedValue(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return !value.startsWith("GPS:", ignoreCase = true) &&
            !value.contains("Desconocid", ignoreCase = true)
    }

    suspend fun execute(): Int = withContext(Dispatchers.IO) {
        if (!isWifiConnected()) {
            Log.d(TAG, "Omitiendo resolución de direcciones: no hay conexión Wi-Fi exclusiva con Internet.")
            return@withContext 0
        }

        if (!executionMutex.tryLock()) {
            Log.d(TAG, "Geocodificación Wi-Fi ya en ejecución; omitiendo llamada concurrente.")
            return@withContext 0
        }

        try {
            // Sincronización legacy: encolar favoritos preexistentes sin resolver
            val legacyPending = repository.getAllSavedLocationsSync()
                .filter { isPendingGeocode(it) }
                .map { fav ->
                    GeocodeQueue(
                        entityType = GeocodeQueue.TYPE_SAVED_LOCATION,
                        entityId = fav.id,
                        latitude = fav.latitude,
                        longitude = fav.longitude
                    )
                }
            if (legacyPending.isNotEmpty()) {
                repository.enqueueGeocodeBatch(legacyPending)
            }

            var updatedCount = 0
            val attemptedIds = HashSet<Long>()

            while (isWifiConnected()) {
                val batch = repository.getPendingGeocode(BATCH_SIZE)
                    .filter { it.id !in attemptedIds }
                if (batch.isEmpty()) {
                    if (attemptedIds.isEmpty()) {
                        Log.d(TAG, "No hay puntos pendientes en geocode_queue.")
                    }
                    break
                }

                Log.i(TAG, "Procesando lote de ${batch.size} elementos pendientes en geocode_queue.")

                for ((index, item) in batch.withIndex()) {
                    if (!isWifiConnected()) {
                        Log.w(TAG, "Interrupción de Wi-Fi durante la geocodificación. Deteniendo proceso.")
                        break
                    }

                    attemptedIds.add(item.id)

                    try {
                        val result = geocoderUseCase.resolveLocation(
                            lat = item.latitude,
                            lon = item.longitude,
                            requireWifiOnly = true
                        )

                        if (result == null) {
                            repository.markGeocodeAttempt(item.id, "Sin respuesta de geocodificación")
                            Log.w(
                                TAG,
                                "Sin resultado para ${item.entityType} #${item.entityId}; permanece pendiente en cola."
                            )
                        } else {
                            when (item.entityType) {
                                GeocodeQueue.TYPE_SAVED_LOCATION -> {
                                    if (resolveSavedLocation(item, result)) {
                                        updatedCount++
                                    }
                                }
                                GeocodeQueue.TYPE_WAYPOINT -> {
                                    if (resolveWaypoint(item, result)) {
                                        updatedCount++
                                    }
                                }
                                else -> {
                                    Log.w(TAG, "Tipo de entidad desconocido en cola: ${item.entityType}; eliminando ítem #${item.id}.")
                                    repository.removeFromGeocodeQueue(item.id)
                                }
                            }
                        }

                        if (index < batch.lastIndex) {
                            delay(GEOCODE_DELAY_MS)
                        }
                    } catch (e: Exception) {
                        repository.markGeocodeAttempt(item.id, e.message ?: "Error inesperado")
                        Log.e(TAG, "Error geocodificando ${item.entityType} #${item.entityId}: ${e.message}")
                    }
                }
            }

            Log.i(TAG, "Geocodificación Wi-Fi completada: $updatedCount puntos actualizados.")
            return@withContext updatedCount
        } finally {
            executionMutex.unlock()
        }
    }

    private suspend fun resolveSavedLocation(item: GeocodeQueue, result: GeocodeResult): Boolean {
        val fav = repository.getSavedLocationById(item.entityId)
        if (fav == null) {
            repository.removeFromGeocodeQueue(item.id)
            return false
        }

        val fullAddress = result.address.trim()
        val city = result.city.trim()
        val country = result.country.trim()

        val isResolvedAddress = isValidResolvedValue(fullAddress)
        val isResolvedCity = isValidResolvedValue(city)
        val isResolvedCountry = isValidResolvedValue(country)

        if (!isResolvedAddress && !isResolvedCity && !isResolvedCountry) {
            repository.markGeocodeAttempt(item.id, "Datos insuficientes")
            return false
        }

        val resolvedTitle: String? = when {
            isResolvedAddress -> {
                fullAddress.split(",").firstOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: fullAddress
            }
            isResolvedCity -> city
            isResolvedCountry -> country
            else -> null
        }

        val finalName = if (hasGenericName(fav) && resolvedTitle != null) resolvedTitle else fav.name
        val finalAddress = if (hasUnresolvedAddress(fav) && isResolvedAddress) fullAddress else fav.address
        val finalCountry = if (hasUnresolvedCountry(fav) && isResolvedCountry) country else fav.country
        val finalCity = if (hasUnresolvedCity(fav) && isResolvedCity) city else fav.city

        val updatedFav = fav.copy(
            name = finalName,
            address = finalAddress,
            country = finalCountry,
            city = finalCity
        )

        val changed = updatedFav != fav
        if (changed) {
            repository.updateSavedLocation(updatedFav)
            Log.i(
                TAG,
                "Favorito #${fav.id} actualizado: título='$finalName', dirección='$finalAddress', lugar='$finalCity, $finalCountry'"
            )
        }

        repository.markGeocodeResolved(
            id = item.id,
            address = fullAddress.takeIf { isResolvedAddress },
            city = city.takeIf { isResolvedCity },
            country = country.takeIf { isResolvedCountry }
        )

        return changed
    }

    private suspend fun resolveWaypoint(item: GeocodeQueue, result: GeocodeResult): Boolean {
        val wp = repository.getWaypointById(item.entityId)
        if (wp == null) {
            repository.removeFromGeocodeQueue(item.id)
            return false
        }

        val formattedLocation = result.formatFull()
        if (!isValidResolvedValue(formattedLocation)) {
            repository.markGeocodeAttempt(item.id, "Datos insuficientes")
            return false
        }

        val resolvedTitle = result.address.split(",").firstOrNull()?.trim()
            ?.takeIf { isValidResolvedValue(it) }
            ?: result.city.takeIf { isValidResolvedValue(it) }
            ?: result.country.takeIf { isValidResolvedValue(it) }
            .orEmpty()

        val finalName = if (hasGenericWaypointName(wp) && resolvedTitle.isNotBlank()) {
            resolvedTitle
        } else {
            wp.name
        }

        val finalDescription = when {
            wp.description.isBlank() ||
                wp.description.startsWith("GPS:", ignoreCase = true) ||
                wp.description.contains("Desconocid", ignoreCase = true) -> formattedLocation
            wp.description.contains(formattedLocation, ignoreCase = true) -> wp.description
            else -> "${wp.description} · $formattedLocation"
        }

        val updatedWp = wp.copy(
            name = finalName,
            description = finalDescription
        )

        val changed = updatedWp != wp
        if (changed) {
            repository.updateWaypoint(updatedWp)
            Log.i(
                TAG,
                "Waypoint #${wp.id} actualizado: nombre='$finalName', descripción='$finalDescription'"
            )
        }

        repository.markGeocodeResolved(
            id = item.id,
            address = result.address.takeIf { isValidResolvedValue(it) },
            city = result.city.takeIf { isValidResolvedValue(it) },
            country = result.country.takeIf { isValidResolvedValue(it) }
        )

        return changed
    }

    fun registerWifiCallback(onWifiAvailable: () -> Unit): ConnectivityManager.NetworkCallback? {
        return try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (isWifiConnected()) {
                        onWifiAvailable()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (isWifiConnected()) {
                        onWifiAvailable()
                    }
                }
            }

            connectivityManager.registerNetworkCallback(request, callback)
            callback
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo registrar callback de Wi-Fi: ${e.message}")
            null
        }
    }

    fun unregisterWifiCallback(callback: ConnectivityManager.NetworkCallback?) {
        if (callback == null) return
        try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            connectivityManager?.unregisterNetworkCallback(callback)
        } catch (e: Exception) {
            Log.e(TAG, "Error al desregistrar callback de Wi-Fi: ${e.message}")
        }
    }
}
