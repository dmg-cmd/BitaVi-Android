package com.aistudio.localizador.ui

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.aistudio.localizador.data.api.RetrofitClient
import com.aistudio.localizador.util.AppConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

data class GeocodeResult(
    val address: String,
    val city: String,
    val country: String
) {
    /**
     * Devuelve la dirección en formato: Dirección / Calle, Localidad/Ciudad, País,
     * omitiendo segmentos vacíos o duplicados.
     */
    fun formatFull(): String {
        val parts = mutableListOf<String>()
        address.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { segment ->
                if (parts.none { it.equals(segment, ignoreCase = true) }) {
                    parts.add(segment)
                }
            }
        listOf(city, country)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { segment ->
                if (parts.none { it.equals(segment, ignoreCase = true) }) {
                    parts.add(segment)
                }
            }
        return parts.joinToString(", ")
    }
}

class GeocoderUseCase(private val context: Context) {

    /**
     * Limitador de tasa para respetar el máximo de 1 req/seg de Nominatim usando Mutex
     * (evita @Synchronized en funciones suspend).
     */
    internal class RateLimiter(private val minIntervalMs: Long = 1000L) {
        private val mutex = Mutex()
        private var lastRequestTimestampMs: Long = 0L

        suspend fun acquire() {
            mutex.withLock {
                val now = System.currentTimeMillis()
                val elapsed = now - lastRequestTimestampMs
                if (lastRequestTimestampMs > 0L && elapsed < minIntervalMs) {
                    delay(minIntervalMs - elapsed)
                }
                lastRequestTimestampMs = System.currentTimeMillis()
            }
        }
    }

    private val nominatimRateLimiter = RateLimiter(minIntervalMs = 1000L)

    companion object {
        private const val NOMINATIM_MAX_RETRIES = 3
        private const val NOMINATIM_BACKOFF_STEP_MS = 1000L

        private fun isValidValue(value: String?): Boolean {
            if (value.isNullOrBlank()) return false
            val trimmed = value.trim()
            return !trimmed.startsWith("GPS:", ignoreCase = true) &&
                !trimmed.equals("Desconocido", ignoreCase = true) &&
                !trimmed.equals("Desconocida", ignoreCase = true) &&
                !trimmed.contains("Desconocid", ignoreCase = true)
        }
    }

    fun formatAddress(addr: Address, fallback: String): String {
        val calle = addr.thoroughfare
        val altura = addr.subThoroughfare
        if (!calle.isNullOrBlank() && !altura.isNullOrBlank()) return "${calle} ${altura}"
        if (!calle.isNullOrBlank()) {
            val feature = addr.featureName
            if (!feature.isNullOrBlank() && feature != calle) {
                val possibleNumber = feature.removePrefix(calle).trim()
                if (possibleNumber.isNotBlank() && possibleNumber.first().isDigit()) return "${calle} ${possibleNumber}"
                if (feature.all { it.isDigit() }) return "${calle} ${feature}"
            }
            return calle
        }
        val addressLine = if (addr.maxAddressLineIndex >= 0) addr.getAddressLine(0) else null
        if (!addressLine.isNullOrBlank()) return addressLine
        val feature = addr.featureName
        if (!feature.isNullOrBlank()) return feature
        return fallback
    }

    fun isValidCoordinate(lat: Double, lon: Double): Boolean {
        return AppConstants.Geofencing.isWithinBounds(lat, lon)
    }

    /**
     * Verifica estrictamente que la red activa sea Wi-Fi con Internet y sin transporte celular,
     * evitando consumo de datos móviles durante la resolución de direcciones y lugares.
     */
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
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Verifica si el dispositivo cuenta con conectividad a Internet por Wi-Fi, datos móviles o Ethernet.
     * Útil para resoluciones inmediatas solicitadas por el usuario.
     */
    fun hasInternetConnectivity(): Boolean {
        return try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val activeNetwork = connectivityManager.activeNetwork ?: return false
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false

            val hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasTransport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            hasInternet && hasTransport
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Resuelve coordenadas en un [GeocodeResult] usando primero el Geocoder nativo de Android
     * y luego Nominatim con hasta 3 reintentos y backoff lineal (limitado a 1 req/seg).
     * Devuelve null si ambos intentos fallan (nunca devuelve valores genéricos como "Desconocido").
     */
    suspend fun resolveLocation(
        lat: Double,
        lon: Double,
        requireWifiOnly: Boolean = false
    ): GeocodeResult? {
        if (!isValidCoordinate(lat, lon)) return null
        val canConnect = if (requireWifiOnly) isWifiConnected() else hasInternetConnectivity()
        if (!canConnect) return null

        // Intento 1: Geocoder nativo de Android
        val nativeResult = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Geocoder.isPresent()) {
                    val geocoder = Geocoder(context, Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(lat, lon, 1)
                    val addr = addresses?.firstOrNull()
                    if (addr != null) {
                        val country = addr.countryName?.trim()?.takeIf { isValidValue(it) }
                        val city = (addr.locality ?: addr.subAdminArea ?: addr.adminArea)
                            ?.trim()?.takeIf { isValidValue(it) }
                        val street = formatAddress(addr, "").trim().takeIf { isValidValue(it) }
                        if (country != null && city != null) {
                            val fullAddress = listOfNotNull(street, city, country)
                                .distinct()
                                .joinToString(", ")
                            GeocodeResult(
                                address = fullAddress,
                                city = city,
                                country = country
                            )
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                } else {
                    null
                }
            }.getOrNull()
        }

        if (nativeResult != null) return nativeResult

        // Intento 2: Nominatim con hasta 3 reintentos y backoff lineal
        return withContext(Dispatchers.IO) {
            for (attempt in 1..NOMINATIM_MAX_RETRIES) {
                val stillConnected = if (requireWifiOnly) isWifiConnected() else hasInternetConnectivity()
                if (!stillConnected) return@withContext null

                nominatimRateLimiter.acquire()

                val parsed = runCatching {
                    val response = RetrofitClient.nominatimApi.reverseGeocode(lat, lon).execute()
                    if (response.isSuccessful) {
                        val body = response.body()
                        val addr = body?.address
                        val country = addr?.country?.trim()?.takeIf { isValidValue(it) }
                        val city = addr?.getBestCityName()?.trim()?.takeIf { isValidValue(it) }
                        val road = addr?.road?.trim()?.takeIf { isValidValue(it) }
                        val houseNumber = addr?.houseNumber?.trim()?.takeIf { it.isNotBlank() }
                        val street = when {
                            road != null && houseNumber != null -> "$road $houseNumber"
                            road != null -> road
                            else -> body?.displayName
                                ?.split(",")
                                ?.firstOrNull()
                                ?.trim()
                                ?.takeIf { isValidValue(it) }
                        }

                        val formattedAddress = listOfNotNull(street, city, country)
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(", ")

                        val hasAnyValidField = isValidValue(formattedAddress) ||
                            isValidValue(city) ||
                            isValidValue(country)

                        if (hasAnyValidField) {
                            GeocodeResult(
                                address = formattedAddress,
                                city = city.orEmpty(),
                                country = country.orEmpty()
                            )
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }.getOrNull()

                if (parsed != null) return@withContext parsed

                if (attempt < NOMINATIM_MAX_RETRIES) {
                    delay(attempt * NOMINATIM_BACKOFF_STEP_MS)
                }
            }
            null
        }
    }

    fun fetchLocationDetails(lat: Double, lon: Double): Triple<String, String, String>? {
        val resolved = runBlocking {
            resolveLocation(lat = lat, lon = lon, requireWifiOnly = false)
        } ?: return null
        return Triple(resolved.address, resolved.country, resolved.city)
    }

    fun fetchAddress(lat: Double, lon: Double): String? {
        if (!isValidCoordinate(lat, lon)) return null
        if (!isWifiConnected()) return null

        val native = runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val addresses = geocoder.getFromLocation(lat, lon, 1)
            if (!addresses.isNullOrEmpty()) formatAddress(addresses[0], "Desconocida") else null
        }.getOrNull()
        if (native != null) return native

        if (!isWifiConnected()) return null

        return runCatching {
            val response = RetrofitClient.nominatimApi.reverseGeocode(lat, lon).execute()
            if (response.isSuccessful) {
                response.body()?.displayName?.takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
    }
}