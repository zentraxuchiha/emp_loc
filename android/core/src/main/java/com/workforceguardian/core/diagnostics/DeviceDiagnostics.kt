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
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import java.io.File

data class SimSnapshot(
    val permissionGranted: Boolean,
    val hasActiveSim: Boolean,
    val signature: String,
    val summary: String
)

object SimBindingHelper {
    @Suppress("MissingPermission")
    fun read(context: Context): SimSnapshot {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return SimSnapshot(
                permissionGranted = false,
                hasActiveSim = true,
                signature = "",
                summary = "permission_not_granted"
            )
        }
        return runCatching {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val subs = sm.activeSubscriptionInfoList.orEmpty().sortedBy { it.simSlotIndex }
            if (subs.isEmpty()) {
                SimSnapshot(
                    permissionGranted = true,
                    hasActiveSim = false,
                    signature = "",
                    summary = "No SIM detected"
                )
            } else {
                val sig = subs.joinToString("|") { info ->
                    val carrier = (info.carrierName?.toString() ?: "SIM").trim()
                    "${info.simSlotIndex}:${info.subscriptionId}:$carrier"
                }
                val summary = subs.joinToString(", ") { info ->
                    val carrier = (info.carrierName?.toString() ?: "SIM").trim()
                    "SIM${info.simSlotIndex + 1}: $carrier"
                }
                SimSnapshot(
                    permissionGranted = true,
                    hasActiveSim = true,
                    signature = sig,
                    summary = summary
                )
            }
        }.getOrElse {
            SimSnapshot(
                permissionGranted = true,
                hasActiveSim = true,
                signature = "",
                summary = "unavailable"
            )
        }
    }
}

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
            ((Build.MANUFACTURER ?: "").equals("realme", ignoreCase = true) &&
                (Build.MODEL ?: "").equals("RMX3921", ignoreCase = true) &&
                (Build.DEVICE ?: "").equals("RE5CA3L1", ignoreCase = true)) ||
                ((Build.MANUFACTURER ?: "").equals("vivo", ignoreCase = true) &&
                    (Build.MODEL ?: "").equals("vivo 1901", ignoreCase = true))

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
                "One UI puts apps into Deep Sleeping mode and may pause GPS when the screen is off.",
                listOf(
                    "App Info > Battery > select 'Unrestricted'.",
                    "Settings > Device care > Battery > Background usage limits > add KarmDrishti to 'Never auto sleeping apps'.",
                    "Disable 'Put unused apps to sleep' and keep 'Adaptive battery' from restricting KarmDrishti.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> OemGuidance(
                "Xiaomi / Redmi / POCO (MIUI / HyperOS)",
                "MIUI/HyperOS kills background services on swipe-from-Recents unless Autostart and No Restrictions are enabled.",
                listOf(
                    "App Info > Battery saver > select 'No restrictions'.",
                    "App Info > enable 'Autostart' (or 'Background autostart').",
                    "App Info > Other permissions > allow 'Display pop-up windows while running in background' if shown.",
                    "Open Recent Apps, long-press KarmDrishti, and tap the Lock icon while on shift.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> OemGuidance(
                "OPPO / realme / OnePlus (ColorOS / realme UI / OxygenOS)",
                "ColorOS/OxygenOS pauses background GPS and may freeze apps when swiped from Recents.",
                listOf(
                    "App Info > Battery usage > allow 'Allow background activity' and 'Allow auto-launch'.",
                    "Settings > Battery > More settings > disable 'Sleep standby optimization' if available.",
                    "Open Recent Apps, tap the 3-dot menu on KarmDrishti, and choose 'Lock' while on shift.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("vivo") || m.contains("iqoo") -> OemGuidance(
                "vivo / iQOO (FuntouchOS / OriginOS)",
                "FuntouchOS marks apps stopped=true when swiped from Recents unless Autostart and High Background Power are allowed.",
                listOf(
                    "App Info > Battery > select 'Unrestricted' / 'Allow high background power consumption'.",
                    "iManager / Settings > Apps > Autostart > enable 'Autostart' for KarmDrishti.",
                    "Open Recent Apps, pull down/tap the menu on KarmDrishti, and tap 'Lock' while on shift.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("tecno") || m.contains("infinix") || m.contains("itel") -> OemGuidance(
                "Tecno / Infinix / itel (HiOS / XOS)",
                "Transsion Phone Master / Power Marathon aggressively kills background location services on low-RAM phones.",
                listOf(
                    "App Info > Battery > select 'Unrestricted'.",
                    "Phone Master > Auto-start management > enable KarmDrishti.",
                    "App Info > disable 'Pause app activity if unused'.",
                    "Open Recent Apps and Lock KarmDrishti while on shift.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("asus") -> OemGuidance(
                "ASUS (ZenUI)",
                "ZenUI PowerMaster / Auto-start Manager can stop background location services.",
                listOf(
                    "App Info > Battery > select 'Unrestricted'.",
                    "Auto-start Manager > allow KarmDrishti to auto-start in background.",
                    "Exclude KarmDrishti from PowerMaster battery saving schedules.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            m.contains("motorola") || m.contains("nokia") || m.contains("hmd") ||
                m.contains("google") || m.contains("nothing") -> OemGuidance(
                "${manufacturer.ifBlank { "Standard Android" }} (Stock / Near-Stock Android)",
                "Standard Android Doze and Adaptive Battery apply. Unrestricting battery keeps 5s updates steady.",
                listOf(
                    "App Info > App battery usage > select 'Unrestricted'.",
                    "App Info > disable 'Pause app activity if unused'.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
                )
            )
            else -> OemGuidance(
                manufacturer.ifBlank { "Android Device" },
                "Android Doze and manufacturer battery savers may stop tracking when swiped from Recents.",
                listOf(
                    "App Info > Battery > select 'Unrestricted'.",
                    "Enable Autostart / Background activity if your phone shows it in App Info.",
                    "Lock KarmDrishti in Recent Apps while on shift if supported.",
                    "Location > 'Allow all the time' with 'Use precise location' ON."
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
