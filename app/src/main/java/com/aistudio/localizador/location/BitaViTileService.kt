package com.aistudio.localizador.location

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.aistudio.localizador.MainActivity
import com.aistudio.localizador.R
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Mosaico de Ajustes Rápidos de Android que muestra en tiempo real si BitaVi está
 * grabando una ruta, activa en espera o inactiva, sin requerir permisos de overlay.
 *
 * Al tocarlo siempre abre [MainActivity] (no detiene la grabación para evitar
 * detenciones accidentales en el bolsillo).
 */
class BitaViTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        updateTileState(
            isTracking = LocationService.isTracking.value,
            isServiceActive = LocationService.isServiceActive(),
            elapsedSeconds = LocationService.elapsedTimeSeconds.value
        )
        stateJob?.cancel()
        stateJob = tileScope.launch {
            combine(
                LocationService.isTracking,
                LocationService.elapsedTimeSeconds
            ) { isTracking, elapsed ->
                isTracking to elapsed
            }.collect { (isTracking, elapsed) ->
                updateTileState(
                    isTracking = isTracking,
                    isServiceActive = LocationService.isServiceActive(),
                    elapsedSeconds = elapsed
                )
            }
        }
    }

    override fun onStopListening() {
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        // Abrir siempre MainActivity: evita detener la ruta accidentalmente desde el bolsillo.
        if (isLocked) {
            unlockAndRun { openMainActivity() }
        } else {
            openMainActivity()
        }
    }

    override fun onDestroy() {
        stateJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    private fun updateTileState(
        isTracking: Boolean,
        isServiceActive: Boolean,
        elapsedSeconds: Long
    ) {
        val tile = qsTile ?: return
        val baseLabel = getString(R.string.quick_tile_label)

        when {
            isTracking -> {
                tile.state = Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_status_tracking)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.label = baseLabel
                    tile.subtitle = if (elapsedSeconds > 0L) {
                        "Grabando · ${formatCompactElapsed(elapsedSeconds)}"
                    } else {
                        "Grabando"
                    }
                } else {
                    tile.label = "BitaVi · Grabando"
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    tile.stateDescription = "Grabando ruta"
                }
            }
            isServiceActive -> {
                tile.state = Tile.STATE_ACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_status_active_dot)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.label = baseLabel
                    tile.subtitle = "En espera"
                } else {
                    tile.label = "BitaVi · Espera"
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    tile.stateDescription = "Activa en espera"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.icon = Icon.createWithResource(this, R.drawable.ic_status_active_dot)
                tile.label = baseLabel
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Inactiva"
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    tile.stateDescription = "Inactiva"
                }
            }
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN_APP,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(launchIntent)
        }
    }

    private fun formatCompactElapsed(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hr = TimeUnit.SECONDS.toHours(safe)
        val min = TimeUnit.SECONDS.toMinutes(safe) % 60
        val sec = safe % 60
        return if (hr > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hr, min, sec)
        } else {
            String.format(Locale.US, "%02d:%02d", min, sec)
        }
    }

    companion object {
        private const val REQUEST_CODE_OPEN_APP = 1401

        /** Solicita al sistema que refresque el estado del mosaico si está agregado. */
        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            try {
                requestListeningState(
                    appContext,
                    ComponentName(appContext, BitaViTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        /**
         * Solicita al usuario añadir el mosaico a los Ajustes Rápidos (Android 13+, API 33+).
         */
        fun requestAddTile(context: Context, onResult: (String) -> Unit) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            val statusBarManager = context.getSystemService(StatusBarManager::class.java)
            if (statusBarManager == null) {
                onResult("No se pudo acceder a los Ajustes Rápidos")
                return
            }
            val componentName = ComponentName(context.applicationContext, BitaViTileService::class.java)
            val label = context.getString(R.string.quick_tile_label)
            val icon = Icon.createWithResource(context, R.drawable.ic_status_active_dot)
            statusBarManager.requestAddTileService(
                componentName,
                label,
                icon,
                ContextCompat.getMainExecutor(context)
            ) { resultCode ->
                val message = when (resultCode) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                        "Botón de BitaVi añadido a Ajustes Rápidos"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        "El botón de BitaVi ya está en Ajustes Rápidos"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                        "No se añadió el botón a Ajustes Rápidos"
                    else ->
                        "No se pudo completar la solicitud"
                }
                onResult(message)
            }
        }
    }
}
