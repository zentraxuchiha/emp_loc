package com.workforceguardian.admin.map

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
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

// Free, open-source MapLibre vector style from OpenFreeMap (no API key or Google Maps billing)
private const val FREE_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

private fun buildEmployeeFeatures(employees: List<LiveEmployeeSnapshot>): FeatureCollection {
    val features = employees.mapNotNull { emp ->
        val lat = emp.latitude ?: return@mapNotNull null
        val lon = emp.longitude ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(lon, lat)).apply {
            addStringProperty("user_id", emp.userId)
            addStringProperty("name", emp.fullName)
            addStringProperty("status", emp.trackingStatus)
            addStringProperty("battery", "${emp.batteryPercent ?: "?"}%")
            addStringProperty(
                "label",
                "${emp.fullName} (${emp.batteryPercent ?: "?"}%)"
            )
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun buildGeofenceFeatures(geofences: List<GeofenceResponse>): FeatureCollection {
    val features = geofences.mapNotNull { f ->
        val lat = f.centerLat ?: return@mapNotNull null
        val lon = f.centerLon ?: return@mapNotNull null
        Feature.fromGeometry(Point.fromLngLat(lon, lat))
    }
    return FeatureCollection.fromFeatures(features)
}

private fun buildRouteFeatures(routeHistory: List<LocationPingResponse>): FeatureCollection {
    val pts = routeHistory.map { Point.fromLngLat(it.longitude, it.latitude) }
    return if (pts.size >= 2) {
        FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(pts)))
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
}

private fun pushDataToStyle(
    style: Style,
    employees: List<LiveEmployeeSnapshot>,
    geofences: List<GeofenceResponse>,
    routeHistory: List<LocationPingResponse>
) {
    style.getSourceAs<GeoJsonSource>("employees-source")
        ?.setGeoJson(buildEmployeeFeatures(employees))
    style.getSourceAs<GeoJsonSource>("geofence-source")
        ?.setGeoJson(buildGeofenceFeatures(geofences))
    style.getSourceAs<GeoJsonSource>("route-source")
        ?.setGeoJson(buildRouteFeatures(routeHistory))
}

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
                    map.addOnMapClickListener { latLng ->
                        val screenPt = map.projection.toScreenLocation(latLng)
                        val hit = map.queryRenderedFeatures(screenPt, "employees-layer")
                        val userId = hit.firstOrNull()?.getStringProperty("user_id")
                        if (userId != null) {
                            employees.firstOrNull { it.userId == userId }?.let(onEmployeeClick)
                            true
                        } else {
                            false
                        }
                    }

                    map.setStyle(Style.Builder().fromUri(FREE_MAP_STYLE_URL)) { style ->
                        // Add sources WITH initial live data so markers appear immediately
                        style.addSource(GeoJsonSource("employees-source", buildEmployeeFeatures(employees)))
                        style.addSource(GeoJsonSource("route-source", buildRouteFeatures(routeHistory)))
                        style.addSource(GeoJsonSource("geofence-source", buildGeofenceFeatures(geofences)))

                        style.addLayer(
                            CircleLayer("geofence-layer", "geofence-source").withProperties(
                                circleColor("#0F766E"),
                                circleOpacity(0.18f),
                                circleRadius(26f),
                                circleStrokeColor("#0F766E"),
                                circleStrokeWidth(2f)
                            )
                        )
                        style.addLayer(
                            LineLayer("route-layer", "route-source").withProperties(
                                lineColor("#2563EB"),
                                lineWidth(3.5f)
                            )
                        )
                        // Subtle accuracy halo behind the employee pin
                        style.addLayer(
                            CircleLayer("employees-halo-layer", "employees-source").withProperties(
                                circleColor("#16A34A"),
                                circleOpacity(0.22f),
                                circleRadius(20f)
                            )
                        )
                        // Crisp employee dot (green = tracking, amber = stale, gray = idle)
                        style.addLayer(
                            CircleLayer("employees-layer", "employees-source").withProperties(
                                circleColor(
                                    Expression.match(
                                        Expression.get("status"),
                                        Expression.literal("tracking"), Expression.color(0xFF16A34A.toInt()),
                                        Expression.literal("stale"), Expression.color(0xFFD97706.toInt()),
                                        Expression.color(0xFF0F766E.toInt())
                                    )
                                ),
                                circleRadius(9f),
                                circleStrokeColor("#FFFFFF"),
                                circleStrokeWidth(3f)
                            )
                        )
                        // Visible employee name + battery label above dot
                        style.addLayer(
                            SymbolLayer("employees-label-layer", "employees-source").withProperties(
                                textField(Expression.get("label")),
                                textSize(12.5f),
                                textColor("#0F172A"),
                                textHaloColor("#FFFFFF"),
                                textHaloWidth(2f),
                                textOffset(arrayOf(0f, -1.8f)),
                                textAllowOverlap(true)
                            )
                        )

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
                val style = map.style ?: return@getMapAsync
                if (style.isFullyLoaded) {
                    pushDataToStyle(style, employees, geofences, routeHistory)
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
        }
    )
}
