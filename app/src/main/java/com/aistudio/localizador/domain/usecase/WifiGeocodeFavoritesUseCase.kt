package com.aistudio.localizador.domain.usecase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.repository.RouteRepository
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
        repository.getAllSavedLocationsSync().any { isPendingGeocode(it) }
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
            val allFavorites = repository.getAllSavedLocationsSync()
            val candidates = allFavorites.filter { isPendingGeocode(it) }

            if (candidates.isEmpty()) {
                Log.d(TAG, "No hay puntos pendientes de geolocalización.")
                return@withContext 0
            }

            Log.i(TAG, "Iniciando geocodificación Wi-Fi de ${candidates.size} puntos pendientes.")
            var updatedCount = 0

            for ((index, fav) in candidates.withIndex()) {
                if (!isWifiConnected()) {
                    Log.w(TAG, "Interrupción de Wi-Fi durante la geocodificación. Deteniendo proceso.")
                    break
                }

                try {
                    val details = geocoderUseCase.fetchLocationDetails(fav.latitude, fav.longitude)
                    val fullAddress = details.first
                    val country = details.second
                    val city = details.third

                    val isResolvedAddress = fullAddress.isNotBlank() &&
                        !fullAddress.startsWith("GPS:", ignoreCase = true) &&
                        !fullAddress.contains("Desconocid", ignoreCase = true)
                    val isResolvedCity = city.isNotBlank() &&
                        !city.equals("Desconocida", ignoreCase = true) &&
                        !city.equals("Desconocido", ignoreCase = true)
                    val isResolvedCountry = country.isNotBlank() &&
                        !country.equals("Desconocido", ignoreCase = true)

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

                    if (updatedFav != fav) {
                        repository.updateSavedLocation(updatedFav)
                        updatedCount++
                        Log.i(
                            TAG,
                            "Punto #${fav.id} actualizado: título='$finalName', dirección='$finalAddress', lugar='$finalCity, $finalCountry'"
                        )
                    }

                    if (index < candidates.lastIndex) {
                        delay(GEOCODE_DELAY_MS)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error geocodificando favorito #${fav.id}: ${e.message}")
                }
            }

            Log.i(TAG, "Geocodificación Wi-Fi completada: $updatedCount puntos actualizados.")
            return@withContext updatedCount
        } finally {
            executionMutex.unlock()
        }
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
