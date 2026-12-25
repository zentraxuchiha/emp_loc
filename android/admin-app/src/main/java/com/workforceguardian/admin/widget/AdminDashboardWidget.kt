package com.workforceguardian.admin.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.workforceguardian.admin.MainActivity
import com.workforceguardian.admin.R
import com.workforceguardian.core.network.DashboardStatsResponse
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AdminDashboardWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                fetchAndRender(context, appWidgetManager, appWidgetIds)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, AdminDashboardWidget::class.java))
            if (ids.isEmpty()) return
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    fetchAndRender(context, mgr, ids)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.workforceguardian.admin.widget.ACTION_REFRESH"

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

            val refreshIntent = Intent(context, AdminDashboardWidget::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                5102,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh, refreshPi)
            return views
        }

        private fun timeLabel(): String =
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        fun pushStats(context: Context, stats: DashboardStatsResponse) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, AdminDashboardWidget::class.java))
            if (ids.isEmpty()) return
            val views = baseViews(context)
            views.setTextViewText(R.id.widget_tracking, stats.currentlyTracking.toString())
            views.setTextViewText(R.id.widget_stale, stats.staleTracking.toString())
            views.setTextViewText(R.id.widget_alerts, stats.openAlerts.toString())
            views.setTextViewText(R.id.widget_active, stats.activeEmployees.toString())
            views.setTextViewText(R.id.widget_updated, timeLabel())
            views.setTextViewText(R.id.widget_status, "Total: ${stats.totalEmployees} • Risk 24h: ${stats.highRiskEvents24h}")
            ids.forEach { mgr.updateAppWidget(it, views) }
        }

        private suspend fun fetchAndRender(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val tokenStore = TokenStore(context)
            val views = baseViews(context)
            if (!tokenStore.isLoggedIn) {
                views.setTextViewText(R.id.widget_tracking, "-")
                views.setTextViewText(R.id.widget_stale, "-")
                views.setTextViewText(R.id.widget_alerts, "-")
                views.setTextViewText(R.id.widget_active, "-")
                views.setTextViewText(R.id.widget_updated, timeLabel())
                views.setTextViewText(R.id.widget_status, "Sign in to view live stats")
                appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
                return
            }

            runCatching {
                WorkforceApi.create(tokenStore).getDashboard()
            }.onSuccess { stats ->
                views.setTextViewText(R.id.widget_tracking, stats.currentlyTracking.toString())
                views.setTextViewText(R.id.widget_stale, stats.staleTracking.toString())
                views.setTextViewText(R.id.widget_alerts, stats.openAlerts.toString())
                views.setTextViewText(R.id.widget_active, stats.activeEmployees.toString())
                views.setTextViewText(R.id.widget_updated, timeLabel())
                views.setTextViewText(R.id.widget_status, "Total: ${stats.totalEmployees} • Risk 24h: ${stats.highRiskEvents24h}")
            }.onFailure {
                views.setTextViewText(R.id.widget_updated, timeLabel())
                views.setTextViewText(R.id.widget_status, "Sync delayed — tap Refresh")
            }
            appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
        }
    }
}
