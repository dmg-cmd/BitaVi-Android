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
import com.aistudio.localizador.location.manager.TopStatusOverlayManager
import com.aistudio.localizador.location.manager.ProximityBleManager
import com.google.android.gms.location.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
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

    private var lastValidLocation: Location? = null
    private var lastPersistedLocation: Location? = null

    private var timerJob: Job? = null
    private var watchHeartbeatJob: Job? = null
    private var startTimeMillis: Long = 0L
    private var lastWatchSummaryTimeMillis: Long = 0L

    private fun getWatchSummaryIntervalMillis(): Long {
        val minutes = sharedPrefs.getInt("watch_monitor_interval_min", 5).coerceIn(1, 60)
        return minutes * 60_000L
    }
    private var lastMovementTimeMillis: Long = System.currentTimeMillis()
    private var lastGpsUpdateTimeMillis: Long = System.currentTimeMillis()
    private var lastGpsTickTime: Long = 0L
    private var isSignalLost: Boolean = false
    private var preAlertActivityMode: ActivityMode = ActivityMode.STOPPED
    private var watchdogJob: Job? = null
    private var routeStartTimeMillis: Long = 0L
    private var isWaitingForMovement: Boolean = false
    private var activeRouteName: String = "Ruta"


    @Volatile private var lastRealMovementTime = System.currentTimeMillis()

    private var lastComputedSpeedMps = 0f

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

    companion object {
        private const val TAG = "LocationService"
        private const val CHANNEL_ID = "location_tracking_channel"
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

        // Estado de visibilidad de la app para el indicador superior flotante
        @Volatile
        private var isAppInForeground: Boolean = false

        @Volatile
        private var activeInstance: LocationService? = null

        fun setAppInForeground(inForeground: Boolean) {
            isAppInForeground = inForeground
            activeInstance?.refreshTopOverlay()
        }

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

    private lateinit var topStatusOverlayManager: TopStatusOverlayManager

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        topStatusOverlayManager = TopStatusOverlayManager(applicationContext)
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
        refreshTopOverlay()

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

    private fun startTracking(routeName: String, routeId: Int, interval: Long, distance: Float) {
        if (_isTracking.value) return // Ya está en marcha

        // Detener geocerca de salida activa ya que entramos en seguimiento continuo
        departureWatcherManager.stopWatching()

        // Mantener la CPU despierta SIN limite durante la grabacion (no se corta a las 25h)
        gpsDelegate.setTrackingActive(true)

        // Limpiar buffer de pre-grabación si el usuario inicia manualmente
        sessionManager.clearPreRecordingBuffer()

        _isTracking.value = true
        sessionManager.startSession(routeId.toLong())
        _currentRouteId.value = routeId
        activeRouteName = routeName
        routeStartTimeMillis = System.currentTimeMillis()
        lastMovementTimeMillis = System.currentTimeMillis()
        isWaitingForMovement = false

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
        refreshTopOverlay()

        serviceScope.launch {
            // Si la ruta ya existía, recuperamos su distancia histórica para continuar acumulando
            val existingRoute = persistenceDelegate.getRouteById(routeId)
            sessionManager.setInitialDistance(existingRoute?.distanceMeters ?: 0.0)
            _currentDistanceMeters.value = sessionManager.getTotalDistance()

            filterPipeline.reset()
            filterPipeline.stationaryMode.forceExitStationary()

            // Consultar las coordenadas previas para tener continuidad si es una reanudación
            val previousPoints = persistenceDelegate.getPreviousPoints(routeId)
            if (previousPoints.isNotEmpty()) {
                val lastPoint = previousPoints.last()
                val restoredLocation = Location("gps").apply {
                    latitude = lastPoint.latitude
                    longitude = lastPoint.longitude
                    altitude = lastPoint.altitude
                    time = lastPoint.timestamp
                }
                lastValidLocation = restoredLocation
                lastPersistedLocation = Location(restoredLocation)
            } else {
                lastValidLocation = null
                lastPersistedLocation = null
            }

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

    private fun processNewLocation(location: Location) {
        // Actualizamos siempre la ubicación "Live" para la UI
        _latestLocation.value = location

        // Marcar que el GPS sigue activo (antes de cualquier filtro)
        lastGpsUpdateTimeMillis = System.currentTimeMillis()
        // Watchdog: Monitoreo de salud GNSS para deteccion de perdida de senhal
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
        lastUserActivityTimeMillis = System.currentTimeMillis()

        // Fase 1: Precisión mínima - umbral dinámico según perfil cinemático (Vuelo: 80m)
        val kineticProfile = filterPipeline.getCurrentProfile()
        _kineticProfile.value = kineticProfile
        val isAeronauticTransition = (location.hasSpeed() && location.speed > AppConstants.Location.FLIGHT_TRIGGER_SPEED_MPS) ||
                (location.hasAltitude() && location.altitude > AppConstants.Location.FLIGHT_MIN_ALTITUDE_METERS)
        val maxInitialAccuracy = if (kineticProfile == KineticProfile.FLIGHT || isAeronauticTransition) {
            AppConstants.Location.FLIGHT_MAX_ACCURACY_METERS
        } else {
            AppConstants.Location.MAX_POCKET_ACCURACY_METERS
        }
        if (location.accuracy > maxInitialAccuracy) {
            Log.d(TAG, "Fase 1: Punto descartado por baja precisión: ${location.accuracy}m (perfil: $kineticProfile)")
            return
        }

        // Fase 2: Pipeline unificado de filtrado cinemático y anclaje estacionario (JVM-Safe)
        val rawTimestamp = if (location.time > 0L) location.time else System.currentTimeMillis()
        val rawBp = TrackingSessionManager.BufferPoint(location.latitude, location.longitude, location.accuracy, location.speed, location.altitude, rawTimestamp)
        val processedBp = filterPipeline.processLocation(rawBp) ?: return
        val isStationaryState = kineticProfile != KineticProfile.FLIGHT &&
            filterPipeline.stationaryMode.isStationary.value
        val anchoredLocation = Location(location).apply {
            latitude = processedBp.latitude
            longitude = processedBp.longitude
            if (isStationaryState) speed = 0f
            if (time <= 0L) time = rawTimestamp
        }

        // Guarda de contingencia: forzar parada si 3 min de precision degradada (>25m).
        // Suprimida en perfil FLIGHT para no cortar rutas aéreas por atenuación de la fuselaje.
        if (kineticProfile != KineticProfile.FLIGHT && filterPipeline.shouldForceStop(location)) {
            Log.w(TAG, "Guarda de 3min activada. Forzando parada automatica por degradacion de senhal en interiores.")
            stopTrackingWithAutoRestart()
            return
        }

        val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
        val isNearMeEnabled = sharedPrefs.getBoolean("near_me_enabled", false)

        // Calcular velocidad entre puntos usando lastValidLocation (más fiable que location.speed)
        lastComputedSpeedMps = if (lastValidLocation != null) {
            val dist = lastValidLocation!!.distanceTo(anchoredLocation)
            val time = anchoredLocation.time - lastValidLocation!!.time
            if (time > 0) dist / (time / 1000f) else if (location.hasSpeed()) location.speed else 0f
        } else if (location.hasSpeed() && location.speed > 0f) {
            location.speed
        } else 0f

        // Actualizar lastRealMovementTime solo cuando hay velocidad real (Módulo 3C)
        if (lastComputedSpeedMps > AppConstants.Location.AUTO_STOP_SPEED_MPS) {
            lastRealMovementTime = System.currentTimeMillis()
        }

        // Actualizar Activity Mode con la velocidad computada (delegado a ActivityModeManager)
        val newMode = activityModeManager.evaluate(
            speedKmh = lastComputedSpeedMps * 3.6f,
            timestamp = System.currentTimeMillis(),
            upgradeMs = TIME_TO_UPGRADE,
            downgradeMs = TIME_TO_DOWNGRADE
        )
        if (newMode != null) { _currentActivityMode.value = newMode }

        // --- MARCADOR DE PARADAS CORTAS ---
        if (_isTracking.value) {
            shortStopMarkManager.processCinematicInput(
                location = location,
                speedKmh = lastComputedSpeedMps * 3.6f,
                timestamp = System.currentTimeMillis(),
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
        // LOGICA DE MOVIMIENTO SOSTENIDO (delegada a AutoTrackingManager)
        if (isAutoModeActive && !_isTracking.value) {
            autoTrackingManager.processMovementSustained(
                location = anchoredLocation,
                computedSpeedMps = lastComputedSpeedMps,
                isAutoModeActive = isAutoModeActive,
                isTracking = _isTracking.value,
                sessionManager = sessionManager
            )
            // En modo pasivo, mantener lastValidLocation actualizado para poder calcular la velocidad del próximo punto
            if (anchoredLocation.accuracy <= TOLERANT_ACCURACY) {
                lastValidLocation = anchoredLocation
                val isStationary = lastComputedSpeedMps < 0.28f || _currentActivityMode.value == ActivityMode.STOPPED
                if (!departureWatcherManager.isCurrentlyWatching() && isStationary && anchoredLocation.accuracy <= AppConstants.Location.TOLERANT_GPS_ACCURACY_METERS) {
                    departureWatcherManager.startWatchingDeparture(anchoredLocation.latitude, anchoredLocation.longitude)
                }
            }
        }

        serviceScope.launch {
            try {
                val routeId = (sessionManager.getActiveRouteId() ?: -1L).toInt()
                if (routeId == -1) return@launch

                val accuracy = anchoredLocation.accuracy
                val pointTimestamp = anchoredLocation.time

                // Capa A: Odómetro tolerante con filtro estadístico de plausibilidad (<= 50m bolsillo / <= 80m vuelo)
                val odometerAccuracyLimit = if (kineticProfile == KineticProfile.FLIGHT) {
                    AppConstants.Location.FLIGHT_MAX_ACCURACY_METERS
                } else {
                    TOLERANT_ACCURACY
                }
                val isPlausibleAccuracy = filterPipeline.isAccuracyPlausible(accuracy, pointTimestamp)

                if (accuracy <= odometerAccuracyLimit && isPlausibleAccuracy) {
                    val distanceStep = if (isStationaryState) {
                        0f
                    } else {
                        lastValidLocation?.distanceTo(anchoredLocation) ?: 0f
                    }
                    lastValidLocation = anchoredLocation
                    if (!isStationaryState) {
                        lastMovementTimeMillis = System.currentTimeMillis()
                    }

                    if (distanceStep > 0) {
                        sessionManager.addDistanceFromStep(distanceStep.toDouble())
                        _currentDistanceMeters.value = sessionManager.getTotalDistance()

                        val currentRoute = persistenceDelegate.getRouteById(routeId)
                        if (currentRoute != null) {
                            persistenceDelegate.updateRoute(currentRoute.copy(distanceMeters = sessionManager.getTotalDistance()))
                        }
                    }
                } else {
                    Log.d(TAG, "Punto descartado por precisión no plausible: ${accuracy}m (perfil: $kineticProfile)")
                    return@launch
                }

                // Capa B: En modo estacionario confiamos directamente en que filterPipeline.processLocation()
                // devolvió no-nulo (únicamente al consolidar el centroide o tras el intervalo de supresión).
                val shouldPersistPoint = if (isStationaryState) {
                    true
                } else {
                    val distFromLastPersisted = lastPersistedLocation?.distanceTo(anchoredLocation) ?: Float.MAX_VALUE
                    val elapsedSinceLastPersisted = lastPersistedLocation?.let { pointTimestamp - it.time } ?: Long.MAX_VALUE
                    lastPersistedLocation == null ||
                        distFromLastPersisted >= AppConstants.Location.MIN_PERSIST_DISTANCE_METERS ||
                        elapsedSinceLastPersisted >= AppConstants.Location.PERSIST_HEARTBEAT_INTERVAL_MS
                }

                if (shouldPersistPoint) {
                    persistenceDelegate.addLocationPoint(
                        routeId = routeId,
                        latitude = anchoredLocation.latitude,
                        longitude = anchoredLocation.longitude,
                        altitude = anchoredLocation.altitude,
                        speed = if (isStationaryState) 0f else anchoredLocation.speed,
                        accuracy = anchoredLocation.accuracy
                    )
                    lastPersistedLocation = Location(anchoredLocation).apply { time = pointTimestamp }
                }

                updateServiceNotification(routeId)
            } catch (e: Exception) {
                Log.e(TAG, "Error procesando ubicación en base de datos: ${e.message}")
            }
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
                refreshTopOverlay()

                // COMPROBACIÓN 1: Inactividad (15 minutos) - SOLO SI EL USUARIO QUIERE AUTO-MODE
                val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)

                val effectiveLastActivity = maxOf(lastRealMovementTime, lastUserActivityTimeMillis)
                if (isAutoModeActive && _isTracking.value && (now - effectiveLastActivity) > AppConstants.Location.INACTIVITY_THRESHOLD_MILLIS) {
                    Log.d(TAG, "Inactividad detectada. Auto-guardando ruta.")
                    stopTrackingWithAutoRestart()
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
    private fun stopTrackingWithAutoRestart() {
        autoTrackingManager.setAutoRestartAnchor(_latestLocation.value)
        isWaitingForMovement = true
        lastUserActivityTimeMillis = System.currentTimeMillis()
        stopTracking()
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
            var routeSaved = false
            // Guardar la actual
            if (sessionManager.getActiveRouteId() != null) {
                routeSaved = persistenceDelegate.stopActiveRoute(sessionManager.getActiveRouteId()!!.toInt(), sessionManager.getTotalDistance(), activityModeManager.getCurrentMode().name)
                if (routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                    val finalKm = String.format(Locale.US, "%.2f km", sessionManager.getTotalDistance() / 1000.0)
                    val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                    notificationDelegate.sendWatchStatusNotification(
                        title = "BitaVi • Ruta guardada",
                        content = "$finalKm • $finalTime"
                    )
                }
            }
            val isStopped = _currentActivityMode.value == ActivityMode.STOPPED ||
                lastComputedSpeedMps <= AppConstants.Location.AUTO_STOP_SPEED_MPS
            if (isStopped && !routeSaved) {
                withContext(Dispatchers.Main) {
                    _isTracking.value = false
                    sessionManager.stopSession()
                    _currentRouteId.value = null
                    lastPersistedLocation = null
                    filterPipeline.reset()
                    _elapsedTimeSeconds.value = 0L
                    _currentDistanceMeters.value = 0.0
                    refreshTopOverlay()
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

            if (pointsToInsert.isNotEmpty()) {
                serviceScope.launch(Dispatchers.IO) {
                    persistenceDelegate.addLocationPoints(pointsToInsert)
                }
                var initialDistance = 0.0
                for (i in 0 until pointsToInsert.size - 1) {
                    val p1 = pointsToInsert[i]
                    val p2 = pointsToInsert[i+1]
                    val results = FloatArray(1)
                    Location.distanceBetween(p1.latitude, p1.longitude, p2.latitude, p2.longitude, results)
                    initialDistance += results[0].toDouble()
                }
                sessionManager.setInitialDistance(initialDistance)
            } else {
                sessionManager.setInitialDistance(0.0)
            }

            withContext(Dispatchers.Main) {
                // Limpiar contadores pero mantener el servicio vivo
                _elapsedTimeSeconds.value = 0L
                        _currentDistanceMeters.value = sessionManager.getTotalDistance()
                lastValidLocation = null
                // Reiniciar seguimiento con el nuevo ID
                _isTracking.value = false // Forzar reinicio en startTracking
                startTracking(
                    newName,
                    newRouteId,
                    AppConstants.Location.DEFAULT_TRACKING_INTERVAL_MS,
                    AppConstants.Location.DEFAULT_TRACKING_DISTANCE_METERS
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
        shortStopMarkManager.resetEvaluation()
        // 🛡️ DOBLE CANDADO ATÓMICO: Reinicio inmediato y síncrono de velocidad y estado
        _currentActivityMode.value = ActivityMode.STOPPED
        activityModeManager.reset()
        _latestLocation.value = _latestLocation.value?.let { loc ->
            Location(loc).apply { speed = 0f }
        }
    }

    private fun stopTracking() {
        gpsDelegate.removeLocationUpdates()
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()

        // Liberar WakeLock (grabacion detenida)
        gpsDelegate.setTrackingActive(false)

        serviceScope.launch {
            if (sessionManager.getActiveRouteId() != null) {
                val routeSaved = persistenceDelegate.stopActiveRoute(sessionManager.getActiveRouteId()!!.toInt(), sessionManager.getTotalDistance(), activityModeManager.getCurrentMode().name)
                if (routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                    val finalKm = String.format(Locale.US, "%.2f km", sessionManager.getTotalDistance() / 1000.0)
                    val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                    notificationDelegate.sendWatchStatusNotification(
                        title = "BitaVi • Ruta guardada",
                        content = "$finalKm • $finalTime"
                    )
                }
            }

            // Reiniciar estados una vez confirmado el guardado
            withContext(Dispatchers.Main) {
                _isTracking.value = false
                sessionManager.stopSession()
                _currentRouteId.value = null
                lastPersistedLocation = null
                // 🛡️ DOBLE CANDADO ATÓMICO: Mantener última ubicación en el mapa pero con velocidad cero
                _latestLocation.value = _latestLocation.value?.let { loc ->
                    Location(loc).apply { speed = 0f }
                }
                filterPipeline.reset()
                _elapsedTimeSeconds.value = 0L
                _currentDistanceMeters.value = 0.0

                // Purgar alertas y restablecer el modo síncronamente
                isSignalLost = false
                _currentActivityMode.value = ActivityMode.STOPPED
                // Si el modo automático NO está activo, APAGAR TOTALMENTE EL SERVICIO
                val isAutoModeActive = sharedPrefs.getBoolean("auto_mode", false)
                if (!isAutoModeActive) {
                    Log.i(TAG, "Modo automático inactivo al detener ruta: apagando servicio en limpio (0% batería).")
                    shutdownService()
                } else {
                    // Modo automático activo: vigilar salidas y volver al punto verde
                    refreshTopOverlay()
                    startPassiveTracking()
                }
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
        activityRecognitionManager?.stopTrackingTransitions()
        departureWatcherManager.stopWatching()
        gpsDelegate.setTrackingActive(false)

        serviceScope.launch {
            if (sessionManager.getActiveRouteId() != null) {
                val routeSaved = persistenceDelegate.stopActiveRoute(sessionManager.getActiveRouteId()!!.toInt(), sessionManager.getTotalDistance(), activityModeManager.getCurrentMode().name)
                if (routeSaved && sharedPrefs.getBoolean("watch_monitor_enabled", true)) {
                    val finalKm = String.format(Locale.US, "%.2f km", sessionManager.getTotalDistance() / 1000.0)
                    val finalTime = formatElapsedTime(_elapsedTimeSeconds.value)
                    notificationDelegate.sendWatchStatusNotification(
                        title = "BitaVi • Ruta guardada",
                        content = "$finalKm • $finalTime"
                    )
                }
            }
            withContext(Dispatchers.Main) {
                _isTracking.value = false
                topStatusOverlayManager.hideAndRelease()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun ensureForeground() {
        val notification = notificationDelegate.buildNotification(getString(R.string.notification_service_title), getString(R.string.notification_service_description))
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

    private fun refreshTopOverlay() {
        if (!::topStatusOverlayManager.isInitialized) return
        topStatusOverlayManager.updateState(
            serviceAlive = true,
            appInForeground = isAppInForeground,
            isTracking = _isTracking.value,
            elapsedSeconds = _elapsedTimeSeconds.value
        )
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        if (::topStatusOverlayManager.isInitialized) {
            topStatusOverlayManager.hideAndRelease()
        }
        activityModeManager.reset()
        timerJob?.cancel()
        watchdogJob?.cancel()
        watchHeartbeatJob?.cancel()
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




