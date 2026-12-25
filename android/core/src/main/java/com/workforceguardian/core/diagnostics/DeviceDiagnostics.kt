package com.workforceguardian.core.diagnostics

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

data class DiagnosticsSnapshot(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val gpsEnabled: Boolean,
    val fineLocationGranted: Boolean,
    val backgroundLocationGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val batteryPercent: Int?,
    val isCharging: Boolean?,
    val networkType: String,
    val isRootedIndicator: Boolean,
    val developerOptionsEnabled: Boolean
)

data class OemGuidance(
    val brandFamily: String,
    val summary: String,
    val steps: List<String>
)

object DeviceDiagnosticsHelper {

    fun collect(context: Context): DiagnosticsSnapshot {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsEnabled = try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }

        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val bgGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            fineGranted
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOptIgnored = powerManager.isIgnoringBatteryOptimizations(context.packageName)

        val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = if (status == -1) null else (
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            )

        val isExemptTestDevice =
            (Build.MANUFACTURER ?: "").equals("realme", ignoreCase = true) &&
                (Build.MODEL ?: "").equals("RMX3921", ignoreCase = true) &&
                (Build.DEVICE ?: "").equals("RE5CA3L1", ignoreCase = true)

        val devModeEnabled = if (isExemptTestDevice) {
            false
        } else {
            runCatching {
                Settings.Global.getInt(
                    context.contentResolver,
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                    0
                ) != 0
            }.getOrDefault(false)
        }

        return DiagnosticsSnapshot(
            manufacturer = Build.MANUFACTURER ?: "Unknown",
            model = Build.MODEL ?: "Unknown",
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT,
            gpsEnabled = gpsEnabled,
            fineLocationGranted = fineGranted,
            backgroundLocationGranted = bgGranted,
            batteryOptimizationIgnored = batteryOptIgnored,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            networkType = readNetworkType(context),
            isRootedIndicator = hasRootIndicators(),
            developerOptionsEnabled = devModeEnabled
        )
    }

    private fun readNetworkType(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return "offline"
        val caps = cm.getNetworkCapabilities(network) ?: return "offline"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WiFi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }
    }

    /** Heuristic root-indicator signal only — not proof of compromise. */
    private fun hasRootIndicators(): Boolean {
        val paths = listOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su"
        )
        val hasSuBinary = paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
        val testKeys = Build.TAGS?.contains("test-keys") == true
        return hasSuBinary || testKeys
    }

    fun getOemGuidance(manufacturer: String = Build.MANUFACTURER ?: ""): OemGuidance {
        val m = manufacturer.lowercase()
        return when {
            m.contains("samsung") -> OemGuidance(
                "Samsung (One UI)",
                "One UI may place unused apps into Deep Sleeping mode during long shifts.",
                listOf(
                    "Open App Info > Battery > select 'Unrestricted'.",
                    "In Device Care > Battery > Background usage limits, remove this app from 'Sleeping apps'.",
                    "Keep Location set to 'Allow all the time' and 'Use precise location'."
                )
            )
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemGuidance(
                "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
                "HyperOS/MIUI aggressively stops background services unless Battery Saver is disabled for the app.",
                listOf(
                    "Open App Info > Battery saver > choose 'No restrictions'.",
                    "Enable 'Autostart' inside App Info if available on your device version.",
                    "Lock the app in the Recent Apps screen while on shift."
                )
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemGuidance(
                "OPPO / realme / OnePlus (ColorOS / OxygenOS)",
                "ColorOS/OxygenOS battery optimization can pause GPS updates when the screen is off.",
                listOf(
                    "Open App Info > Battery usage > allow 'Foreground & Background activity'.",
                    "Allow 'Auto-launch' if prompted in your phone's App Management settings.",
                    "Ensure Location permission is 'Allow all the time' with Precise Location enabled."
                )
            )
            m.contains("vivo") || m.contains("iqoo") -> OemGuidance(
                "vivo / iQOO (FuntouchOS / OriginOS)",
                "FuntouchOS stops background apps when swiped from Recents unless Autostart and High Background Power are allowed.",
                listOf(
                    "Open App Info > Battery > select 'Unrestricted' / 'Allow high background power consumption'.",
                    "In iManager / Settings > Apps > Autostart, enable 'Autostart' for KarmDrishti.",
                    "Open Recent Apps, pull down/tap the app icon menu, and Lock KarmDrishti while on shift.",
                    "Verify Location permission is 'Allow all the time' with Precise Location ON."
                )
            )
            m.contains("tecno") || m.contains("infinix") || m.contains("itel") -> OemGuidance(
                "Tecno / Infinix / itel (HiOS / XOS)",
                "Transsion devices include background cleanup tools that can pause tracking services.",
                listOf(
                    "Open App Info > Battery > select 'Unrestricted'.",
                    "Disable 'Pause app activity if unused' in App Info."
                )
            )
            m.contains("asus") -> OemGuidance(
                "ASUS (ZenUI)",
                "ZenUI PowerMaster may restrict background location services.",
                listOf(
                    "Open App Info > Battery > select 'Unrestricted'.",
                    "Exclude KarmDrishti from any battery saving schedules."
                )
            )
            m.contains("motorola") || m.contains("nokia") || m.contains("hmd") ||
                m.contains("google") || m.contains("nothing") -> OemGuidance(
                "${manufacturer.ifBlank { "Standard Android" }} (Stock / Near-Stock Android)",
                "Standard Android Doze rules apply. Unrestricting battery usage improves 5-second update consistency.",
                listOf(
                    "Open App Info > App battery usage > choose 'Unrestricted'.",
                    "Ensure Location is set to 'Allow all the time' and Precise Location is ON."
                )
            )
            else -> OemGuidance(
                manufacturer.ifBlank { "Android Device" },
                "Standard Android background execution and Doze restrictions may delay location updates.",
                listOf(
                    "Open App Info > Battery > select 'Unrestricted'.",
                    "Keep Location permission set to 'Allow all the time' with Precise Location ON."
                )
            )
        }
    }

    /** Opens documented Android App Details settings page (never undocumented OEM deep links). */
    fun openAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openLocationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure { openAppSettings(context) }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure { openAppSettings(context) }
    }

    /** Uses documented Android battery-optimization exemption prompt, falling back safely to Settings. */
    fun requestIgnoreBatteryOptimization(context: Context) {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(directIntent) }
            .onFailure { openBatteryOptimizationSettings(context) }
    }

    fun openDeveloperOptionsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure { openAppSettings(context) }
    }
}
