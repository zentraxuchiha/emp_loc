package com.workforceguardian.core.network

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

class TokenStore(private val appContext: Context) {
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("wg_session_prefs", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = DEFAULT_BASE_URL
        set(_) { /* Locked to permanent production server address */ }

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_REFRESH_TOKEN, value).apply()

    var deviceId: String?
        get() = prefs.getString(KEY_DEVICE_ID, null)
        set(value) = prefs.edit().putString(KEY_DEVICE_ID, value).apply()

    var userId: String?
        get() = prefs.getString(KEY_USER_ID, null)
        set(value) = prefs.edit().putString(KEY_USER_ID, value).apply()

    var userName: String?
        get() = prefs.getString(KEY_USER_NAME, null)
        set(value) = prefs.edit().putString(KEY_USER_NAME, value).apply()

    var userEmail: String?
        get() = prefs.getString(KEY_USER_EMAIL, null)
        set(value) = prefs.edit().putString(KEY_USER_EMAIL, value).apply()

    var activeShiftId: String?
        get() = prefs.getString(KEY_ACTIVE_SHIFT_ID, null)
        set(value) = prefs.edit().putString(KEY_ACTIVE_SHIFT_ID, value).apply()

    var lastSyncIso: String?
        get() = prefs.getString(KEY_LAST_SYNC, null)
        set(value) = prefs.edit().putString(KEY_LAST_SYNC, value).apply()

    var consentAccepted: Boolean
        get() = prefs.getBoolean(KEY_CONSENT_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT_ACCEPTED, value).apply()

    var boundSimSignature: String?
        get() = prefs.getString(KEY_BOUND_SIM_SIG, null)
        set(value) = prefs.edit().putString(KEY_BOUND_SIM_SIG, value).apply()

    var boundSimSummary: String?
        get() = prefs.getString(KEY_BOUND_SIM_SUMMARY, null)
        set(value) = prefs.edit().putString(KEY_BOUND_SIM_SUMMARY, value).apply()

    var pendingApprovalToken: String?
        get() = prefs.getString(KEY_PENDING_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_PENDING_TOKEN, value).apply()

    var pendingApprovalEmail: String?
        get() = prefs.getString(KEY_PENDING_EMAIL, null)
        set(value) = prefs.edit().putString(KEY_PENDING_EMAIL, value).apply()

    var pendingApprovalName: String?
        get() = prefs.getString(KEY_PENDING_NAME, null)
        set(value) = prefs.edit().putString(KEY_PENDING_NAME, value).apply()

    var pendingApprovalPhone: String?
        get() = prefs.getString(KEY_PENDING_PHONE, null)
        set(value) = prefs.edit().putString(KEY_PENDING_PHONE, value).apply()

    val isPendingApproval: Boolean
        get() = !pendingApprovalToken.isNullOrBlank()

    fun savePendingApproval(token: String, email: String?, fullName: String?, phone: String?) {
        prefs.edit()
            .putString(KEY_PENDING_TOKEN, token)
            .putString(KEY_PENDING_EMAIL, email)
            .putString(KEY_PENDING_NAME, fullName)
            .putString(KEY_PENDING_PHONE, phone)
            .apply()
    }

    fun clearPendingApproval() {
        prefs.edit()
            .remove(KEY_PENDING_TOKEN)
            .remove(KEY_PENDING_EMAIL)
            .remove(KEY_PENDING_NAME)
            .remove(KEY_PENDING_PHONE)
            .apply()
    }

    fun getOrCreateDeviceFingerprint(): String {
        // Prefer hardware/signing-key-scoped ANDROID_ID so Clear Data or Reinstall
        // cannot spoof a new device fingerprint on the same physical phone.
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()?.trim()
        if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("karmdrishti:$androidId".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(32)
            val stable = "aid-$digest"
            prefs.edit().putString(KEY_DEVICE_FP, stable).apply()
            return stable
        }
        val existing = prefs.getString(KEY_DEVICE_FP, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "wg-${UUID.randomUUID()}"
        prefs.edit().putString(KEY_DEVICE_FP, generated).apply()
        return generated
    }

    fun saveSession(tokens: TokenResponse) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, tokens.accessToken)
            .putString(KEY_REFRESH_TOKEN, tokens.refreshToken)
            .putString(KEY_USER_ID, tokens.user.id)
            .putString(KEY_USER_NAME, tokens.user.fullName)
            .putString(KEY_USER_EMAIL, tokens.user.email)
            .apply()
        if (!tokens.deviceId.isNullOrBlank()) {
            deviceId = tokens.deviceId
        }
    }

    fun clearSession() {
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_USER_ID)
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_ACTIVE_SHIFT_ID)
            .apply()
    }

    val isLoggedIn: Boolean
        get() = !accessToken.isNullOrBlank() && !userId.isNullOrBlank()

    companion object {
        // Default points to the live deployed KarmDrishti backend on Render
        const val DEFAULT_BASE_URL = "https://workforce-guardian-api.onrender.com"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_FP = "device_fp"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_PENDING_TOKEN = "pending_approval_token"
        private const val KEY_PENDING_EMAIL = "pending_approval_email"
        private const val KEY_PENDING_NAME = "pending_approval_name"
        private const val KEY_PENDING_PHONE = "pending_approval_phone"
        private const val KEY_ACTIVE_SHIFT_ID = "active_shift_id"
        private const val KEY_LAST_SYNC = "last_sync"
        private const val KEY_CONSENT_ACCEPTED = "consent_accepted"
        private const val KEY_BOUND_SIM_SIG = "bound_sim_sig"
        private const val KEY_BOUND_SIM_SUMMARY = "bound_sim_summary"
    }
}
