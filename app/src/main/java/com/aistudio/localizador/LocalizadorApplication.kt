package com.aistudio.localizador

import android.app.Application
import com.aistudio.localizador.domain.worker.WifiGeocodeScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class LocalizadorApplication : Application() {

    @Inject
    lateinit var wifiGeocodeScheduler: WifiGeocodeScheduler

    override fun onCreate() {
        super.onCreate()
        wifiGeocodeScheduler.scheduleOnWifi()
    }
}
