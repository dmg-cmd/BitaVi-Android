package com.aistudio.localizador.location.delegate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.aistudio.localizador.MainActivity
import com.aistudio.localizador.R
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.location.manager.ServiceNotificationManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Delegado de notificaciones del servicio de ubicacion.
 * Envuelve ServiceNotificationManager y centraliza la notificacion de seguimiento
 * y las alertas de proximidad ("Cerca de mi").
 */
@Singleton
class LocationNotificationDelegate @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val NOTIFICATION_ID = ServiceNotificationManager.NOTIFICATION_ID
        const val CHANNEL_ID = ServiceNotificationManager.CHANNEL_ID
        private const val PROXIMITY_CHANNEL_ID = "proximity_alerts"
        private const val PROXIMITY_NOTIFICATION_OFFSET = 2000
        private const val WATCH_MONITOR_CHANNEL_ID = "watch_monitor_alerts"
        private const val WATCH_MONITOR_NOTIFICATION_ID = 3001
    }

    private val serviceNotificationManager = ServiceNotificationManager(context)

    private fun notificationManager(): NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    /** Construye la notificacion de servicio (crea el canal si hace falta). */
    fun buildNotification(
        title: String,
        content: String,
        isTracking: Boolean = false,
        startTimeMillis: Long = 0L
    ): Notification =
        serviceNotificationManager.buildNotification(title, content, isTracking, startTimeMillis)

    /** Publica/actualiza la notificacion del servicio en primer plano. */
    fun notifyTracking(
        title: String,
        content: String,
        isTracking: Boolean = true,
        startTimeMillis: Long = 0L
    ) {
        notificationManager().notify(NOTIFICATION_ID, buildNotification(title, content, isTracking, startTimeMillis))
    }

    /** Alerta de proximidad a un favorito ("Cerca de tu Estrella"). */
    fun sendProximityNotification(favorite: SavedLocation) {
        val nm = notificationManager()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(PROXIMITY_CHANNEL_ID) == null
        ) {
            nm.createNotificationChannel(
                NotificationChannel(
                    PROXIMITY_CHANNEL_ID,
                    "Alertas de Proximidad",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }
        val notification = NotificationCompat.Builder(context, PROXIMITY_CHANNEL_ID)
            .setContentTitle("Cerca de tu Estrella")
            .setContentText("Estas pasando por: ${favorite.name}")
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setGroup("bitavi_proximity_alerts")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(favorite.id + PROXIMITY_NOTIFICATION_OFFSET, notification)
    }

    /**
     * Publica o reemplaza una notificación de estado optimizada para reenvío a relojes inteligentes
     * (Huawei Watch D2 / Wear OS) a través de un canal no persistente.
     */
    fun sendWatchStatusNotification(title: String, content: String, isAlert: Boolean = false) {
        val nm = notificationManager()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(WATCH_MONITOR_CHANNEL_ID) == null
        ) {
            nm.createNotificationChannel(
                NotificationChannel(
                    WATCH_MONITOR_CHANNEL_ID,
                    "Resumen para Reloj",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Resúmenes periódicos de recorrido y alertas de señal GPS para reloj inteligente"
                }
            )
        }
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, WATCH_MONITOR_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_status_tracking)
            .setContentIntent(pendingIntent)
            .setGroup("bitavi_watch_monitor")
            .setPriority(if (isAlert) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .build()
        // Cancelar previamente para que Android/Huawei Health la trate como alerta nueva en el reloj
        nm.cancel(WATCH_MONITOR_NOTIFICATION_ID)
        nm.notify(WATCH_MONITOR_NOTIFICATION_ID, notification)
    }

    /** Elimina la notificación activa del monitor para reloj. */
    fun cancelWatchStatusNotification() {
        notificationManager().cancel(WATCH_MONITOR_NOTIFICATION_ID)
    }
}