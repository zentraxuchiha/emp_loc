package com.workforceguardian.employee.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.workforceguardian.core.network.TokenStore

class BootAndRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == ACTION_RESTART_TRACKING
        ) {
            val tokenStore = TokenStore(context)
            if (tokenStore.isLoggedIn && !tokenStore.activeShiftId.isNullOrBlank()) {
                runCatching {
                    LocationTrackingService.start(context)
                }
            }
        }
    }

    companion object {
        const val ACTION_RESTART_TRACKING = "com.workforceguardian.action.RESTART_TRACKING"
    }
}
