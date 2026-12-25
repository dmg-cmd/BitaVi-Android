package com.aistudio.localizador.location

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.os.Build
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aistudio.localizador.MainActivity
import com.aistudio.localizador.data.db.AppDatabase
import com.aistudio.localizador.R
import com.aistudio.localizador.ui.ContactUseCase
import com.aistudio.localizador.ui.GeocoderUseCase
import com.aistudio.localizador.util.AppConstants
import com.aistudio.localizador.data.model.LocationPoint
import com.aistudio.localizador.data.model.Route
import com.aistudio.localizador.data.repository.RouteRepository
import androidx.preference.PreferenceManager
import com.aistudio.localizador.data.model.SavedLocation
import com.aistudio.localizador.location.delegate.GpsLifecycleDelegate
import com.aistudio.localizador.location.delegate.LocationNotificationDelegate
import com.aistudio.localizador.location.delegate.LocationPersistenceDelegate
import com.aistudio.localizador.location.manager.StationaryAnchorManager
import com.aistudio.localizador.location.manager.StationaryModeManager
import com.aistudio.localizador.location.manager.CinematicFilterManager
import com.aistudio.localizador.location.manager.KineticProfile
import com.aistudio.localizador.location.manager.GpsFilterPipeline
import com.aistudio.localizador.location.manager.ActivityRecognitionManager
import com.aistudio.localizador.location.manager.ServiceNotificationManager
import com.aistudio.localizador.location.manager.TrackingSessionManager
import com.aistudio.localizador.location.manager.DepartureWatcherManager
import com.aistudio.localizador.location.manager.ActivityModeManager
import com.aistudio.localizador.location.manager.AutoTrackingManager
import com.aistudio.localizador.location.manager.ShortStopMarkManager
import com.aistudio.localizador.location.manager.ProximityBleManager
import com.aistudio.localizador.location.manager.StopWindowEvaluator
import com.aistudio.localizador.location.manager.TrackingSessionCoordinator
import com.google.android.gms.location.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.LinkedList
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.time.Duration.Companion.seconds

enum class ActivityMode { STOPPED, WALKING, BIKING, DRIVING, SIN_SENAL }

/**
 * Servicio en primer plano (Foreground Service) que gestiona el seguimiento GPS en tiempo real.
 * Diseñado con persistencia interna reactiva (Room) y variables estáticas observables en Compose.
 */
@AndroidEntryPoint
class LocationService : Service(), AutoTrackingManager.AutoTrackingListener, ProximityBleManager.ProximityListener {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Inject lateinit var activityModeManager: ActivityModeManager


    @Inject
    lateinit var autoTrackingManager: AutoTrackingManager
    @Inject
    lateinit var proximityBleManager: ProximityBleManager
    @Inject lateinit var shortStopMarkManager: ShortStopMarkManager
    @Inject lateinit var departureWatcherManager: DepartureWatcherManager
    @Inject lateinit var gpsDelegate: GpsLifecycleDelegate
    @Inject lateinit var notificationDelegate: LocationNotificationDelegate
    @Inject lateinit var persistenceDelegate: LocationPersistenceDelegate
    private lateinit var sharedPrefs: SharedPreferences

    private val screenStateReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                lastUserActivityTimeMillis = System.currentTimeMillis()
            }
        }
    }

    private val locationChannel = Channel<Location>(
        capacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var locationConsumerJob: Job? = null
    private val isStoppingSession = AtomicBoolean(false)

    private var timerJob: Job? = null
    private var watchHeartbeatJob: Job? = null
    private var startTimeMillis: Long = 0L
    private var lastWatchSummaryTimeMillis: Long = 0L

    private fun getWatchSummaryIntervalMillis(): Long {
        val minutes = sharedPrefs.getInt("watch_monitor_interval_min", 5).coerceIn(1, 60)
        return minutes * 60_000L
    }
    @Volatile private var lastGpsUpdateTimeMillis: Long = System.currentTimeMillis()
    @Volatile private var lastGpsTickTime: Long = 0L
    @Volatile private var isSignalLost: Boolean = false
    private var preAlertActivityMode: ActivityMode = ActivityMode.STOPPED
    private var watchdogJob: Job? = null
    @Volatile private var routeStartTimeMillis: Long = 0L
    @Volatile private var activeRouteName: String = "Ruta"

    // Lógica "Cerca de mí"
    private var lastNotifiedFavoriteId: Int = -1
    private var lastNotificationTime: Long = 0L
    private val PROXIMITY_THRESHOLD_METERS = 100f
    private val NOTIFICATION_COOLDOWN_MS = 10 * 60 * 1000L // 10 minutos para repetir aviso

    private var activityRecognitionManager: ActivityRecognitionManager? = null
    @Inject lateinit var contactUseCase: ContactUseCase
    @Inject lateinit var geocoderUseCase: GeocoderUseCase
    @Inject lateinit var sessionManager: TrackingSessionManager
    @Inject lateinit var filterPipeline: GpsFilterPipeline
    @Inject lateinit var stopWindowEvaluator: StopWindowEvaluator
    @Inject lateinit var sessionCoordinator: TrackingSessionCoordinator

    companion object {
        private const val TAG = "LocationService"
        private const val NOTIFICATION_ID = 1205

        // Filtro de ruido GPS inteligente (valores centralizados en AppConstants)
        private const val TOLERANT_ACCURACY = AppConstants.Location.MAX_POCKET_ACCURACY_METERS

        // Acciones de ActivityTransitionReceiver
        const val ACTION_AUTO_START_FROM_TRANSITION = "com.aistudio.localizador.location.ACTION_AUTO_START_FROM_TRANSITION"
        const val EXTRA_DETECTED_ACTIVITY = "com.aistudio.localizador.location.EXTRA_DETECTED_ACTIVITY"

        // Activity Mode: tiempos de inercia
        private const val TIME_TO_UPGRADE = 10_000L   // 10s para subir de intensidad (inicio rápido)
        private const val TIME_TO_DOWNGRADE = 120_000L // 2min para bajar de intensidad

        // Short Stop Marker
        private const val SHORT_STOP_DELAY_MS = 120_000L
        private const val STOP_TOLERANCE_MS = 180_000L

        // Acciones de control del servicio
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_PAUSE = "ACTION_PAUSE"
        const val ACTION_START_PASSIVE = "ACTION_START_PASSIVE"
        const val ACTION_SHUTDOWN = "ACTION_SHUTDOWN"
        const val ACTION_UPDATE_SETTINGS = "ACTION_UPDATE_SETTINGS"
        const val ACTION_UPDATE_AUTO_MODE = "ACTION_UPDATE_AUTO_MODE"
        const val ACTION_START_FROM_DEPARTURE = "ACTION_START_FROM_DEPARTURE"

        // Claves para Intent
        const val EXTRA_ROUTE_NAME = "EXTRA_ROUTE_NAME"
        const val EXTRA_ROUTE_ID = "EXTRA_ROUTE_ID"
        const val EXTRA_UPDATE_INTERVAL = "EXTRA_UPDATE_INTERVAL"
        const val EXTRA_UPDATE_DISTANCE = "EXTRA_UPDATE_DISTANCE"
        const val EXTRA_AUTO_MODE_ENABLED = "EXTRA_AUTO_MODE_ENABLED"

        // Última actividad conocida del usuario (toques en pantalla, screen on)
        @Volatile
        var lastUserActivityTimeMillis: Long = System.currentTimeMillis()
            private set

        fun reportUserActivity() {
            lastUserActivityTimeMillis = System.currentTimeMillis()
        }

        @Volatile
        private var activeInstance: LocationService? = null

        fun isServiceActive(): Boolean = activeInstance != null

        // Estado global expuesto en tiempo real para Compose
        private val _isTracking = MutableStateFlow(false)
        val isTracking = _isTracking.asStateFlow()

        private val _currentRouteId = MutableStateFlow<Int?>(null)
        val currentRouteId = _currentRouteId.asStateFlow()

        private val _latestLocation = MutableStateFlow<Location?>(null)
        val latestLocation = _latestLocation.asStateFlow()

        private val _elapsedTimeSeconds = MutableStateFlow(0L)
        val elapsedTimeSeconds = _elapsedTimeSeconds.asStateFlow()

        private val _currentDistanceMeters = MutableStateFlow(0.0)
        val currentDistanceMeters = _currentDistanceMeters.asStateFlow()

        private val _currentActivityMode = MutableStateFlow(ActivityMode.STOPPED)
        val currentActivityMode = _currentActivityMode.asStateFlow()

        private val _kineticProfile = MutableStateFlow(KineticProfile.TERRESTRIAL)
        val kineticProfile = _kineticProfile.asStateFlow()
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        BitaViTileService.requestUpdate(applicationContext)
        // 🛡️ Obtención simétrica de clave de descifrado para SQLCipher en segundo plano
        val dbPassphrase = try {
            val masterKey = MasterKey.Builder(this, AppConstants.Preferences.MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .setUserAuthenticationRequired(false)
                .build()

            val encryptedPrefs = EncryptedSharedPreferences.create(
                this,
                AppConstants.Preferences.ENCRYPTED_PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            encryptedPrefs.getString(AppConstants.Preferences.DB_PASSPHRASE_KEY, null)?.toByteArray()
        } catch (e: Exception) {
            Log.e(TAG, "🚨 Error crítico recuperando clave de cifrado en servicio", e)
            null
        }

        // Inicialización simétrica blindada
        val database = AppDatabase.getInstance(applicationContext, dbPassphrase)
        persistenceDelegate.attach(RouteRepository(database.routeDao()))


        // Cache de SharedPreferences para evitar I/O repetitivo en el Main Thread
        sharedPrefs = PreferenceManager.getDefaultSharedPreferences(this)

        // Delegado GPS: hilo dedicado, cliente fusionado y WakeLock
        locationConsumerJob = serviceScope.launch(Dispatchers.IO) {
            for (loc in locationChannel) {
                handleLocationSequentially(loc)
            }
        }
        gpsDelegate.initialize(
            onLocation = { location -> processNewLocation(location) },
            onPermissionError = {
                _isTracking.value = false
                stopSelf()
            }
        )

        proximityBleManager.init(this, sharedPrefs, contactUseCase)
        // Registrar receiver para detectar encendido de pantalla (actividad de usuario)
        val screenFilter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(
            applicationContext,
            screenStateReceiver,
            screenFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Inicializar el reconocimiento de actividad física para auto-arranque
        activityRecognitionManager = ActivityRecognitionManager(this)
        if (sharedPrefs.getBoolean("auto_mode", false)) {
            activityRecognitionManager?.startTrackingTransitions()
        }

        autoTrackingManager.setListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
            if (isAutoModeActive) {
                Log.i(TAG, "Reinicio START_STICKY con intent nulo: restaurando vigilancia automática.")
                ensureForeground()
                startPassiveTracking()
                return START_STICKY
            }
            stopSelf()
            return START_NOT_STICKY
        }
        val action = intent.action
        Log.d(TAG, "onStartCommand acción recibida: $action")

        // Asegurar que el servicio inicie en primer plano de inmediato (Requisito Android 12+)
        if (action != ACTION_SHUTDOWN) {
            ensureForeground()
        }

        try {
            when (action) {
                ACTION_SHUTDOWN -> {
                    shutdownService()
                }
                ACTION_START_PASSIVE -> {
                    startPassiveTracking()
                }
                ACTION_START -> {
                    val routeName = intent.getStringExtra(EXTRA_ROUTE_NAME) ?: "Ruta sin nombre"
                    val routeId = intent.getIntExtra(EXTRA_ROUTE_ID, -1)
                    val interval = intent.getLongExtra(EXTRA_UPDATE_INTERVAL, AppConstants.Location.DEFAULT_TRACKING_INTERVAL_MS)
                    val distance = intent.getFloatExtra(EXTRA_UPDATE_DISTANCE, AppConstants.Location.DEFAULT_TRACKING_DISTANCE_METERS)
                    startTracking(routeName, routeId, interval, distance)
                }
                ACTION_PAUSE -> {
                    pauseTracking()
                }
                ACTION_STOP -> {
                    stopTracking()
                }
                ACTION_UPDATE_SETTINGS -> {
                    val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
                    handleUpdateAutoMode(isAutoModeActive)
                    if (!sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                        watchHeartbeatJob?.cancel()
                        notificationDelegate.cancelWatchStatusNotification()
                    } else if (watchHeartbeatJob?.isActive != true) {
                        startWatchHeartbeatLoop()
                    }
                }
                ACTION_UPDATE_AUTO_MODE -> {
                    val isEnabled = intent.getBooleanExtra(EXTRA_AUTO_MODE_ENABLED, sharedPrefs.getBoolean("auto_mode", false))
                    handleUpdateAutoMode(isEnabled)
                }
                ACTION_START_FROM_DEPARTURE -> {
                    handleDepartureTriggered()
                }
                ACTION_AUTO_START_FROM_TRANSITION -> {
                    val detectedActivity = intent.getIntExtra(EXTRA_DETECTED_ACTIVITY, -1)
                    handleAutoStartFromTransition(detectedActivity)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error en onStartCommand: ${e.message}")
            e.printStackTrace()
        }

        return START_STICKY
    }

    private fun startPassiveTracking() {
        val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
        if (!isAutoModeActive && !_isTracking.value) {
            Log.i(TAG, "startPassiveTracking: auto_mode inactivo y no hay grabación. Apagando servicio en limpio (0% batería).")
            shutdownService()
            return
        }

        // En modo pasivo, liberar el WakeLock para permitir Doze (0% bateria parada)
        gpsDelegate.setTrackingActive(false)
        if (isAutoModeActive) {
            activityRecognitionManager?.startTrackingTransitions()
        }

        val statusText = if (isAutoModeActive) "Activo · Vigilando salidas (Modo Automático)" else "Activo en segundo plano"
        val notification = notificationDelegate.buildNotification(
            title = getString(R.string.notification_service_title),
            content = statusText,
            isTracking = false
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        BitaViTileService.requestUpdate(applicationContext)

        // Anclar geocerca de salida si tenemos coordenada de reposo
        _latestLocation.value?.let { loc ->
            if (isAutoModeActive && !departureWatcherManager.isCurrentlyWatching()) {
                departureWatcherManager.startWatchingDeparture(loc.latitude, loc.longitude)
            }
        }

        // Solicitar actualizaciones pasivas equilibradas (15s, 10m) para no agotar la batería
        gpsDelegate.requestLocationUpdates(15000L, 10f)
        if (lastWatchSummaryTimeMillis == 0L) {
            lastWatchSummaryTimeMillis = System.currentTimeMillis()
        }
        startWatchHeartbeatLoop()
    }

    private fun startTracking(
        routeName: String,
        routeId: Int,
        interval: Long,
        distance: Float,
        initialDistanceOverride: Double? = null
    ) {
        if (_isTracking.value) return // Ya está en marcha

        // Detener geocerca de salida activa ya que entramos en seguimiento continuo
        departureWatcherManager.stopWatching()

        // Mantener la CPU despierta SIN limite durante la grabacion (no se corta a las 25h)
        gpsDelegate.setTrackingActive(true)

        // Limpiar buffer de pre-grabación y estado de paradas cortas previas
        sessionManager.clearPreRecordingBuffer()
        shortStopMarkManager.resetEvaluation()
        isStoppingSession.set(false)

        _isTracking.value = true
        _currentRouteId.value = routeId
        activeRouteName = routeName
        routeStartTimeMillis = System.currentTimeMillis()

        // Iniciar en primer plano mostrando la notificación obligatoria con cronómetro en vivo
        val notification = notificationDelegate.buildNotification(
            title = routeName,
            content = "Calculando ubicación...",
            isTracking = true,
            startTimeMillis = routeStartTimeMillis
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        BitaViTileService.requestUpdate(applicationContext)

        serviceScope.launch {
            drainLocationChannel()
            val startResult = sessionCoordinator.startSession(
                routeId = routeId,
                initialDistanceOverride = initialDistanceOverride
            )
            _currentDistanceMeters.value = startResult.totalDistanceMeters

            gpsDelegate.requestLocationUpdates(interval, distance)
            lastWatchSummaryTimeMillis = System.currentTimeMillis()
            if (sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                notificationDelegate.sendWatchStatusNotification(
                    title = "BitaVi • Seguimiento activo",
                    content = "Ruta: $routeName"
                )
            }
            startTimer()
            startGpsWatchdog()
            startWatchHeartbeatLoop()
        }
    }

    private fun drainLocationChannel() {
        while (locationChannel.tryReceive().isSuccess) {
            // Descartar fixes antiguos acumulados antes de iniciar o cerrar la sesión
        }
    }

    private fun processNewLocation(location: Location) {
        // Actualizamos siempre la ubicación "Live" para la UI
        _latestLocation.value = location

        // Marcar que el GPS sigue activo (antes de cualquier filtro)
        lastGpsUpdateTimeMillis = System.currentTimeMillis()
        // Watchdog: Monitoreo de salud GNSS para detección de pérdida de señal
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsTickTime = SystemClock.elapsedRealtime()
            if (isSignalLost) {
                isSignalLost = false
                _currentActivityMode.value = preAlertActivityMode
                Log.d(TAG, "Señal GPS recuperada. Restaurando modo: $preAlertActivityMode")
                if (_isTracking.value) {
                    sendWatchSummary(customTitle = "BitaVi • Señal GPS recuperada")
                }
            }
        }

        // Encolar copia inmutable para procesamiento estrictamente secuencial en IO
        locationChannel.trySend(Location(location))
    }

    private suspend fun handleLocationSequentially(location: Location) {
        try {
            val now = System.currentTimeMillis()
            val rawTimestamp = if (location.time > 0L) location.time else now
            val fix = TrackingSessionCoordinator.GeoFix(
                latitude = location.latitude,
                longitude = location.longitude,
                altitude = location.altitude,
                speed = location.speed,
                accuracy = location.accuracy,
                timestamp = rawTimestamp
            )

            val trackingSnapshot = _isTracking.value
            val result = sessionCoordinator.processFix(
                fix = fix,
                isTracking = trackingSnapshot,
                nowMs = now
            )

            _kineticProfile.value = result.kineticProfile
            if (trackingSnapshot && result.activeRouteId != null) {
                _currentDistanceMeters.value = result.totalDistanceMeters
            }

            if (!result.passedKinematicAndPlausibility || result.resolvedFix == null) {
                return
            }

            val resolvedLocation = Location(location).apply {
                latitude = result.resolvedFix.latitude
                longitude = result.resolvedFix.longitude
                speed = if (result.isStationary) 0f else result.resolvedFix.speed
                if (time <= 0L) time = result.resolvedFix.timestamp
            }

            val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
            val isNearMeEnabled = sharedPrefs.getBoolean("near_me_enabled", false)

            // Actualizar Activity Mode con la velocidad computada (delegado a ActivityModeManager)
            val newMode = activityModeManager.evaluate(
                speedKmh = result.computedSpeedMps * 3.6f,
                timestamp = now,
                upgradeMs = TIME_TO_UPGRADE,
                downgradeMs = TIME_TO_DOWNGRADE
            )
            if (newMode != null) {
                _currentActivityMode.value = newMode
            }

            // --- MARCADOR DE PARADAS CORTAS ---
            if (_isTracking.value) {
                shortStopMarkManager.processCinematicInput(
                    location = resolvedLocation,
                    speedKmh = result.computedSpeedMps * 3.6f,
                    timestamp = now,
                    shortStopDelayMs = SHORT_STOP_DELAY_MS,
                    stopToleranceMs = STOP_TOLERANCE_MS
                )
            }

            // --- LÓGICA "CERCA DE MÍ" ---
            if (isNearMeEnabled) {
                checkProximityToFavorites(location)
            }

            // --- BLE PROXIMITY (delegado a ProximityBleManager) ---
            proximityBleManager.ensureBleProximity(isServiceTracking = _isTracking.value)

            // LÓGICA DE MOVIMIENTO SOSTENIDO (delegada a AutoTrackingManager)
            if (isAutoModeActive && !_isTracking.value) {
                autoTrackingManager.processMovementSustained(
                    location = resolvedLocation,
                    computedSpeedMps = result.computedSpeedMps,
                    isAutoModeActive = isAutoModeActive,
                    isTracking = _isTracking.value,
                    sessionManager = sessionManager
                )
                if (resolvedLocation.accuracy <= TOLERANT_ACCURACY) {
                    val isStationary = result.computedSpeedMps < 0.28f || _currentActivityMode.value == ActivityMode.STOPPED
                    if (!departureWatcherManager.isCurrentlyWatching() &&
                        isStationary &&
                        resolvedLocation.accuracy <= AppConstants.Location.TOLERANT_GPS_ACCURACY_METERS
                    ) {
                        departureWatcherManager.startWatchingDeparture(
                            resolvedLocation.latitude,
                            resolvedLocation.longitude
                        )
                    }
                }
            }

            if (result.persisted && result.activeRouteId != null) {
                updateServiceNotification(result.activeRouteId)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error procesando ubicación de forma secuencial: ${e.message}")
        }
    }


    private fun checkProximityToFavorites(currentLocation: Location) {
        val now = System.currentTimeMillis()
        if (now - lastNotificationTime < NOTIFICATION_COOLDOWN_MS) return

        serviceScope.launch {
            try {
                // Obtener favoritos de la base de datos de forma síncrona/segura
                val favorites = persistenceDelegate.allSavedLocationsOnce()
                for (fav in favorites) {
                    val favLoc = Location("temp").apply {
                        latitude = fav.latitude
                        longitude = fav.longitude
                    }
                    val distance = currentLocation.distanceTo(favLoc)
                    if (distance < PROXIMITY_THRESHOLD_METERS) {
                        if (fav.id != lastNotifiedFavoriteId || (now - lastNotificationTime > NOTIFICATION_COOLDOWN_MS)) {
                            notificationDelegate.sendProximityNotification(fav)
                            lastNotifiedFavoriteId = fav.id
                            lastNotificationTime = now
                            break // Solo una notificación por vez
                        }
                    }
                }
            } catch (_: Exception) { }
        }
    }

    // ─── BLE Proximity (Módulo 3B) ─────────────────────────────────

    override fun onBleContactDetected(contactName: String, distanceMeters: Double) {
        Log.d("BitaVi_Core", "Contacto BLE detectado: $contactName a ${distanceMeters.toInt()}m")
    }
    private fun startWatchHeartbeatLoop() {
        watchHeartbeatJob?.cancel()
        if (!sharedPrefs.getBoolean("watch_monitor_enabled", true)) return
        watchHeartbeatJob = serviceScope.launch {
            while (isActive) {
                delay(10.seconds)
                if (!sharedPrefs.getBoolean("watch_monitor_enabled", true)) continue
                val now = System.currentTimeMillis()
                if ((now - lastWatchSummaryTimeMillis) >= getWatchSummaryIntervalMillis()) {
                    sendWatchSummary()
                }
            }
        }
    }

    private fun sendWatchSummary(customTitle: String? = null, isAlert: Boolean = false) {
        if (!sharedPrefs.getBoolean("watch_monitor_enabled", true)) return
        val now = System.currentTimeMillis()
        lastWatchSummaryTimeMillis = now

        if (!_isTracking.value) {
            val isAutoMode = sharedPrefs.getBoolean("auto_mode", false)
            val title = customTitle ?: if (isAutoMode) "BitaVi • Vigilando salidas" else "BitaVi • Servicio activo"
            val hasRecentFix = lastGpsUpdateTimeMillis > 0L && (now - lastGpsUpdateTimeMillis) < 90_000L
            val acc = _latestLocation.value?.accuracy?.toInt()
            val signalText = when {
                hasRecentFix && acc != null -> "En espera • GPS ±${acc}m"
                hasRecentFix -> "En espera • GPS OK"
                else -> "En espera • Sin fix reciente"
            }
            notificationDelegate.sendWatchStatusNotification(
                title = title,
                content = signalText,
                isAlert = isAlert
            )
            return
        }

        val km = sessionManager.getTotalDistance() / 1000.0
        val formattedDistance = String.format(Locale.US, "%.2f km", km)
        val formattedTime = formatElapsedTime(_elapsedTimeSeconds.value)
        val mode = _currentActivityMode.value
        val signalText = if (mode == ActivityMode.SIN_SENAL) {
            "Sin señal"
        } else {
            val acc = _latestLocation.value?.accuracy?.toInt()
            if (acc != null) "GPS ±${acc}m" else "GPS OK"
        }
        val title = customTitle ?: "BitaVi • ${formatWatchActivityLabel(mode)}"
        notificationDelegate.sendWatchStatusNotification(
            title = title,
            content = "$formattedDistance • $formattedTime • $signalText",
            isAlert = isAlert
        )
    }

    private fun formatWatchActivityLabel(mode: ActivityMode): String = when (mode) {
        ActivityMode.WALKING -> "Caminando"
        ActivityMode.BIKING -> "En bicicleta"
        ActivityMode.DRIVING -> "En vehículo"
        ActivityMode.SIN_SENAL -> "Sin señal GPS"
        ActivityMode.STOPPED -> "Detenido"
    }

    private fun updateServiceNotification(routeId: Int) {
        serviceScope.launch {
            val route = persistenceDelegate.getRouteById(routeId) ?: return@launch
            val km = sessionManager.getTotalDistance() / 1000.0
            val formattedDistance = String.format(Locale.US, "%.2f km", km)
            val formattedTime = formatElapsedTime(_elapsedTimeSeconds.value)
            notificationDelegate.notifyTracking(
                title = route.name,
                content = "Distancia: $formattedDistance | Tiempo: $formattedTime",
                isTracking = true,
                startTimeMillis = routeStartTimeMillis
            )
        }
    }
    private fun startTimer() {
        timerJob?.cancel()
        startTimeMillis = System.currentTimeMillis() - (_elapsedTimeSeconds.value * 1000L)
        timerJob = serviceScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                val elapsed = (now - startTimeMillis) / 1000L
                _elapsedTimeSeconds.value = elapsed

                // COMPROBACIÓN 1: Inactividad (5 minutos sin movimiento real válido) - SOLO EN MODO AUTOMÁTICO
                val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
                if (isAutoModeActive && _isTracking.value) {
                    val autoStopDecision = sessionCoordinator.evaluateAutoStopTick(now)
                    if (autoStopDecision != null && autoStopDecision.shouldClose) {
                        Log.i(
                            TAG,
                            "Auto-stop confirmado tras inactividad (duración=${autoStopDecision.stopDurationMs}ms, muestras=${autoStopDecision.sampleCount}, deriva=${autoStopDecision.centroidDriftMeters.toInt()}m)."
                        )
                        val autoStopSummary = if (
                            autoStopDecision.confirmedStill &&
                            autoStopDecision.centroidLat != null &&
                            autoStopDecision.centroidLon != null
                        ) {
                            RouteRepository.AutoStopSummary(
                                latitude = autoStopDecision.centroidLat,
                                longitude = autoStopDecision.centroidLon,
                                durationMs = autoStopDecision.stopDurationMs,
                                timestamp = now
                            )
                        } else {
                            null
                        }
                        stopTrackingWithAutoRestart(autoStopSummary)
                        break
                    }
                }

                // COMPROBACIÓN 2: Límite diario (24 horas)
                if (_isTracking.value && (now - routeStartTimeMillis) > 24 * 60 * 60 * 1000) {
                    Log.d(TAG, "Límite de 24hs alcanzado. Rotando segmento de ruta.")
                    rotateDailyRoute()
                }

                // COMPROBACIÓN 3: Watchdog GPS silencioso (Doze batching)
                if (!_isTracking.value && (now - lastGpsUpdateTimeMillis) > 120_000L) {
                    Log.d(TAG, "GPS silencioso por " + ((now - lastGpsUpdateTimeMillis) / 1000L) + "s. Reiniciando canal de ubicación.")
                    gpsDelegate.removeLocationUpdates()
                    gpsDelegate.requestLocationUpdates(5000L, 2f)
                }

                delay(1.seconds) // Revisar cada 1 segundo
            }
        }
    }

    /**
     * Watchdog de Seguridad GNSS. Monitorea la salud del satelite en segundo plano.
     * Evalua cada 5s si pasaron 15s sin actualizacion del GPS_PROVIDER.
     */
    private fun startGpsWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive) {
                delay(5.seconds)
                if (lastGpsTickTime > 0 && _currentActivityMode.value != ActivityMode.STOPPED && _currentActivityMode.value != ActivityMode.SIN_SENAL) {
                    val timeSinceLastFix = SystemClock.elapsedRealtime() - lastGpsTickTime
                    if (timeSinceLastFix > 15000L && !isSignalLost) {
                        isSignalLost = true
                        preAlertActivityMode = _currentActivityMode.value
                        _currentActivityMode.value = ActivityMode.SIN_SENAL
                        Log.w(TAG, "Senhal GPS perdida por " + (timeSinceLastFix/1000) + "s. Modo conmutado a SIN_SENAL.")
                        if (_isTracking.value) {
                            sendWatchSummary(customTitle = "BitaVi • Sin señal GPS", isAlert = true)
                        }
                    }
                }
            }
        }
    }
    private fun stopTrackingWithAutoRestart(autoStopSummary: RouteRepository.AutoStopSummary? = null) {
        val anchorLocation = if (autoStopSummary != null) {
            Location("auto_stop_centroid").apply {
                latitude = autoStopSummary.latitude
                longitude = autoStopSummary.longitude
                time = autoStopSummary.timestamp
                accuracy = _latestLocation.value?.accuracy ?: 10f
            }
        } else {
            _latestLocation.value
        }
        autoTrackingManager.setAutoRestartAnchor(anchorLocation)
        stopTracking(autoStopSummary = autoStopSummary)
    }


    override fun onMovementSustainedTriggered(snapshot: List<TrackingSessionManager.BufferPoint>) {
        Log.i(TAG, "AutoTrackingManager: Movimiento sostenido detectado. Iniciando pipeline...")
        triggerAutomaticTracking(snapshot) { filteredBpList ->
            val pointsToBackfill = filteredBpList.map { bp ->
                LocationPoint(id = 0, routeId = 0,
                    latitude = bp.latitude, longitude = bp.longitude,
                    speed = bp.speed, altitude = bp.altitude,
                    timestamp = bp.timestamp
                )
            }
            startAutoNewRoute(pointsToBackfill)
        }
    }

    private fun rotateDailyRoute() {
        serviceScope.launch {
            drainLocationChannel()
            val stopResult = sessionCoordinator.stopSession(
                activityModeName = activityModeManager.getCurrentMode().name,
                autoStopSummary = null,
                flushShortStopOnManual = true
            )
            if (stopResult.wasActive && stopResult.routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                val finalKm = String.format(Locale.US, "%.2f km", stopResult.finalDistanceMeters / 1000.0)
                val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                notificationDelegate.sendWatchStatusNotification(
                    title = "BitaVi • Ruta guardada",
                    content = "$finalKm • $finalTime"
                )
            }
            val currentSpeed = sessionCoordinator.getLastComputedSpeedMps()
            val isStopped = _currentActivityMode.value == ActivityMode.STOPPED ||
                currentSpeed <= AppConstants.Location.AUTO_STOP_SPEED_MPS
            if (isStopped && !stopResult.routeSaved) {
                withContext(Dispatchers.Main) {
                    _isTracking.value = false
                    _currentRouteId.value = null
                    _elapsedTimeSeconds.value = 0L
                    _currentDistanceMeters.value = 0.0
                    BitaViTileService.requestUpdate(applicationContext)
                    startPassiveTracking()
                }
            } else {
                // Iniciar una nueva inmediatamente
                startAutoNewRoute()
            }
        }
    }

    private fun triggerAutomaticTracking(
        bufferSnapshot: List<TrackingSessionManager.BufferPoint>,
        onHistoryProcessed: (List<TrackingSessionManager.BufferPoint>) -> Unit
    ) {
        if (bufferSnapshot.isEmpty()) {
            Log.i(TAG, "Buffer de pre-grabación vacío. Iniciando ruta automática de inmediato con coordenada actual.")
            onHistoryProcessed(emptyList())
            return
        }

        serviceScope.launch(Dispatchers.IO) {
            val cleanPipeline = GpsFilterPipeline(
                CinematicFilterManager(
                    maxAllowedSpeedMps = AppConstants.Location.MAX_SPEED_METERS_PER_SECOND.toDouble(),
                    autoStopSpeedMps = AppConstants.Location.AUTO_STOP_SPEED_MPS.toDouble()
                ),
                StationaryAnchorManager(),
                StationaryModeManager()
            )

            val filteredHistory = bufferSnapshot.mapNotNull { bp ->
                cleanPipeline.processLocation(bp)
            }

            withContext(Dispatchers.Main) {
                onHistoryProcessed(filteredHistory)
            }
        }
    }
    private fun startAutoNewRoute(backfillPoints: List<LocationPoint> = emptyList()) {
        serviceScope.launch {
            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
            val newName = "Auto-Ruta $dateStr"
            val newRouteId = persistenceDelegate.startNewRoute(newName)
            // Insertar los puntos del buffer (backfill) o la última ubicación actual asociada a la nueva ruta
            val pointsToInsert = if (backfillPoints.isNotEmpty()) {
                backfillPoints.map { point ->
                    point.copy(
                        routeId = newRouteId,
                        id = 0
                    )
                }
            } else {
                _latestLocation.value?.let { loc ->
                    listOf(
                        LocationPoint(
                            id = 0,
                            routeId = newRouteId,
                            latitude = loc.latitude,
                            longitude = loc.longitude,
                            speed = loc.speed,
                            altitude = loc.altitude,
                            timestamp = loc.time
                        )
                    )
                } ?: emptyList()
            }

            var initialDistance = 0.0
            if (pointsToInsert.isNotEmpty()) {
                // Esperar explícitamente la persistencia del backfill antes de arrancar la sesión
                withContext(Dispatchers.IO) {
                    persistenceDelegate.addLocationPoints(pointsToInsert)
                }
                for (i in 0 until pointsToInsert.size - 1) {
                    val p1 = pointsToInsert[i]
                    val p2 = pointsToInsert[i + 1]
                    val results = FloatArray(1)
                    Location.distanceBetween(p1.latitude, p1.longitude, p2.latitude, p2.longitude, results)
                    initialDistance += results[0].toDouble()
                }
                if (initialDistance > 0.0) {
                    persistenceDelegate.getRouteById(newRouteId)?.let { route ->
                        persistenceDelegate.updateRoute(route.copy(distanceMeters = initialDistance))
                    }
                }
            }

            withContext(Dispatchers.Main) {
                // Limpiar contadores pero mantener el servicio vivo
                _elapsedTimeSeconds.value = 0L
                _currentDistanceMeters.value = initialDistance
                // Reiniciar seguimiento con el nuevo ID preservando initialDistance
                _isTracking.value = false
                startTracking(
                    routeName = newName,
                    routeId = newRouteId,
                    interval = AppConstants.Location.DEFAULT_TRACKING_INTERVAL_MS,
                    distance = AppConstants.Location.DEFAULT_TRACKING_DISTANCE_METERS,
                    initialDistanceOverride = initialDistance
                )
            }
        }
    }

    private fun pauseTracking() {
        gpsDelegate.removeLocationUpdates()
        gpsDelegate.setTrackingActive(false)
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()
        isSignalLost = false
        _isTracking.value = false
        BitaViTileService.requestUpdate(applicationContext)
        shortStopMarkManager.resetEvaluation()
        // 🛡️ DOBLE CANDADO ATÓMICO: Reinicio inmediato y síncrono de velocidad y estado
        _currentActivityMode.value = ActivityMode.STOPPED
        activityModeManager.reset()
        _latestLocation.value = _latestLocation.value?.let { loc ->
            Location(loc).apply { speed = 0f }
        }
    }

    private fun stopTracking(autoStopSummary: RouteRepository.AutoStopSummary? = null) {
        if (!isStoppingSession.compareAndSet(false, true)) {
            Log.d(TAG, "stopTracking ignorado: cierre ya en progreso.")
            return
        }

        gpsDelegate.removeLocationUpdates()
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()
        drainLocationChannel()

        // Liberar WakeLock (grabacion detenida)
        gpsDelegate.setTrackingActive(false)

        serviceScope.launch {
            try {
                val stopResult = sessionCoordinator.stopSession(
                    activityModeName = activityModeManager.getCurrentMode().name,
                    autoStopSummary = autoStopSummary,
                    flushShortStopOnManual = (autoStopSummary == null)
                )
                if (stopResult.wasActive && stopResult.routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                    val finalKm = String.format(Locale.US, "%.2f km", stopResult.finalDistanceMeters / 1000.0)
                    val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                    notificationDelegate.sendWatchStatusNotification(
                        title = "BitaVi • Ruta guardada",
                        content = "$finalKm • $finalTime"
                    )
                }

                // Reiniciar estados una vez confirmado el guardado
                withContext(Dispatchers.Main) {
                    _isTracking.value = false
                    BitaViTileService.requestUpdate(applicationContext)
                    _currentRouteId.value = null
                    // 🛡️ DOBLE CANDADO ATÓMICO: Mantener última ubicación en el mapa pero con velocidad cero
                    _latestLocation.value = _latestLocation.value?.let { loc ->
                        Location(loc).apply { speed = 0f }
                    }
                    _elapsedTimeSeconds.value = 0L
                    _currentDistanceMeters.value = 0.0

                    // Purgar alertas y restablecer el modo síncronamente
                    isSignalLost = false
                    _currentActivityMode.value = ActivityMode.STOPPED
                    activityModeManager.reset()
                    // Si el modo automático NO está activo, APAGAR TOTALMENTE EL SERVICIO
                    val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
                    if (!isAutoModeActive) {
                        Log.i(TAG, "Modo automático inactivo al detener ruta: apagando servicio en limpio (0% batería).")
                        shutdownService()
                    } else {
                        // Modo automático activo: vigilar salidas y volver a espera pasiva
                        startPassiveTracking()
                    }
                }
            } finally {
                isStoppingSession.set(false)
            }
        }
    }

    private fun handleDepartureTriggered() {
        val autoModeActive = sharedPrefs.getBoolean("auto_mode", false)
        if (!autoModeActive || _isTracking.value) return

        Log.i(TAG, "¡Salida de perímetro confirmada por Geofence! Despertando e iniciando ruta automática.")
        departureWatcherManager.stopWatching()
        startAutoNewRoute()
    }

    private fun handleUpdateAutoMode(enabled: Boolean) {
        Log.d(TAG, "handleUpdateAutoMode recibido: enabled=$enabled (isTracking=${_isTracking.value})")
        if (!enabled) {
            departureWatcherManager.stopWatching()
            activityRecognitionManager?.stopTrackingTransitions()
            if (!_isTracking.value) {
                shutdownService()
            }
        } else {
            activityRecognitionManager?.startTrackingTransitions()
            if (!_isTracking.value) {
                startPassiveTracking()
            }
        }
    }

    private fun handleAutoStartFromTransition(activityType: Int) {
        if (activityType == -1) return
        val autoModeActive = sharedPrefs.getBoolean("auto_mode", false)
        if (autoModeActive && !_isTracking.value) {
            Log.i(TAG, "Transición de actividad ($activityType) detectada: verificando desplazamiento real en modo pasivo.")
            startPassiveTracking()
        }
    }

    private fun shutdownService() {
        Log.d(TAG, "Iniciando apagado total del servicio (0% RAM / 0% batería).")
        gpsDelegate.removeLocationUpdates()
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()
        drainLocationChannel()
        activityRecognitionManager?.stopTrackingTransitions()
        departureWatcherManager.stopWatching()
        gpsDelegate.setTrackingActive(false)

        serviceScope.launch {
            val stopResult = sessionCoordinator.stopSession(
                activityModeName = activityModeManager.getCurrentMode().name,
                autoStopSummary = null,
                flushShortStopOnManual = true
            )
            if (stopResult.wasActive && stopResult.routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                val finalKm = String.format(Locale.US, "%.2f km", stopResult.finalDistanceMeters / 1000.0)
                val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                notificationDelegate.sendWatchStatusNotification(
                    title = "BitaVi • Ruta guardada",
                    content = "$finalKm • $finalTime"
                )
            }
            withContext(Dispatchers.Main) {
                _isTracking.value = false
                _currentRouteId.value = null
                _elapsedTimeSeconds.value = 0L
                _currentDistanceMeters.value = 0.0
                stopForeground(STOP_FOREGROUND_REMOVE)
                BitaViTileService.requestUpdate(applicationContext)
                stopSelf()
            }
        }
    }

    private fun ensureForeground() {
        val notification = if (_isTracking.value && routeStartTimeMillis > 0L) {
            notificationDelegate.buildNotification(
                title = activeRouteName.ifBlank { getString(R.string.notification_service_title) },
                content = "Grabando ruta...",
                isTracking = true,
                startTimeMillis = routeStartTimeMillis
            )
        } else {
            notificationDelegate.buildNotification(
                getString(R.string.notification_service_title),
                getString(R.string.notification_service_description)
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun formatElapsedTime(seconds: Long): String {
        val hr = TimeUnit.SECONDS.toHours(seconds)
        val min = TimeUnit.SECONDS.toMinutes(seconds) % 60
        val sec = seconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hr, min, sec)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        BitaViTileService.requestUpdate(applicationContext)
        activityModeManager.reset()
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()
        locationConsumerJob?.cancel()
        locationChannel.close()
        serviceScope.cancel()

        // Liberar el delegado GPS (updates + WakeLock + hilo dedicado)
        gpsDelegate.shutdown()
        // Liberar BLE Proximity (delegado a ProximityBleManager)
        proximityBleManager.clearAll()

        // Desregistrar receiver de pantalla
        try { unregisterReceiver(screenStateReceiver) } catch (_: Exception) { }

        shortStopMarkManager.clearAll()
        autoTrackingManager.clearAll()

        super.onDestroy()
    }
}




