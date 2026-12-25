package com.workforceguardian.core.location

import android.content.Context
import android.location.Geocoder
import com.workforceguardian.core.network.GeofenceResponse
import com.workforceguardian.core.network.LocationPingResponse
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class DailyVisitSummary(
    val dayLabel: String,
    val timeRange: String,
    val placeName: String,
    val latitude: Double,
    val longitude: Double,
    val pingCount: Int
)

object HistorySummarizer {
    private const val STOP_CLUSTER_METERS = 150.0
    private val placeCache = ConcurrentHashMap<String, String>()
    private val timeFmt = DateTimeFormatter.ofPattern("hh:mm a")
    private val dayFmt = DateTimeFormatter.ofPattern("dd MMM")

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    private fun parseInstant(iso: String): Instant? = runCatching {
        Instant.parse(if (iso.endsWith("Z") || iso.contains("+")) iso else "${iso}Z")
    }.getOrNull()

    private fun resolvePlaceName(
        context: Context,
        lat: Double,
        lon: Double,
        geofences: List<GeofenceResponse>
    ): String {
        // Prefer named geofence if the visit is inside one (e.g. Equipment Controller / Keotsha Bajar).
        for (fence in geofences) {
            val fLat = fence.centerLat ?: continue
            val fLon = fence.centerLon ?: continue
            val fRad = fence.radiusMeters ?: continue
            if (haversineMeters(lat, lon, fLat, fLon) <= fRad + 15.0) {
                return fence.name.removePrefix("Primary - ").removePrefix("Secondary - ").trim()
            }
        }

        val gridKey = "%.3f,%.3f".format(Locale.US, lat, lon)
        placeCache[gridKey]?.let { return it }

        val resolved = runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val list = geocoder.getFromLocation(lat, lon, 1)
            val addr = list?.firstOrNull()
            listOfNotNull(
                addr?.subLocality?.takeIf { it.isNotBlank() },
                addr?.locality?.takeIf { it.isNotBlank() },
                addr?.subAdminArea?.takeIf { it.isNotBlank() }
            ).distinct().take(2).joinToString(", ").ifBlank {
                addr?.featureName?.takeIf { it.isNotBlank() } ?: "Unknown location"
            }
        }.getOrDefault("Unknown location")

        placeCache[gridKey] = resolved
        return resolved
    }

    /**
     * Collapse per-second/per-minute pings into clean daily place visits.
     * Consecutive pings within 150m on the same day merge into one entry.
     */
    fun summarize(
        context: Context,
        pings: List<LocationPingResponse>,
        geofences: List<GeofenceResponse> = emptyList()
    ): List<DailyVisitSummary> {
        if (pings.isEmpty()) return emptyList()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)

        data class ParsedPing(val ping: LocationPingResponse, val instant: Instant, val date: LocalDate)
        val parsed = pings.mapNotNull { p ->
            val inst = parseInstant(p.recordedAt) ?: return@mapNotNull null
            ParsedPing(p, inst, inst.atZone(zone).toLocalDate())
        }.sortedBy { it.instant }

        val byDay = parsed.groupBy { it.date }.toSortedMap(compareByDescending { it })
        val out = mutableListOf<DailyVisitSummary>()

        for ((date, dayPings) in byDay) {
            val dayLabel = when (date) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> dayFmt.format(date)
            }

            // Cluster consecutive stays within STOP_CLUSTER_METERS
            var anchorLat = dayPings.first().ping.latitude
            var anchorLon = dayPings.first().ping.longitude
            var startInst = dayPings.first().instant
            var endInst = startInst
            var count = 1

            fun flushCluster() {
                val place = resolvePlaceName(context, anchorLat, anchorLon, geofences)
                val startStr = timeFmt.format(startInst.atZone(zone))
                val endStr = timeFmt.format(endInst.atZone(zone))
                val range = if (startStr == endStr) startStr else "$startStr – $endStr"
                out.add(
                    DailyVisitSummary(
                        dayLabel = dayLabel,
                        timeRange = range,
                        placeName = place,
                        latitude = anchorLat,
                        longitude = anchorLon,
                        pingCount = count
                    )
                )
            }

            for (i in 1 until dayPings.size) {
                val cur = dayPings[i]
                val dist = haversineMeters(anchorLat, anchorLon, cur.ping.latitude, cur.ping.longitude)
                if (dist <= STOP_CLUSTER_METERS) {
                    endInst = cur.instant
                    count += 1
                } else {
                    flushCluster()
                    anchorLat = cur.ping.latitude
                    anchorLon = cur.ping.longitude
                    startInst = cur.instant
                    endInst = cur.instant
                    count = 1
                }
            }
            flushCluster()
        }
        return out
    }
}
