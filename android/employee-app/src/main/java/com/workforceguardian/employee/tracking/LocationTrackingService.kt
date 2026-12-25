package com.workforceguardian.employee.tracking

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.workforceguardian.core.diagnostics.DeviceDiagnosticsHelper
import com.workforceguardian.core.diagnostics.SimBindingHelper
import com.workforceguardian.core.network.DeviceDiagnosticsRequest
import com.workforceguardian.core.network.LocationBatchRequest
import com.workforceguardian.core.network.LocationPingInput
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import com.workforceguardian.core.network.friendlyApiError
import kotlinx.coroutines.CancellationException
import com.workforceguardian.employee.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

data class TrackingRuntimeState(
    val isTracking: Boolean = false,
    val providerMode: String = "idle",
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val lastAccuracyMeters: Float? = null,
    val lastSyncTime: String? = null,
    val lastError: String? = null,
    val isRevoked: Boolean = false
)

class LocationTrackingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var tokenStore: TokenStore
    private lateinit var api: WorkforceApi

    private var fusedClient: FusedLocationProviderClient? = null
    private var fusedCallback: LocationCallback? = null
    private var locationManager: LocationManager? = null
    private var fallbackListener: LocationListener? = null
    private val pendingPings = CopyOnWriteArrayList<LocationPingInput>()
    @Volatile
    private var isFlushing = false

    override fun onCreate() {
        super.onCreate()
        tokenStore = TokenStore(this)
        api = WorkforceApi.create(tokenStore)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification("Shift tracking active (5s requested interval)"))
        LocationWatchdogJobService.schedule(this)
        scheduleWatchdogAlarm(this, 45_000L)
        startLocationUpdates()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val playAvailable = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS
        }.getOrDefault(false)

        if (playAvailable) {
            try {
                fusedClient = LocationServices.getFusedLocationProviderClient(this)
                val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, REQUEST_INTERVAL_MS)
                    .setMinUpdateIntervalMillis(3_000L)
                    .setMaxUpdateDelayMillis(10_000L)
                    .setWaitForAccurateLocation(false)
                    .build()

                fusedCallback = object : LocationCallback() {
                    override fun onLocationResult(result: LocationResult) {
                        for (loc in result.locations) {
                            handleLocation(loc, "fused")
                        }
                    }
                }
                fusedClient?.requestLocationUpdates(request, fusedCallback!!, Looper.getMainLooper())
                // Attach a backup PendingIntent held inside Google Play Services so
                // low-RAM process kills can wake PlayServicesLocationReceiver automatically.
                runCatching {
                    val backupRequest = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 30_000L)
                        .setMinUpdateIntervalMillis(15_000L)
                        .setMaxUpdateDelayMillis(60_000L)
                        .setWaitForAccurateLocation(false)
                        .build()
                    fusedClient?.requestLocationUpdates(backupRequest, playBackupPendingIntent(this))
                }
                // Immediately send last known location so status flips to TRACKING right away
                fusedClient?.lastLocation?.addOnSuccessListener { loc ->
                    if (loc != null) handleLocation(loc, "fused")
                }
                _state.value = _state.value.copy(isTracking = true, providerMode = "fused_play_services", lastError = null)
                return
            } catch (e: Exception) {
                _state.value = _state.value.copy(lastError = "Fused unavailable, falling back to LocationManager: ${e.message}")
            }
        }

        // Fallback: standard Android LocationManager (works without Google Play services)
        try {
            locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            fallbackListener = LocationListener { location ->
                handleLocation(location, location.provider ?: "gps")
            }
            if (locationManager!!.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager!!.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    REQUEST_INTERVAL_MS,
                    0f,
                    fallbackListener!!,
                    Looper.getMainLooper()
                )
            }
            if (locationManager!!.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager!!.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    REQUEST_INTERVAL_MS,
                    0f,
                    fallbackListener!!,
                    Looper.getMainLooper()
                )
            }
            _state.value = _state.value.copy(isTracking = true, providerMode = "location_manager_fallback", lastError = null)
        } catch (e: Exception) {
            _state.value = _state.value.copy(isTracking = false, lastError = "Location error: ${e.message}")
            stopSelf()
        }
    }

    private fun handleLocation(location: Location, providerName: String) {
        val diag = DeviceDiagnosticsHelper.collect(this)
        if (diag.developerOptionsEnabled) {
            _state.value = _state.value.copy(
                isTracking = false,
                lastError = "Developer Options is enabled. Turn off Developer Options to resume tracking."
            )
            return
        }

        if (!diag.fineLocationGranted || !diag.backgroundLocationGranted || !diag.gpsEnabled || !diag.batteryOptimizationIgnored) {
            val missing = buildList {
                if (!diag.fineLocationGranted) add("Precise Location")
                if (!diag.backgroundLocationGranted) add("Allow all the time")
                if (!diag.gpsEnabled) add("GPS")
                if (!diag.batteryOptimizationIgnored) add("Battery unrestricted")
            }.joinToString(", ")
            _state.value = _state.value.copy(
                isTracking = false,
                lastError = "REQUIRED_SETUP_MISSING: $missing"
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification("Action required: $missing"))
            // Immediately push updated diagnostics so Admin receives PERMISSION_REVOKED / GPS_DISABLED alert
            tokenStore.deviceId?.let { devId ->
                scope.launch {
                    runCatching {
                        api.updateDiagnostics(
                            devId,
                            DeviceDiagnosticsRequest(
                                gpsEnabled = diag.gpsEnabled,
                                locationPermissionGranted = diag.fineLocationGranted && diag.backgroundLocationGranted,
                                backgroundPermissionGranted = diag.backgroundLocationGranted,
                                batteryOptimizationIgnored = diag.batteryOptimizationIgnored,
                                batteryPercent = diag.batteryPercent,
                                isCharging = diag.isCharging,
                                networkType = diag.networkType,
                                isRootedReported = diag.isRootedIndicator,
                                manufacturer = diag.manufacturer,
                                androidVersion = diag.androidVersion
                            )
                        )
                    }
                }
            }
            return
        }

        val isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            location.isMock
        } else {
            @Suppress("DEPRECATION")
            location.isFromMockProvider
        }
        if (isMock) {
            _state.value = _state.value.copy(
                lastError = "Mock location detected and rejected."
            )
            return
        }
        val recordedIso = Instant.ofEpochMilli(location.time).toString()

        val ping = LocationPingInput(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = location.accuracy.toDouble(),
            recordedAt = recordedIso,
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
            bearingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            altitudeMeters = if (location.hasAltitude()) location.altitude else null,
            provider = providerName,
            gpsEnabled = diag.gpsEnabled,
            batteryPercent = diag.batteryPercent,
            isCharging = diag.isCharging,
            networkType = diag.networkType,
            isMockLocation = isMock,
            isRootedReported = diag.isRootedIndicator
        )
        pendingPings.add(ping)
        while (pendingPings.size > 50) {
            pendingPings.removeAt(0)
        }

        _state.value = _state.value.copy(
            isTracking = true,
            lastLatitude = location.latitude,
            lastLongitude = location.longitude,
            lastAccuracyMeters = location.accuracy
        )

        scope.launch {
            flushPending(diag)
        }
    }

    private suspend fun flushPending(diag: com.workforceguardian.core.diagnostics.DiagnosticsSnapshot) {
        if (pendingPings.isEmpty() || isFlushing) return
        isFlushing = true
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KarmDrishti::LocationFlush")
        wakeLock.setReferenceCounted(false)
        runCatching { wakeLock.acquire(15_000L) }
        val batch = pendingPings.toList()
        try {
            api.uploadLocations(
                LocationBatchRequest(
                    deviceId = tokenStore.deviceId,
                    pings = batch
                )
            )
            pendingPings.removeAll(batch.toSet())
            val syncIso = Instant.now().toString()
            tokenStore.lastSyncIso = syncIso
            _state.value = _state.value.copy(lastSyncTime = syncIso, lastError = null)

            tokenStore.deviceId?.let { devId ->
                val sim = SimBindingHelper.read(this)
                runCatching {
                    api.updateDiagnostics(
                        devId,
                        DeviceDiagnosticsRequest(
                            gpsEnabled = diag.gpsEnabled,
                            locationPermissionGranted = diag.fineLocationGranted,
                            backgroundPermissionGranted = diag.backgroundLocationGranted,
                            batteryOptimizationIgnored = diag.batteryOptimizationIgnored,
                            batteryPercent = diag.batteryPercent,
                            isCharging = diag.isCharging,
                            networkType = diag.networkType,
                            isRootedReported = diag.isRootedIndicator,
                            manufacturer = diag.manufacturer,
                            androidVersion = diag.androidVersion,
                            simPresent = if (sim.permissionGranted) sim.hasActiveSim else null,
                            simSummary = if (sim.permissionGranted) sim.summary else null
                        )
                    )
                }
            }

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val accLabel = _state.value.lastAccuracyMeters?.let { "±${it.toInt()}m" } ?: "pending"
            nm.notify(NOTIFICATION_ID, buildNotification("Tracking active • Accuracy $accLabel"))
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 403) {
                val errBody = runCatching { e.response()?.errorBody()?.string() }.getOrDefault("")
                if (errBody?.contains("revoked", ignoreCase = true) == true) {
                    tokenStore.clearSession()
                    _state.value = TrackingRuntimeState(
                        isTracking = false,
                        providerMode = "revoked",
                        lastError = "You are revoked",
                        isRevoked = true
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return
                }
                if (errBody?.contains("active authorized shift", ignoreCase = true) == true) {
                    // Admin force-ended the shift: clear local shift and stop GPS tracking immediately.
                    tokenStore.activeShiftId = null
                    pendingPings.clear()
                    _state.value = TrackingRuntimeState(
                        isTracking = false,
                        providerMode = "paused",
                        lastError = "Shift ended by administrator."
                    )
                    stopTrackingAndSelf()
                    return
                }
            }
            _state.value = _state.value.copy(
                lastError = "Sync delayed (queued ${pendingPings.size}): ${friendlyApiError(e, "Server temporarily unavailable.")}"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                lastError = "Sync delayed (queued ${pendingPings.size}): ${friendlyApiError(e, "Connection interrupted. Will retry.")}"
            )
        } finally {
            isFlushing = false
            runCatching { if (wakeLock.isHeld) wakeLock.release() }
        }
    }

    private fun stopTrackingAndSelf() {
        LocationWatchdogJobService.cancel(this)
        cancelWatchdogAlarm(this)

        fusedCallback?.let { cb -> fusedClient?.removeLocationUpdates(cb) }
        runCatching {
            val client = fusedClient ?: LocationServices.getFusedLocationProviderClient(this)
            client.removeLocationUpdates(playBackupPendingIntent(this))
        }
        fallbackListener?.let { listener -> locationManager?.removeUpdates(listener) }
        _state.value = TrackingRuntimeState(isTracking = false, providerMode = "stopped", lastSyncTime = tokenStore.lastSyncIso)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!tokenStore.activeShiftId.isNullOrBlank()) {
            scheduleWatchdogAlarm(applicationContext, 1_500L)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // Intentionally leave the Play Services PendingIntent registered while shift is active
        // so Play Services can wake PlayServicesLocationReceiver after a low-RAM kill.
        fusedCallback?.let { cb -> fusedClient?.removeLocationUpdates(cb) }
        fallbackListener?.let { listener -> locationManager?.removeUpdates(listener) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Active Shift Location Tracking",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Visible notification while your authorized work shift location tracking is active."
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("KarmDrishti — Tracking Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(launchIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.workforceguardian.action.START_TRACKING"
        const val ACTION_STOP = "com.workforceguardian.action.STOP_TRACKING"
        private const val CHANNEL_ID = "wg_tracking_channel"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_INTERVAL_MS = 5_000L

        private val _state = MutableStateFlow(TrackingRuntimeState())
        val state: StateFlow<TrackingRuntimeState> = _state

        fun start(context: Context) {
            val intent = Intent(context, LocationTrackingService::class.java).apply { action = ACTION_START }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LocationTrackingService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }

        fun scheduleWatchdogAlarm(context: Context, delayMs: Long) {
            val restartIntent = Intent(context, BootAndRestartReceiver::class.java).apply {
                action = BootAndRestartReceiver.ACTION_RESTART_TRACKING
            }
            val pending = PendingIntent.getBroadcast(
                context,
                4102,
                restartIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs,
                pending
            )
        }

        fun playBackupPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, PlayServicesLocationReceiver::class.java).apply {
                action = PlayServicesLocationReceiver.ACTION_PLAY_LOCATION_UPDATE
            }
            // Play Services attaches LocationResult extras, so Android 12+ requires FLAG_MUTABLE.
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            return PendingIntent.getBroadcast(context, 4103, intent, flags)
        }

        fun cancelWatchdogAlarm(context: Context) {
            val cancelIntent = Intent(context, BootAndRestartReceiver::class.java).apply {
                action = BootAndRestartReceiver.ACTION_RESTART_TRACKING
            }
            val pending = PendingIntent.getBroadcast(
                context,
                4102,
                cancelIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            )
            if (pending != null) {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.cancel(pending)
            }
        }
    }
}
