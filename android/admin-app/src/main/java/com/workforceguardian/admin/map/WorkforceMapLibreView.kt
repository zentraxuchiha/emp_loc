package com.workforceguardian.admin.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.workforceguardian.core.network.GeofenceResponse
import com.workforceguardian.core.network.LiveEmployeeSnapshot
import com.workforceguardian.core.network.LocationPingResponse
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Icon
import org.maplibre.android.annotations.IconFactory
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolygonOptions
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import kotlin.math.cos
import kotlin.math.sin

// Free, open-source MapLibre vector style from OpenFreeMap (no API key or Google Maps billing)
private const val FREE_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

private fun createPinIcon(context: android.content.Context, fillColor: Int): Icon {
    val size = 84
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    // Translucent accuracy halo
    val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(60, Color.red(fillColor), Color.green(fillColor), Color.blue(fillColor))
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, size * 0.46f, halo)

    // White border ring
    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, size * 0.28f, border)

    // Inner status dot
    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, size * 0.21f, dot)

    return IconFactory.getInstance(context).fromBitmap(bitmap)
}

private fun circleToPolygon(centerLat: Double, centerLon: Double, radiusMeters: Double, points: Int = 48): List<LatLng> {
    val earthRadius = 6_371_000.0
    val latRad = Math.toRadians(centerLat)
    val dLat = radiusMeters / earthRadius
    val dLon = radiusMeters / (earthRadius * cos(latRad).coerceAtLeast(0.01))
    return (0..points).map { i ->
        val angle = 2.0 * Math.PI * i / points
        val lat = centerLat + Math.toDegrees(dLat * sin(angle))
        val lon = centerLon + Math.toDegrees(dLon * cos(angle))
        LatLng(lat, lon)
    }
}

@Suppress("DEPRECATION")
private fun syncMapAnnotations(
    context: android.content.Context,
    map: MapLibreMap,
    employees: List<LiveEmployeeSnapshot>,
    geofences: List<GeofenceResponse>,
    routeHistory: List<LocationPingResponse>,
    pickedLocation: Pair<Double, Double>?,
    markerEmployeeMap: MutableMap<Long, LiveEmployeeSnapshot>
) {
    map.clear()
    markerEmployeeMap.clear()

    // Render active geofences beneath employee markers.
    // Keep PolygonOptions stroke transparent to avoid MapLibre's thin black corner artifact,
    // and draw the border cleanly with PolylineOptions.
    for (fence in geofences) {
        val lowerName = fence.name.lowercase()
        val (fenceFill, fenceStroke, strokeWidth) = when {
            "primary" in lowerName -> Triple(
                Color.argb(46, 220, 38, 38),
                Color.argb(230, 220, 38, 38),
                3.5f
            )
            "secondary" in lowerName -> Triple(
                Color.argb(30, 17, 24, 39),
                Color.argb(230, 17, 24, 39),
                3.0f
            )
            else -> Triple(
                Color.argb(40, 37, 99, 235),
                Color.argb(210, 37, 99, 235),
                2.5f
            )
        }
        val cLat = fence.centerLat
        val cLon = fence.centerLon
        val rad = fence.radiusMeters
        val poly = fence.polygonCoords
        val pts: List<LatLng> = when {
            fence.fenceType == "circle" && cLat != null && cLon != null && rad != null -> {
                circleToPolygon(cLat, cLon, rad)
            }
            !poly.isNullOrEmpty() && poly.size >= 3 -> {
                poly.mapNotNull { c ->
                    if (c.size >= 2) LatLng(c[0], c[1]) else null
                }
            }
            else -> emptyList()
        }
        if (pts.size >= 3) {
            map.addPolygon(
                PolygonOptions()
                    .addAll(pts)
                    .fillColor(fenceFill)
                    .strokeColor(Color.TRANSPARENT)
            )
            val closedPts = if (pts.first() == pts.last()) pts else pts + pts.first()
            map.addPolyline(
                PolylineOptions()
                    .addAll(closedPts)
                    .color(fenceStroke)
                    .width(strokeWidth)
            )
        }
    }

    pickedLocation?.let { (lat, lon) ->
        val pickIcon = createPinIcon(context, Color.parseColor("#2563EB"))
        map.addMarker(
            MarkerOptions()
                .position(LatLng(lat, lon))
                .title("New Geofence Center")
                .icon(pickIcon)
        )
    }

    val trackingIcon = createPinIcon(context, Color.parseColor("#16A34A")) // Green = actively tracking
    val staleIcon = createPinIcon(context, Color.parseColor("#D97706"))    // Amber = stale (no ping > 45s)
    val idleIcon = createPinIcon(context, Color.parseColor("#DC2626"))     // Red = idle / off shift

    for (emp in employees) {
        val lat = emp.latitude ?: continue
        val lon = emp.longitude ?: continue
        val icon = when (emp.trackingStatus) {
            "tracking" -> trackingIcon
            "stale" -> staleIcon
            else -> idleIcon
        }
        val marker = map.addMarker(
            MarkerOptions()
                .position(LatLng(lat, lon))
                .title(emp.fullName)
                .snippet("${emp.trackingStatus.uppercase()} • Battery ${emp.batteryPercent ?: "?"}% • ±${emp.accuracyMeters?.toInt() ?: "?"}m")
                .icon(icon)
        )
        markerEmployeeMap[marker.id] = emp
    }

    if (routeHistory.size >= 2) {
        val pts = routeHistory.map { LatLng(it.latitude, it.longitude) }
        map.addPolyline(
            PolylineOptions()
                .addAll(pts)
                .color(Color.parseColor("#2563EB"))
                .width(4f)
        )
    }
}

@Suppress("DEPRECATION")
@Composable
fun WorkforceMapLibreView(
    employees: List<LiveEmployeeSnapshot>,
    geofences: List<GeofenceResponse>,
    routeHistory: List<LocationPingResponse>,
    pickGeofenceMode: Boolean = false,
    pickedLocation: Pair<Double, Double>? = null,
    onMapTap: (Double, Double) -> Unit = { _, _ -> },
    onEmployeeClick: (LiveEmployeeSnapshot) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    remember {
        MapLibre.getInstance(context)
        true
    }
    val mapView = remember { MapView(context) }
    val hasAutoCentered = remember { mutableListOf(false) }
    val markerEmployeeMap = remember { mutableMapOf<Long, LiveEmployeeSnapshot>() }
    val lastSignature = remember { mutableListOf("") }
    val currentPickMode by rememberUpdatedState(pickGeofenceMode)
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val currentOnEmployeeClick by rememberUpdatedState(onEmployeeClick)

    DisposableEffect(Unit) {
        mapView.onStart()
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = {
            mapView.apply {
                getMapAsync { map ->
                    map.setOnMarkerClickListener { marker ->
                        val emp = markerEmployeeMap[marker.id]
                        if (emp != null) {
                            currentOnEmployeeClick(emp)
                        }
                        true
                    }
                    map.addOnMapClickListener { latLng ->
                        if (currentPickMode) {
                            currentOnMapTap(latLng.latitude, latLng.longitude)
                            true
                        } else {
                            false
                        }
                    }
                    map.setStyle(Style.Builder().fromUri(FREE_MAP_STYLE_URL)) {
                        val sig = buildSignature(employees, geofences, routeHistory, pickedLocation)
                        lastSignature[0] = sig
                        syncMapAnnotations(context, map, employees, geofences, routeHistory, pickedLocation, markerEmployeeMap)
                        val firstWithCoords = employees.firstOrNull { it.latitude != null && it.longitude != null }
                        val target = if (firstWithCoords != null) {
                            hasAutoCentered[0] = true
                            LatLng(firstWithCoords.latitude!!, firstWithCoords.longitude!!)
                        } else {
                            LatLng(20.5937, 78.9629)
                        }
                        map.cameraPosition = CameraPosition.Builder()
                            .target(target)
                            .zoom(if (firstWithCoords != null) 14.5 else 4.5)
                            .build()
                    }
                }
            }
        },
        update = { mv ->
            mv.getMapAsync { map ->
                val sig = buildSignature(employees, geofences, routeHistory, pickedLocation)
                if (sig != lastSignature[0]) {
                    lastSignature[0] = sig
                    syncMapAnnotations(context, map, employees, geofences, routeHistory, pickedLocation, markerEmployeeMap)
                }
                if (!hasAutoCentered[0]) {
                    val firstWithCoords = employees.firstOrNull { it.latitude != null && it.longitude != null }
                    if (firstWithCoords != null) {
                        hasAutoCentered[0] = true
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(firstWithCoords.latitude!!, firstWithCoords.longitude!!))
                            .zoom(14.5)
                            .build()
                    }
                }
            }
        }
    )
}

private fun buildSignature(
    employees: List<LiveEmployeeSnapshot>,
    geofences: List<GeofenceResponse>,
    routeHistory: List<LocationPingResponse>,
    pickedLocation: Pair<Double, Double>?
): String {
    val empSig = employees.joinToString("|") {
        "${it.userId}:${it.latitude}:${it.longitude}:${it.trackingStatus}:${it.batteryPercent}:${it.fullName}"
    }
    val geoSig = geofences.joinToString("|") {
        "${it.id}:${it.name}:${it.centerLat}:${it.centerLon}:${it.radiusMeters}"
    }
    val pickSig = pickedLocation?.let { "${it.first},${it.second}" } ?: ""
    return "$empSig#$geoSig#${routeHistory.size}#$pickSig"
}
