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
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

// Free, open-source MapLibre vector style from OpenFreeMap (no API key or Google Maps billing)
private const val FREE_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

@Composable
fun WorkforceMapLibreView(
    employees: List<LiveEmployeeSnapshot>,
    geofences: List<GeofenceResponse>,
    routeHistory: List<LocationPingResponse>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    remember {
        MapLibre.getInstance(context)
        true
    }
    val mapView = remember { MapView(context) }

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
                    map.setStyle(Style.Builder().fromUri(FREE_MAP_STYLE_URL)) { style ->
                        val clusterSource = GeoJsonSource(
                            "employees-source",
                            FeatureCollection.fromFeatures(emptyArray()),
                            GeoJsonOptions()
                                .withCluster(true)
                                .withClusterMaxZoom(14)
                                .withClusterRadius(45)
                        )
                        style.addSource(clusterSource)
                        style.addSource(GeoJsonSource("route-source", FeatureCollection.fromFeatures(emptyArray())))
                        style.addSource(GeoJsonSource("geofence-source", FeatureCollection.fromFeatures(emptyArray())))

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
                        style.addLayer(
                            CircleLayer("employees-layer", "employees-source").withProperties(
                                circleColor("#0F766E"),
                                circleRadius(8f),
                                circleStrokeColor("#FFFFFF"),
                                circleStrokeWidth(2f)
                            )
                        )

                        // Default center: India (Bengaluru)
                        val firstWithCoords = employees.firstOrNull { it.latitude != null && it.longitude != null }
                        val target = if (firstWithCoords != null) {
                            LatLng(firstWithCoords.latitude!!, firstWithCoords.longitude!!)
                        } else {
                            LatLng(20.5937, 78.9629)
                        }
                        map.cameraPosition = CameraPosition.Builder().target(target).zoom(if (firstWithCoords != null) 12.0 else 4.5).build()
                    }
                }
            }
        },
        update = { mv ->
            mv.getMapAsync { map ->
                val style = map.style ?: return@getMapAsync
                val empFeatures = employees.mapNotNull { emp ->
                    val lat = emp.latitude ?: return@mapNotNull null
                    val lon = emp.longitude ?: return@mapNotNull null
                    Feature.fromGeometry(Point.fromLngLat(lon, lat)).apply {
                        addStringProperty("name", emp.fullName)
                        addStringProperty("status", emp.trackingStatus)
                    }
                }
                style.getSourceAs<GeoJsonSource>("employees-source")
                    ?.setGeoJson(FeatureCollection.fromFeatures(empFeatures))

                val fenceFeatures = geofences.mapNotNull { f ->
                    val lat = f.centerLat ?: return@mapNotNull null
                    val lon = f.centerLon ?: return@mapNotNull null
                    Feature.fromGeometry(Point.fromLngLat(lon, lat))
                }
                style.getSourceAs<GeoJsonSource>("geofence-source")
                    ?.setGeoJson(FeatureCollection.fromFeatures(fenceFeatures))

                val routePoints = routeHistory.map { Point.fromLngLat(it.longitude, it.latitude) }
                if (routePoints.size >= 2) {
                    style.getSourceAs<GeoJsonSource>("route-source")
                        ?.setGeoJson(FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(routePoints))))
                }
            }
        }
    )
}
