package com.workforceguardian.admin.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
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
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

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

@Suppress("DEPRECATION")
private fun syncMapAnnotations(
    context: android.content.Context,
    map: MapLibreMap,
    employees: List<LiveEmployeeSnapshot>,
    routeHistory: List<LocationPingResponse>,
    markerEmployeeMap: MutableMap<Long, LiveEmployeeSnapshot>
) {
    map.clear()
    markerEmployeeMap.clear()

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
                        // Open anchored bottom sheet instead of floating info window
                        // so details never detach while zooming or panning the map.
                        markerEmployeeMap[marker.id]?.let(onEmployeeClick)
                        true
                    }
                    map.setStyle(Style.Builder().fromUri(FREE_MAP_STYLE_URL)) {
                        lastSignature[0] = employees.joinToString("|") { "${it.userId}:${it.latitude}:${it.longitude}:${it.trackingStatus}:${it.batteryPercent}" } + "#${routeHistory.size}"
                        syncMapAnnotations(context, map, employees, routeHistory, markerEmployeeMap)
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
                val sig = employees.joinToString("|") { "${it.userId}:${it.latitude}:${it.longitude}:${it.trackingStatus}:${it.batteryPercent}" } + "#${routeHistory.size}"
                if (sig != lastSignature[0]) {
                    lastSignature[0] = sig
                    syncMapAnnotations(context, map, employees, routeHistory, markerEmployeeMap)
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
