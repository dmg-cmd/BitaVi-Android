package com.aistudio.localizador.location.manager

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.localizador.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServiceNotificationManagerTest {

    @Test
    fun buildNotification_enEspera_usaIconoPausaYColorAmbar() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = ServiceNotificationManager(context)

        val notification = manager.buildNotification(
            title = "BiTaVi activo",
            content = "Activo · Vigilando salidas (Modo Automático)",
            isTracking = false,
            startTimeMillis = 0L
        )

        assertEquals(R.drawable.ic_status_paused, notification.smallIcon.resId)
        assertEquals(0xFFEAB308.toInt(), notification.color)
        assertTrue(notification.extras.getBoolean("android.requestPromotedOngoing"))
        assertEquals("BitaVi", notification.extras.getString("android.shortCriticalText"))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNull(notification.group)
    }

    @Test
    fun buildNotification_grabando_usaIconoPlayColorVerdeYCronometro() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = ServiceNotificationManager(context)
        val startMillis = 1_700_000_000_000L

        val notification = manager.buildNotification(
            title = "Ruta de prueba",
            content = "Distancia: 1.20 km | Tiempo: 00:05:00",
            isTracking = true,
            startTimeMillis = startMillis
        )

        assertEquals(R.drawable.ic_status_play, notification.smallIcon.resId)
        assertEquals(0xFF22C55E.toInt(), notification.color)
        assertTrue(notification.extras.getBoolean("android.requestPromotedOngoing"))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(startMillis, notification.`when`)
        assertEquals(NotificationCompat.CATEGORY_NAVIGATION, notification.category)
        assertNull(notification.group)
    }
}
