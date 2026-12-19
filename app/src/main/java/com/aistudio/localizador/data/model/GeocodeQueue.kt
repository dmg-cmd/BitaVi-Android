package com.aistudio.localizador.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Entidad persistente para encolar puntos guardados (SavedLocation) y waypoints (Waypoint)
 * pendientes de geocodificación inversa con reintentos y prioridad.
 */
@Entity(
    tableName = "geocode_queue",
    indices = [
        Index(
            value = ["entity_type", "entity_id"],
            unique = true,
            name = "index_geocode_queue_entity_type_entity_id"
        ),
        Index(
            value = ["priority", "created_at"],
            name = "index_geocode_queue_priority_created_at"
        )
    ]
)
data class GeocodeQueue(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id") val id: Long = 0L,

    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: Int,
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    @ColumnInfo(name = "priority") val priority: Int = PRIORITY_NORMAL,
    @ColumnInfo(name = "retry_count") val retryCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
    @ColumnInfo(name = "resolved_address") val resolvedAddress: String? = null,
    @ColumnInfo(name = "resolved_city") val resolvedCity: String? = null,
    @ColumnInfo(name = "resolved_country") val resolvedCountry: String? = null
) {
    companion object {
        const val TYPE_SAVED_LOCATION = "SAVED_LOCATION"
        const val TYPE_WAYPOINT = "WAYPOINT"

        const val PRIORITY_HIGH = 1
        const val PRIORITY_NORMAL = 5
        const val PRIORITY_LOW = 10
    }
}
