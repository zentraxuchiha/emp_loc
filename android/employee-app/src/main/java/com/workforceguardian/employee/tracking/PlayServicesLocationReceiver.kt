package com.workforceguardian.employee.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.android.gms.location.LocationResult
import com.workforceguardian.core.diagnostics.DeviceDiagnosticsHelper
import com.workforceguardian.core.network.LocationBatchRequest
import com.workforceguardian.core.network.LocationPingInput
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Backup receiver invoked by Google Play Services (FusedLocationProviderClient)
 * via PendingIntent if the app process is killed for low RAM during an active shift.
 *
 * Note: Android still blocks PendingIntent delivery when an OEM marks the package
 * stopped=true (e.g. FuntouchOS swipe from Recents), so this complements — rather
 * than replaces — the foreground service and OEM Autostart/battery guidance.
 */
class PlayServicesLocationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_PLAY_LOCATION_UPDATE) return
        val tokenStore = TokenStore(context)
        if (!tokenStore.isLoggedIn || tokenStore.activeShiftId.isNullOrBlank()) return

        val result = LocationResult.extractResult(intent) ?: return
        val locations = result.locations
        if (locations.isEmpty()) return

        // If the foreground service was killed by the OS for RAM, try reviving it.
        if (!LocationTrackingService.state.value.isTracking) {
            runCatching { LocationTrackingService.start(context) }
        }

        val diag = DeviceDiagnosticsHelper.collect(context)
        if (diag.developerOptionsEnabled ||
            !diag.fineLocationGranted ||
            !diag.backgroundLocationGranted ||
            !diag.gpsEnabled ||
            !diag.batteryOptimizationIgnored
        ) {
            return
        }

        val pings = locations.mapNotNull { loc ->
            val isMock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                loc.isMock
            } else {
                @Suppress("DEPRECATION")
                loc.isFromMockProvider
            }
            if (isMock) return@mapNotNull null
            LocationPingInput(
                latitude = loc.latitude,
                longitude = loc.longitude,
                accuracyMeters = loc.accuracy.toDouble(),
                recordedAt = Instant.ofEpochMilli(loc.time).toString(),
                speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else null,
                bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
                altitudeMeters = if (loc.hasAltitude()) loc.altitude else null,
                provider = "fused_pending_intent",
                gpsEnabled = diag.gpsEnabled,
                batteryPercent = diag.batteryPercent,
                isCharging = diag.isCharging,
                networkType = diag.networkType,
                isMockLocation = false,
                isRootedReported = diag.isRootedIndicator
            )
        }
        if (pings.isEmpty()) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = WorkforceApi.create(tokenStore)
                api.uploadLocations(
                    LocationBatchRequest(
                        deviceId = tokenStore.deviceId,
                        pings = pings
                    )
                )
                tokenStore.lastSyncIso = Instant.now().toString()
            } catch (_: Exception) {
                // Best-effort backup path; primary foreground service retries queued pings.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_PLAY_LOCATION_UPDATE = "com.workforceguardian.action.PLAY_LOCATION_UPDATE"
    }
}
