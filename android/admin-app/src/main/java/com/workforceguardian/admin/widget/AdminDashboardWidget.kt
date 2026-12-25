package com.workforceguardian.admin.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import android.widget.RemoteViews
import com.workforceguardian.admin.MainActivity
import com.workforceguardian.admin.R
import com.workforceguardian.core.network.DashboardStatsResponse
import com.workforceguardian.core.network.GeofenceResponse
import com.workforceguardian.core.network.LiveEmployeeSnapshot
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

class AdminDashboardWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        val appCtx = context.applicationContext
        // Immediately finish broadcast on timeout so Android never raises an ANR dialog.
        workerScope.launch {
            try {
                withTimeoutOrNull(7_000L) {
                    fetchAndRender(appCtx, appWidgetManager, appWidgetIds, reuseCachedData = false)
                }
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val isZoom = intent.action == ACTION_ZOOM_IN || intent.action == ACTION_ZOOM_OUT
        val isRefresh = intent.action == ACTION_REFRESH
        if (!isZoom && !isRefresh) return

        val appCtx = context.applicationContext
        if (intent.action == ACTION_ZOOM_IN) {
            setZoom(appCtx, getZoom(appCtx) + 1)
        } else if (intent.action == ACTION_ZOOM_OUT) {
            setZoom(appCtx, getZoom(appCtx) - 1)
        }

        val mgr = AppWidgetManager.getInstance(appCtx)
        val ids = mgr.getAppWidgetIds(ComponentName(appCtx, AdminDashboardWidget::class.java))
        if (ids.isEmpty()) return

        // Release the BroadcastReceiver immediately so rapid zoom/refresh taps can never ANR.
        val pending = goAsync()
        runCatching { pending.finish() }

        workerScope.launch {
            withTimeoutOrNull(9_000L) {
                fetchAndRender(appCtx, mgr, ids, reuseCachedData = isZoom)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.workforceguardian.admin.widget.ACTION_REFRESH"
        const val ACTION_ZOOM_IN = "com.workforceguardian.admin.widget.ACTION_ZOOM_IN"
        const val ACTION_ZOOM_OUT = "com.workforceguardian.admin.widget.ACTION_ZOOM_OUT"

        private const val WIDGET_PREFS = "karmdrishti_admin_widget_prefs"
        private const val KEY_ZOOM = "map_zoom"
        private const val MAP_W = 640
        private const val MAP_H = 340
        private const val DEFAULT_ZOOM = 16
        private const val MIN_ZOOM = 12
        private const val MAX_ZOOM = 18

        private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val tileCache = LruCache<String, Bitmap>(48)

        @Volatile private var cachedStats: DashboardStatsResponse? = null
        @Volatile private var cachedEmployees: List<LiveEmployeeSnapshot> = emptyList()
        @Volatile private var cachedGeofences: List<GeofenceResponse> = emptyList()
        @Volatile private var lastPushedSignature: String = ""

        private fun getZoom(context: Context): Int =
            context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_ZOOM, DEFAULT_ZOOM)
                .coerceIn(MIN_ZOOM, MAX_ZOOM)

        private fun setZoom(context: Context, zoom: Int) {
            context.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_ZOOM, zoom.coerceIn(MIN_ZOOM, MAX_ZOOM))
                .apply()
        }

        private fun baseViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_admin_dashboard)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPi = PendingIntent.getActivity(
                context,
                5101,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, launchPi)
            views.setOnClickPendingIntent(R.id.widget_map, launchPi)

            fun broadcastPi(action: String, reqCode: Int): PendingIntent {
                val i = Intent(context, AdminDashboardWidget::class.java).apply { this.action = action }
                return PendingIntent.getBroadcast(
                    context,
                    reqCode,
                    i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            views.setOnClickPendingIntent(R.id.widget_refresh, broadcastPi(ACTION_REFRESH, 5102))
            views.setOnClickPendingIntent(R.id.widget_zoom_in, broadcastPi(ACTION_ZOOM_IN, 5103))
            views.setOnClickPendingIntent(R.id.widget_zoom_out, broadcastPi(ACTION_ZOOM_OUT, 5104))
            return views
        }

        private fun timeLabel(): String =
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        fun pushStats(context: Context, stats: DashboardStatsResponse) {
            cachedStats = stats
            val sig = "${stats.currentlyTracking}:${stats.staleTracking}:${stats.openAlerts}"
            if (sig == lastPushedSignature) return
            lastPushedSignature = sig
            val appCtx = context.applicationContext
            workerScope.launch {
                val mgr = AppWidgetManager.getInstance(appCtx)
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, AdminDashboardWidget::class.java))
                if (ids.isEmpty()) return@launch
                val views = RemoteViews(appCtx.packageName, R.layout.widget_admin_dashboard)
                views.setTextViewText(R.id.widget_tracking, stats.currentlyTracking.toString())
                views.setTextViewText(R.id.widget_stale, stats.staleTracking.toString())
                views.setTextViewText(R.id.widget_alerts, stats.openAlerts.toString())
                views.setTextViewText(R.id.widget_updated, timeLabel())
                ids.forEach { mgr.partiallyUpdateAppWidget(it, views) }
            }
        }

        private fun latLonToWorldPx(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
            val scale = 256.0 * 2.0.pow(zoom)
            val x = (lon + 180.0) / 360.0 * scale
            val latRad = lat * PI / 180.0
            val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * scale
            return x to y
        }

        private fun fetchTile(z: Int, x: Int, y: Int): Bitmap? {
            val key = "$z/$x/$y"
            tileCache.get(key)?.let { return it }
            return runCatching {
                val url = URL("https://tile.openstreetmap.org/$z/$x/$y.png")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2_500
                    readTimeout = 3_000
                    setRequestProperty("User-Agent", "KarmDrishtiAdminWidget/1.0")
                }
                conn.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }?.also {
                    tileCache.put(key, it)
                }
            }.getOrNull()
        }

        private suspend fun renderMapBitmap(
            employees: List<LiveEmployeeSnapshot>,
            geofences: List<GeofenceResponse>,
            zoom: Int
        ): Bitmap = coroutineScope {
            val bmp = Bitmap.createBitmap(MAP_W, MAP_H, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.parseColor("#E2E8F0"))

            val focusEmp = employees.firstOrNull { it.trackingStatus == "tracking" && it.latitude != null && it.longitude != null }
                ?: employees.firstOrNull { it.latitude != null && it.longitude != null }
            val focusFence = geofences.firstOrNull { it.centerLat != null && it.centerLon != null }

            val centerLat = focusEmp?.latitude ?: focusFence?.centerLat ?: 22.803824
            val centerLon = focusEmp?.longitude ?: focusFence?.centerLon ?: 88.813328

            val (centerWorldX, centerWorldY) = latLonToWorldPx(centerLat, centerLon, zoom)
            val topLeftX = centerWorldX - MAP_W / 2.0
            val topLeftY = centerWorldY - MAP_H / 2.0

            val minTileX = floor(topLeftX / 256.0).toInt()
            val maxTileX = floor((topLeftX + MAP_W) / 256.0).toInt()
            val minTileY = floor(topLeftY / 256.0).toInt()
            val maxTileY = floor((topLeftY + MAP_H) / 256.0).toInt()

            val tileCount = 1 shl zoom
            val jobs = mutableListOf<kotlinx.coroutines.Deferred<Triple<Int, Int, Bitmap?>>>()
            for (tx in minTileX..maxTileX) {
                for (ty in minTileY..maxTileY) {
                    if (ty < 0 || ty >= tileCount) continue
                    val wrappedX = ((tx % tileCount) + tileCount) % tileCount
                    jobs.add(async(Dispatchers.IO) { Triple(tx, ty, fetchTile(zoom, wrappedX, ty)) })
                }
            }
            for ((tx, ty, tileBmp) in jobs.awaitAll()) {
                if (tileBmp == null) continue
                val drawX = (tx * 256.0 - topLeftX).toFloat()
                val drawY = (ty * 256.0 - topLeftY).toFloat()
                canvas.drawBitmap(tileBmp, drawX, drawY, null)
            }

            val metersPerPx = 156543.03392 * cos(centerLat * PI / 180.0) / 2.0.pow(zoom)

            for (fence in geofences) {
                val fLat = fence.centerLat ?: continue
                val fLon = fence.centerLon ?: continue
                val fRad = fence.radiusMeters ?: continue
                val (wx, wy) = latLonToWorldPx(fLat, fLon, zoom)
                val cx = (wx - topLeftX).toFloat()
                val cy = (wy - topLeftY).toFloat()
                val rPx = (fRad / metersPerPx).toFloat().coerceAtLeast(8f)

                val lower = fence.name.lowercase()
                val (fillCol, strokeCol) = when {
                    "primary" in lower -> Color.argb(45, 220, 38, 38) to Color.argb(220, 220, 38, 38)
                    "secondary" in lower -> Color.argb(28, 17, 24, 39) to Color.argb(210, 17, 24, 39)
                    else -> Color.argb(38, 37, 99, 235) to Color.argb(200, 37, 99, 235)
                }
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fillCol
                    style = Paint.Style.FILL
                }
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = strokeCol
                    style = Paint.Style.STROKE
                    strokeWidth = 2.0f
                }
                canvas.drawCircle(cx, cy, rPx, fillPaint)
                canvas.drawCircle(cx, cy, rPx, strokePaint)
            }

            val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            for (emp in employees) {
                val eLat = emp.latitude ?: continue
                val eLon = emp.longitude ?: continue
                val (wx, wy) = latLonToWorldPx(eLat, eLon, zoom)
                val cx = (wx - topLeftX).toFloat()
                val cy = (wy - topLeftY).toFloat()
                val dotColor = when (emp.trackingStatus) {
                    "tracking" -> Color.parseColor("#16A34A")
                    "stale" -> Color.parseColor("#D97706")
                    else -> Color.parseColor("#DC2626")
                }
                val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(70, Color.red(dotColor), Color.green(dotColor), Color.blue(dotColor))
                    style = Paint.Style.FILL
                }
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = dotColor
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(cx, cy, 18f, haloPaint)
                canvas.drawCircle(cx, cy, 11f, whitePaint)
                canvas.drawCircle(cx, cy, 8f, dotPaint)
            }

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(60, 15, 23, 42)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            canvas.drawRect(RectF(1f, 1f, MAP_W - 1f, MAP_H - 1f), borderPaint)
            bmp
        }

        private suspend fun fetchAndRender(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            reuseCachedData: Boolean
        ) {
            val tokenStore = TokenStore(context)
            val views = baseViews(context)
            if (!tokenStore.isLoggedIn) {
                views.setTextViewText(R.id.widget_tracking, "-")
                views.setTextViewText(R.id.widget_stale, "-")
                views.setTextViewText(R.id.widget_alerts, "-")
                views.setTextViewText(R.id.widget_updated, timeLabel())
                views.setTextViewText(R.id.widget_status, "Sign in to Admin to view live map")
                appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
                return
            }

            runCatching {
                val stats: DashboardStatsResponse
                val employees: List<LiveEmployeeSnapshot>
                val geofences: List<GeofenceResponse>

                if (reuseCachedData && cachedStats != null) {
                    stats = cachedStats!!
                    employees = cachedEmployees
                    geofences = cachedGeofences
                } else {
                    val api = WorkforceApi.create(tokenStore)
                    coroutineScope {
                        val sJob = async { api.getDashboard() }
                        val eJob = async { runCatching { api.getLiveEmployees() }.getOrDefault(cachedEmployees) }
                        val gJob = async { runCatching { api.listGeofences() }.getOrDefault(cachedGeofences) }
                        stats = sJob.await()
                        employees = eJob.await()
                        geofences = gJob.await()
                    }
                    cachedStats = stats
                    cachedEmployees = employees
                    cachedGeofences = geofences
                }
                Triple(stats, employees, geofences)
            }.onSuccess { (stats, employees, geofences) ->
                views.setTextViewText(R.id.widget_tracking, stats.currentlyTracking.toString())
                views.setTextViewText(R.id.widget_stale, stats.staleTracking.toString())
                views.setTextViewText(R.id.widget_alerts, stats.openAlerts.toString())
                views.setTextViewText(R.id.widget_updated, timeLabel())
                val zoom = getZoom(context)
                val mapBmp = renderMapBitmap(employees, geofences, zoom)
                views.setImageViewBitmap(R.id.widget_map, mapBmp)
                val activeCount = employees.count { it.trackingStatus == "tracking" }
                views.setTextViewText(
                    R.id.widget_status,
                    if (activeCount > 0) "$activeCount active • Zoom $zoom • Tap map to open" else "Zoom $zoom • Tap map to open"
                )
            }.onFailure {
                views.setTextViewText(R.id.widget_updated, timeLabel())
                views.setTextViewText(R.id.widget_status, "Sync delayed — tap ↻")
            }
            appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
        }
    }
}
