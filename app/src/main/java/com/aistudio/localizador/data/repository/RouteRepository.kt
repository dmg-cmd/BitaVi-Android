package com.aistudio.localizador.data.repository

import com.aistudio.localizador.data.db.RouteDao
import com.aistudio.localizador.data.model.LocationPoint
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.model.RouteFavoriteCrossRef
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.data.model.Waypoint
import com.aistudio.localizador.util.AppConstants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

class RouteRepository @Inject constructor(private val routeDao: RouteDao) {

    val allRoutes: Flow<List<Route>> = routeDao.getAllRoutesFlow()

    suspend fun startNewRoute(name: String): Int {
        val currentActive = routeDao.getActiveRoute()
        if (currentActive != null) {
            routeDao.updateRoute(
                currentActive.copy(
                    isActive = false,
                    endTime = System.currentTimeMillis()
                )
            )
        }

        val newRoute = Route(
            name = name,
            isActive = true,
            startTime = System.currentTimeMillis(),
            distanceMeters = 0.0
        )
        return routeDao.insertRoute(newRoute).toInt()
    }

    suspend fun insertRouteDirectly(route: Route): Int {
        return routeDao.insertRoute(route).toInt()
    }

    suspend fun getRouteById(id: Int): Route? {
        return routeDao.getRouteById(id)
    }

    fun getRouteByIdFlow(id: Int): Flow<Route?> {
        return routeDao.getRouteByIdFlow(id)
    }

    suspend fun updateRoute(route: Route) {
        routeDao.updateRoute(route)
    }

    suspend fun updateRouteColor(routeId: Int, color: String) {
        routeDao.updateRouteColor(routeId, color)
    }

    suspend fun getLastRoute(): Route? = withContext(Dispatchers.IO) {
        routeDao.getLastRoute()
    }

    suspend fun getLastPointForRoute(routeId: Int): LocationPoint? = withContext(Dispatchers.IO) {
        routeDao.getLastPointForRoute(routeId)
    }

    suspend fun extendRouteEndTime(routeId: Int, endTime: Long) = withContext(Dispatchers.IO) {
        routeDao.updateRouteEndTime(routeId, endTime)
    }

    suspend fun stopActiveRoute(
        routeId: Int,
        distanceMeters: Double,
        activityMode: String = "WALKING"
    ): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        try {
            val route = routeDao.getRouteById(routeId)
            val points = routeDao.getLocationPointsForRoute(routeId)

            if (route != null) {
                val now = System.currentTimeMillis()
                val waypoints = routeDao.getWaypointsForRoute(routeId)
                val maxDisplacementFromOriginMeters = if (points.size >= 2) {
                    val origin = points.first()
                    points.maxOf { p -> haversineMeters(origin.latitude, origin.longitude, p.latitude, p.longitude) }
                } else {
                    0.0
                }
                val isStationaryInPlace = waypoints.isEmpty() && (
                    distanceMeters < AppConstants.Location.MOVEMENT_TRIGGER_THRESHOLD_METERS ||
                        maxDisplacementFromOriginMeters < AppConstants.Location.STATIONARY_ROUTE_MAX_RADIUS_METERS
                    )

                if (isStationaryInPlace) {
                    if (points.isNotEmpty()) {
                        val avgLat = points.map { it.latitude }.average()
                        val avgLon = points.map { it.longitude }.average()
                        val durationMs = maxOf(0L, now - route.startTime)
                        recordOrAccumulateStopFavorite(
                            latitude = avgLat,
                            longitude = avgLon,
                            durationMs = durationMs,
                            timestamp = now
                        )
                    }
                    // Purgar la ruta estacionaria para que NO figure como ruta en el historial
                    routeDao.deleteWaypointsForRoute(routeId)
                    routeDao.deleteLocationPointsForRoute(routeId)
                    routeDao.deleteRouteById(routeId)
                    routeDao.cleanOrphanedRelations()
                    Log.i("RouteRepository", "Ruta estacionaria $routeId descartada (radio=${maxDisplacementFromOriginMeters.toInt()}m, dist=${distanceMeters.toInt()}m).")
                    return@withContext false
                }

                val maxSpeed = if (points.isNotEmpty()) points.maxOf { it.speed } else 0f
                val avgSpeed = if (points.isNotEmpty()) points.map { it.speed }.average().toFloat() else 0f

                val dominantMode = if (activityMode == "STOPPED" && points.isNotEmpty()) {
                    val avgKmh = points.map { it.speed }.average() * 3.6
                    when {
                        avgKmh > 20.0 -> "DRIVING"
                        avgKmh > 7.0 -> "BIKING"
                        avgKmh >= 1.5 -> "WALKING"
                        else -> activityMode
                    }
                } else {
                    activityMode
                }

                routeDao.updateRoute(
                    route.copy(
                        isActive = false,
                        endTime = now,
                        distanceMeters = distanceMeters,
                        maxSpeed = maxSpeed,
                        avgSpeed = avgSpeed,
                        activityMode = dominantMode
                    )
                )
                true
            } else {
                Log.w("RouteRepository", "Se intento cerrar una ruta inexistente: ID $routeId")
                false
            }
        } catch (e: Exception) {
            Log.e("RouteRepository", "Error catastrofico en la persistencia final de ruta $routeId", e)
            false
        }
    }

    suspend fun deleteRoute(routeId: Int) {
        routeDao.deleteWaypointsForRoute(routeId)
        routeDao.deleteLocationPointsForRoute(routeId)
        routeDao.deleteRouteById(routeId)
        routeDao.cleanOrphanedRelations()
    }

    suspend fun deleteRoutes(routeIds: List<Int>) {
        if (routeIds.isEmpty()) return
        routeDao.deleteWaypointsForRoutes(routeIds)
        routeDao.deleteLocationPointsForRoutes(routeIds)
        routeDao.deleteRoutes(routeIds)
        routeDao.cleanOrphanedRelations()
    }

    suspend fun addLocationPoint(
        routeId: Int,
        latitude: Double,
        longitude: Double,
        altitude: Double,
        speed: Float
    ) {
        val point = LocationPoint(
            routeId = routeId,
            latitude = latitude,
            longitude = longitude,
            altitude = altitude,
            speed = speed,
            timestamp = System.currentTimeMillis()
        )
        routeDao.insertLocationPoint(point)
    }

    suspend fun addLocationPoints(points: List<LocationPoint>) {
        routeDao.insertLocationPoints(points)
    }

    fun getLocationPointsFlow(routeId: Int): Flow<List<LocationPoint>> {
        return routeDao.getLocationPointsForRouteFlow(routeId)
    }

    suspend fun getLocationPointsSync(routeId: Int): List<LocationPoint> {
        return routeDao.getLocationPointsForRoute(routeId)
    }

    suspend fun addWaypoint(
        routeId: Int,
        name: String,
        description: String,
        latitude: Double,
        longitude: Double,
        photoPath: String? = null,
        author: String = "",
        color: String = "#00FF00"
    ) {
        val waypoint = Waypoint(
            routeId = routeId,
            name = name,
            description = description,
            latitude = latitude,
            longitude = longitude,
            timestamp = System.currentTimeMillis(),
            photoPath = photoPath,
            author = author,
            color = color
        )
        routeDao.insertWaypoint(waypoint)
    }

    fun getWaypointsFlow(routeId: Int): Flow<List<Waypoint>> {
        return routeDao.getWaypointsForRouteFlow(routeId)
    }

    suspend fun getWaypointsSync(routeId: Int): List<Waypoint> {
        return routeDao.getWaypointsForRoute(routeId)
    }

    val allSavedLocations: Flow<List<SavedLocation>> = routeDao.getAllSavedLocationsFlow()

    suspend fun getAllSavedLocationsSync(): List<SavedLocation> = routeDao.getAllSavedLocations()

    suspend fun addSavedLocation(
        name: String, 
        address: String, 
        latitude: Double, 
        longitude: Double,
        comment: String = "",
        author: String = "",
        photoPath: String? = null,
        phoneNumber: String = "",
        email: String = "",
        isContact: Boolean = false,
        country: String = "Desconocido",
        city: String = "Desconocida",
        color: String = "#FFD700",
        timestamp: Long = System.currentTimeMillis(),
    ): Long {
        val isStopPoint = author.equals("Automático", ignoreCase = true) ||
                author.contains("Parada", ignoreCase = true) ||
                comment.contains("Parada", ignoreCase = true)
        val effectiveColor = if (isStopPoint && color.equals("#FFD700", ignoreCase = true)) {
            "#FF6D00"
        } else {
            color
        }
        val effectiveCategory = if (isStopPoint || effectiveColor.equals("#FF6D00", ignoreCase = true)) {
            "AUTOMATIC"
        } else {
            "DEFAULT"
        }
        val location = SavedLocation(
            name = name,
            address = address,
            latitude = latitude,
            longitude = longitude,
            timestamp = timestamp,
            comment = comment,
            author = author,
            photoPath = photoPath,
            phoneNumber = phoneNumber,
            email = email,
            isContact = isContact,
            country = country,
            city = city,
            color = effectiveColor,
            iconCategory = effectiveCategory
        )
        return routeDao.insertSavedLocation(location)
    }

    suspend fun updateSavedLocation(location: SavedLocation) {
        routeDao.updateSavedLocation(location)
    }

    suspend fun updateSavedLocationColor(id: Int, color: String) {
        routeDao.updateSavedLocationColor(id, color)
    }

    suspend fun deleteSavedLocation(location: SavedLocation) {
        routeDao.deleteSavedLocation(location)
        routeDao.cleanOrphanedRelations()
    }

    suspend fun insertIfNew(location: SavedLocation): Long {
        return routeDao.insertIfNew(location)
    }

    suspend fun updatePhotoPathByLatLon(lat: Double, lon: Double, photoPath: String?) {
        routeDao.updatePhotoPathByLatLon(lat, lon, photoPath)
    }

    suspend fun deleteDuplicateFavorites() {
        routeDao.deleteDuplicateFavorites()
    }

    suspend fun cleanOrphanedRelations() {
        routeDao.cleanOrphanedRelations()
    }

    suspend fun getAllReferencedPhotoPaths(): List<String> {
        return routeDao.getAllReferencedPhotoPaths()
    }

    suspend fun deleteAllData() {
        routeDao.deleteAllWaypoints()
        routeDao.deleteAllLocationPoints()
        routeDao.deleteAllRoutes()
        routeDao.deleteAllSavedLocations()
        routeDao.cleanOrphanedRelations()
    }

    suspend fun addFavoriteToRoute(routeId: Int, favoriteId: Int) {
        routeDao.addRouteFavoriteCrossRef(RouteFavoriteCrossRef(routeId = routeId, favoriteId = favoriteId))
    }

    suspend fun removeFavoriteFromRoute(routeId: Int, favoriteId: Int) {
        routeDao.removeRouteFavoriteCrossRef(RouteFavoriteCrossRef(routeId = routeId, favoriteId = favoriteId))
    }

    fun getFavoritesForRouteFlow(routeId: Int): Flow<List<SavedLocation>> {
        return routeDao.getFavoritesForRouteFlow(routeId)
    }

    suspend fun getFavoritesForRoute(routeId: Int): List<SavedLocation> {
        return routeDao.getFavoritesForRoute(routeId)
    }

    fun getSavedLocationByIdFlow(id: Int): Flow<SavedLocation?> = routeDao.getSavedLocationByIdFlow(id)

    suspend fun recordOrAccumulateStopFavorite(
        latitude: Double,
        longitude: Double,
        durationMs: Long,
        timestamp: Long = System.currentTimeMillis(),
        addressHint: String = ""
    ): SavedLocation {
        val allFavs = routeDao.getAllSavedLocations()
        val proximityThresholdMeters = AppConstants.Location.STOP_FAVORITE_DEDUP_RADIUS_METERS

        var matchedFav: SavedLocation? = null
        var minDistance = Double.MAX_VALUE

        for (fav in allFavs) {
            val distance = haversineMeters(latitude, longitude, fav.latitude, fav.longitude)
            if (distance <= proximityThresholdMeters && distance < minDistance) {
                minDistance = distance
                matchedFav = fav
            }
        }

        if (matchedFav != null) {
            Log.i("RouteRepository", "Ya existe un punto guardado (#${matchedFav.id}, '${matchedFav.name}') a ${minDistance.toInt()}m; se conserva intacto sin agregar nada.")
            return matchedFav
        } else {
            val formattedDuration = formatStopDuration(durationMs)
            val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
            val defaultName = if (addressHint.isNotBlank()) addressHint else "Parada $timeFormat"
            val defaultAddress = if (addressHint.isNotBlank()) addressHint else String.format(Locale.US, "GPS: %.5f, %.5f", latitude, longitude)

            val newFav = SavedLocation(
                name = defaultName,
                address = defaultAddress,
                latitude = latitude,
                longitude = longitude,
                timestamp = timestamp,
                comment = "⏱️ Tiempo de parada: $formattedDuration",
                author = "Automático",
                color = "#FF6D00",
                iconCategory = "AUTOMATIC"
            )
            val newId = routeDao.insertSavedLocation(newFav)
            Log.i("RouteRepository", "Nuevo punto de parada registrado en Favoritos #$newId con duración $formattedDuration")
            return newFav.copy(id = newId.toInt())
        }
    }

    companion object {
        internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val earthRadiusMeters = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
                kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) *
                kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
            val c = 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))
            return earthRadiusMeters * c
        }

        fun formatStopDuration(durationMs: Long): String {
            val totalSeconds = durationMs / 1000
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60
            return when {
                hours > 0 -> String.format(Locale.getDefault(), "%d h %02d min", hours, minutes)
                minutes > 0 -> String.format(Locale.getDefault(), "%d min %02d seg", minutes, seconds)
                else -> String.format(Locale.getDefault(), "%d seg", maxOf(1L, seconds))
            }
        }

        fun extractDurationMsFromComment(comment: String): Long {
            var totalMs = 0L
            val hMatch = Regex("""(\d+)\s*h""").find(comment)
            val mMatch = Regex("""(\d+)\s*min""").find(comment)
            val sMatch = Regex("""(\d+)\s*seg""").find(comment)

            hMatch?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { totalMs += it * 3600 * 1000L }
            mMatch?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { totalMs += it * 60 * 1000L }
            sMatch?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { totalMs += it * 1000L }

            return totalMs
        }
    }
}
