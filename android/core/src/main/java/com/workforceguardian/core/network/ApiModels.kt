package com.workforceguardian.core.network

import com.google.gson.annotations.SerializedName

data class LoginRequest(
    val email: String,
    val password: String,
    @SerializedName("device_fingerprint") val deviceFingerprint: String? = null
)

data class RegisterInviteRequest(
    @SerializedName("invite_token") val inviteToken: String,
    val password: String,
    val phone: String? = null,
    @SerializedName("consent_accepted") val consentAccepted: Boolean,
    @SerializedName("consent_version") val consentVersion: String = "1.0",
    @SerializedName("device_fingerprint") val deviceFingerprint: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sdk_int") val sdkInt: Int? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    @SerializedName("has_play_services") val hasPlayServices: Boolean = true
)

data class RefreshRequest(
    @SerializedName("refresh_token") val refreshToken: String
)

data class GoogleAuthRequest(
    @SerializedName("id_token") val idToken: String,
    val phone: String? = null,
    @SerializedName("firebase_phone_id_token") val firebasePhoneIdToken: String? = null,
    @SerializedName("phone_verification_token") val phoneVerificationToken: String? = null,
    @SerializedName("consent_accepted") val consentAccepted: Boolean = true,
    @SerializedName("consent_version") val consentVersion: String = "1.0",
    @SerializedName("device_fingerprint") val deviceFingerprint: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sdk_int") val sdkInt: Int? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    @SerializedName("has_play_services") val hasPlayServices: Boolean = true
)

data class UserSummary(
    val id: String,
    @SerializedName("org_id") val orgId: String,
    val email: String,
    @SerializedName("full_name") val fullName: String,
    val phone: String? = null,
    @SerializedName("employee_code") val employeeCode: String? = null,
    val department: String? = null,
    val role: String,
    @SerializedName("is_active") val isActive: Boolean,
    @SerializedName("consent_accepted_at") val consentAcceptedAt: String? = null
)

data class TokenResponse(
    @SerializedName("access_token") val accessToken: String,
    @SerializedName("refresh_token") val refreshToken: String,
    @SerializedName("token_type") val tokenType: String,
    @SerializedName("expires_at") val expiresAt: String,
    val user: UserSummary,
    @SerializedName("device_id") val deviceId: String? = null
)

data class DeviceRegisterRequest(
    @SerializedName("device_fingerprint") val deviceFingerprint: String,
    @SerializedName("device_name") val deviceName: String? = null,
    val manufacturer: String,
    val model: String,
    @SerializedName("android_version") val androidVersion: String,
    @SerializedName("sdk_int") val sdkInt: Int? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    @SerializedName("app_signature_sha256") val appSignatureSha256: String? = null,
    @SerializedName("has_play_services") val hasPlayServices: Boolean = true,
    @SerializedName("is_rooted_reported") val isRootedReported: Boolean = false
)

data class DeviceDiagnosticsRequest(
    @SerializedName("gps_enabled") val gpsEnabled: Boolean,
    @SerializedName("location_permission_granted") val locationPermissionGranted: Boolean,
    @SerializedName("background_permission_granted") val backgroundPermissionGranted: Boolean,
    @SerializedName("battery_optimization_ignored") val batteryOptimizationIgnored: Boolean,
    @SerializedName("battery_percent") val batteryPercent: Int? = null,
    @SerializedName("is_charging") val isCharging: Boolean? = null,
    @SerializedName("network_type") val networkType: String? = null,
    @SerializedName("is_rooted_reported") val isRootedReported: Boolean? = null,
    val manufacturer: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sim_present") val simPresent: Boolean? = null,
    @SerializedName("sim_changed") val simChanged: Boolean? = null,
    @SerializedName("sim_summary") val simSummary: String? = null
)

data class DeviceRevokeRequest(val reason: String)

data class DeviceResponse(
    val id: String,
    @SerializedName("user_id") val userId: String,
    val manufacturer: String,
    val model: String,
    @SerializedName("android_version") val androidVersion: String,
    @SerializedName("has_play_services") val hasPlayServices: Boolean,
    @SerializedName("is_rooted_reported") val isRootedReported: Boolean,
    @SerializedName("is_revoked") val isRevoked: Boolean,
    @SerializedName("revoked_reason") val revokedReason: String? = null,
    @SerializedName("gps_enabled") val gpsEnabled: Boolean? = null,
    @SerializedName("location_permission_granted") val locationPermissionGranted: Boolean? = null,
    @SerializedName("battery_optimization_ignored") val batteryOptimizationIgnored: Boolean? = null,
    @SerializedName("last_battery_percent") val lastBatteryPercent: Int? = null,
    @SerializedName("last_is_charging") val lastIsCharging: Boolean? = null,
    @SerializedName("last_network_type") val lastNetworkType: String? = null,
    @SerializedName("last_seen_at") val lastSeenAt: String? = null
)

data class ShiftStartRequest(
    @SerializedName("device_id") val deviceId: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val notes: String? = null
)

data class ShiftEndRequest(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val notes: String? = null
)

data class ShiftResponse(
    val id: String,
    @SerializedName("user_id") val userId: String,
    @SerializedName("device_id") val deviceId: String? = null,
    val status: String,
    @SerializedName("started_at") val startedAt: String,
    @SerializedName("ended_at") val endedAt: String? = null
)

data class LocationPingInput(
    val latitude: Double,
    val longitude: Double,
    @SerializedName("accuracy_meters") val accuracyMeters: Double,
    @SerializedName("recorded_at") val recordedAt: String,
    @SerializedName("speed_mps") val speedMps: Double? = null,
    @SerializedName("bearing_deg") val bearingDeg: Double? = null,
    @SerializedName("altitude_meters") val altitudeMeters: Double? = null,
    val provider: String = "fused",
    @SerializedName("gps_enabled") val gpsEnabled: Boolean = true,
    @SerializedName("battery_percent") val batteryPercent: Int? = null,
    @SerializedName("is_charging") val isCharging: Boolean? = null,
    @SerializedName("network_type") val networkType: String? = null,
    @SerializedName("is_mock_location") val isMockLocation: Boolean = false,
    @SerializedName("is_rooted_reported") val isRootedReported: Boolean = false
)

data class LocationBatchRequest(
    @SerializedName("device_id") val deviceId: String? = null,
    val pings: List<LocationPingInput>
)

data class LocationPingResponse(
    val id: String,
    @SerializedName("user_id") val userId: String,
    val latitude: Double,
    val longitude: Double,
    @SerializedName("accuracy_meters") val accuracyMeters: Double,
    @SerializedName("speed_mps") val speedMps: Double? = null,
    @SerializedName("bearing_deg") val bearingDeg: Double? = null,
    val provider: String,
    @SerializedName("recorded_at") val recordedAt: String,
    @SerializedName("received_at") val receivedAt: String,
    @SerializedName("battery_percent") val batteryPercent: Int? = null,
    @SerializedName("is_charging") val isCharging: Boolean? = null,
    @SerializedName("integrity_score") val integrityScore: Int,
    @SerializedName("integrity_flags") val integrityFlags: List<String> = emptyList()
)

data class LiveEmployeeSnapshot(
    @SerializedName("user_id") val userId: String,
    @SerializedName("full_name") val fullName: String,
    val email: String,
    val phone: String? = null,
    @SerializedName("employee_code") val employeeCode: String? = null,
    val department: String? = null,
    @SerializedName("is_active") val isActive: Boolean,
    @SerializedName("tracking_status") val trackingStatus: String,
    @SerializedName("shift_id") val shiftId: String? = null,
    @SerializedName("shift_started_at") val shiftStartedAt: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    @SerializedName("accuracy_meters") val accuracyMeters: Double? = null,
    @SerializedName("speed_mps") val speedMps: Double? = null,
    @SerializedName("bearing_deg") val bearingDeg: Double? = null,
    val provider: String? = null,
    @SerializedName("last_recorded_at") val lastRecordedAt: String? = null,
    @SerializedName("last_received_at") val lastReceivedAt: String? = null,
    @SerializedName("battery_percent") val batteryPercent: Int? = null,
    @SerializedName("is_charging") val isCharging: Boolean? = null,
    @SerializedName("network_type") val networkType: String? = null,
    @SerializedName("gps_enabled") val gpsEnabled: Boolean? = null,
    @SerializedName("location_permission_granted") val locationPermissionGranted: Boolean? = null,
    @SerializedName("battery_optimization_ignored") val batteryOptimizationIgnored: Boolean? = null,
    @SerializedName("device_id") val deviceId: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sim_summary") val simSummary: String? = null,
    @SerializedName("is_rooted_reported") val isRootedReported: Boolean = false,
    @SerializedName("integrity_score") val integrityScore: Int = 0,
    @SerializedName("integrity_flags") val integrityFlags: List<String> = emptyList()
)

data class GeofenceCreateRequest(
    val name: String,
    val description: String? = null,
    @SerializedName("fence_type") val fenceType: String = "circle",
    @SerializedName("center_lat") val centerLat: Double? = null,
    @SerializedName("center_lon") val centerLon: Double? = null,
    @SerializedName("radius_meters") val radiusMeters: Double? = null,
    @SerializedName("polygon_coords") val polygonCoords: List<List<Double>>? = null,
    @SerializedName("notify_on_enter") val notifyOnEnter: Boolean = true,
    @SerializedName("notify_on_exit") val notifyOnExit: Boolean = true
)

data class GeofenceResponse(
    val id: String,
    val name: String,
    val description: String? = null,
    @SerializedName("fence_type") val fenceType: String,
    @SerializedName("center_lat") val centerLat: Double? = null,
    @SerializedName("center_lon") val centerLon: Double? = null,
    @SerializedName("radius_meters") val radiusMeters: Double? = null,
    @SerializedName("polygon_coords") val polygonCoords: List<List<Double>>? = null,
    @SerializedName("is_active") val isActive: Boolean
)

data class AlertResponse(
    val id: String,
    @SerializedName("user_id") val userId: String? = null,
    @SerializedName("alert_type") val alertType: String,
    val severity: String,
    val status: String,
    val title: String,
    val message: String,
    @SerializedName("created_at") val createdAt: String
)

data class AuditLogResponse(
    val id: String,
    val action: String,
    @SerializedName("target_type") val targetType: String,
    @SerializedName("target_id") val targetId: String? = null,
    @SerializedName("created_at") val createdAt: String
)

data class IntegrityEventResponse(
    val id: String,
    @SerializedName("user_id") val userId: String,
    @SerializedName("device_id") val deviceId: String? = null,
    @SerializedName("risk_score") val riskScore: Int,
    val signals: List<String> = emptyList(),
    @SerializedName("created_at") val createdAt: String
)

data class DashboardStatsResponse(
    @SerializedName("total_employees") val totalEmployees: Int,
    @SerializedName("active_employees") val activeEmployees: Int,
    @SerializedName("inactive_employees") val inactiveEmployees: Int,
    @SerializedName("currently_tracking") val currentlyTracking: Int,
    @SerializedName("stale_tracking") val staleTracking: Int,
    @SerializedName("open_alerts") val openAlerts: Int,
    @SerializedName("high_risk_events_24h") val highRiskEvents24h: Int,
    @SerializedName("active_geofences") val activeGeofences: Int
)

data class CreateInvitationRequest(
    val email: String,
    @SerializedName("full_name") val fullName: String,
    @SerializedName("employee_code") val employeeCode: String? = null,
    val department: String? = null
)

data class InvitationResponse(
    val id: String,
    val email: String,
    @SerializedName("full_name") val fullName: String,
    @SerializedName("invite_token") val inviteToken: String? = null,
    @SerializedName("expires_at") val expiresAt: String
)

data class EmployeeUpdateRequest(
    @SerializedName("full_name") val fullName: String? = null,
    val phone: String? = null,
    @SerializedName("employee_code") val employeeCode: String? = null,
    val department: String? = null,
    @SerializedName("is_active") val isActive: Boolean? = null
)

data class EmailOtpRequest(
    val email: String
)

data class EmailOtpResponse(
    val status: String,
    @SerializedName("expires_in_seconds") val expiresInSeconds: Int = 600
)

data class ChangePasswordRequest(
    @SerializedName("current_password") val currentPassword: String,
    @SerializedName("new_password") val newPassword: String
)

data class ForgotPasswordRequest(
    val email: String
)

data class ForgotPasswordVerifyRequest(
    val email: String,
    val otp: String,
    @SerializedName("new_password") val newPassword: String
)

data class PhoneOtpRequest(
    val phone: String
)

data class PhoneOtpRequestResponse(
    val status: String,
    val phone: String,
    @SerializedName("expires_in_seconds") val expiresInSeconds: Int = 600
)

data class PhoneOtpVerifyRequest(
    val phone: String,
    val otp: String
)

data class PhoneOtpVerifyResponse(
    val status: String,
    val phone: String,
    @SerializedName("phone_verification_token") val phoneVerificationToken: String,
    @SerializedName("expires_in_seconds") val expiresInSeconds: Int = 1800
)

data class SmsQueueItemResponse(
    val id: String,
    val phone: String,
    val message: String,
    @SerializedName("created_at") val createdAt: String
)

data class SmsQueueAckRequest(
    val success: Boolean = true
)

data class PendingStatusRequest(
    @SerializedName("pending_token") val pendingToken: String,
    @SerializedName("device_fingerprint") val deviceFingerprint: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sdk_int") val sdkInt: Int? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    @SerializedName("has_play_services") val hasPlayServices: Boolean = true
)

data class PendingStatusResponse(
    val status: String,
    val email: String? = null,
    @SerializedName("full_name") val fullName: String? = null,
    val phone: String? = null,
    val message: String? = null,
    val tokens: TokenResponse? = null
)

data class EmailOtpVerifyRequest(
    val email: String,
    val otp: String,
    @SerializedName("full_name") val fullName: String? = null,
    val phone: String? = null,
    @SerializedName("firebase_phone_id_token") val firebasePhoneIdToken: String? = null,
    @SerializedName("phone_verification_token") val phoneVerificationToken: String? = null,
    @SerializedName("consent_accepted") val consentAccepted: Boolean = true,
    @SerializedName("consent_version") val consentVersion: String = "1.0",
    @SerializedName("device_fingerprint") val deviceFingerprint: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    @SerializedName("android_version") val androidVersion: String? = null,
    @SerializedName("sdk_int") val sdkInt: Int? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    @SerializedName("has_play_services") val hasPlayServices: Boolean = true
)
