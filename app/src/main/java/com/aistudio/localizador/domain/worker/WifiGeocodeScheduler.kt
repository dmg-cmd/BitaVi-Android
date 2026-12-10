package com.aistudio.localizador.domain.worker

import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Programa la ejecución diferida de [WifiGeocodeWorker] restringida a redes Wi-Fi no medidas,
 * garantizando que los puntos pendientes se resuelvan en cuanto el teléfono se conecte a Wi-Fi.
 */
@Singleton
class WifiGeocodeScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) {

    companion object {
        const val UNIQUE_WORK_NAME = "bitavi_wifi_geocode_pending_points"
        private const val TAG = "WifiGeocodeScheduler"
    }

    fun scheduleOnWifi() {
        runCatching {
            val constraintsBuilder = Constraints.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val wifiRequest = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                constraintsBuilder.setRequiredNetworkRequest(wifiRequest, NetworkType.UNMETERED)
            } else {
                constraintsBuilder.setRequiredNetworkType(NetworkType.UNMETERED)
            }

            val request = OneTimeWorkRequestBuilder<WifiGeocodeWorker>()
                .setConstraints(constraintsBuilder.build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }.onFailure { error ->
            Log.w(TAG, "No se pudo programar WifiGeocodeWorker: ${error.message}")
        }
    }
}
