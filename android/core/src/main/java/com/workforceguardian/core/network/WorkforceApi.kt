package com.workforceguardian.core.network

import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Convert Retrofit HttpException / network exceptions into concise, human-readable
 * messages instead of raw strings like "HTTP 404 Not Found".
 */
fun friendlyApiError(err: Throwable, fallback: String = "Something went wrong. Please try again."): String {
    if (err is retrofit2.HttpException) {
        val body = runCatching { err.response()?.errorBody()?.string() }.getOrNull()
        val detail = runCatching {
            val raw = org.json.JSONObject(body ?: "").opt("detail")
            if (raw is String && raw.isNotBlank()) raw.trim() else null
        }.getOrNull()
        if (!detail.isNullOrBlank()) return detail
        return when (err.code()) {
            400 -> "Invalid request. Please check your input."
            401 -> "Incorrect email, code, or password."
            403 -> "Access denied."
            404 -> "Account or record not found."
            409 -> "This record already exists."
            422 -> "Please check the entered details and try again."
            429 -> "Too many attempts. Please wait a moment and try again."
            502, 503, 504 -> "Server is temporarily busy or restarting. Please try again shortly."
            in 500..599 -> "Server error. Please try again shortly."
            else -> fallback
        }
    }
    return when (err) {
        is UnknownHostException -> "No internet connection. Check your network and try again."
        is SocketTimeoutException -> "Connection timed out. Please try again."
        is ConnectException -> "Could not reach the server. Please try again."
        else -> err.message?.takeIf { !it.startsWith("HTTP ", ignoreCase = true) } ?: fallback
    }
}

interface WorkforceApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): TokenResponse

    @POST("api/v1/auth/register-invite")
    suspend fun registerWithInvite(@Body body: RegisterInviteRequest): TokenResponse

    @POST("api/v1/auth/google")
    suspend fun googleSignIn(@Body body: GoogleAuthRequest): TokenResponse

    @POST("api/v1/auth/email-otp/request")
    suspend fun requestEmailOtp(@Body body: EmailOtpRequest): EmailOtpResponse

    @POST("api/v1/auth/email-otp/verify")
    suspend fun verifyEmailOtp(@Body body: EmailOtpVerifyRequest): TokenResponse

    @POST("api/v1/auth/change-password")
    suspend fun changePassword(@Body body: ChangePasswordRequest)

    @POST("api/v1/auth/forgot-password/request")
    suspend fun requestPasswordReset(@Body body: ForgotPasswordRequest)

    @POST("api/v1/auth/forgot-password/verify")
    suspend fun verifyPasswordReset(@Body body: ForgotPasswordVerifyRequest)

    @POST("api/v1/auth/phone-otp/request")
    suspend fun requestPhoneOtp(@Body body: PhoneOtpRequest): PhoneOtpRequestResponse

    @POST("api/v1/auth/phone-otp/verify")
    suspend fun verifyPhoneOtp(@Body body: PhoneOtpVerifyRequest): PhoneOtpVerifyResponse

    @POST("api/v1/auth/pending-status")
    suspend fun checkPendingStatus(@Body body: PendingStatusRequest): PendingStatusResponse

    @GET("api/v1/admin/sms-queue")
    suspend fun claimSmsQueue(): List<SmsQueueItemResponse>

    @POST("api/v1/admin/sms-queue/{itemId}/ack")
    suspend fun ackSmsQueueItem(
        @Path("itemId") itemId: String,
        @Body body: SmsQueueAckRequest
    )

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): TokenResponse

    @POST("api/v1/auth/logout")
    suspend fun logout(@Body body: RefreshRequest)

    @GET("api/v1/auth/me")
    suspend fun me(): UserSummary

    @DELETE("api/v1/auth/me")
    suspend fun deleteMyAccount()

    @POST("api/v1/devices/register")
    suspend fun registerDevice(@Body body: DeviceRegisterRequest): DeviceResponse

    @POST("api/v1/devices/{deviceId}/diagnostics")
    suspend fun updateDiagnostics(
        @Path("deviceId") deviceId: String,
        @Body body: DeviceDiagnosticsRequest
    ): DeviceResponse

    @POST("api/v1/devices/{deviceId}/revoke")
    suspend fun revokeDevice(
        @Path("deviceId") deviceId: String,
        @Body body: DeviceRevokeRequest
    ): DeviceResponse

    @GET("api/v1/shifts/active")
    suspend fun getActiveShift(): ShiftResponse?

    @POST("api/v1/shifts/start")
    suspend fun startShift(@Body body: ShiftStartRequest): ShiftResponse

    @POST("api/v1/shifts/end")
    suspend fun endShift(@Body body: ShiftEndRequest): ShiftResponse

    @GET("api/v1/shifts")
    suspend fun listShifts(@Query("user_id") userId: String? = null): List<ShiftResponse>

    @POST("api/v1/locations/batch")
    suspend fun uploadLocations(@Body body: LocationBatchRequest): List<LocationPingResponse>

    @GET("api/v1/locations/live")
    suspend fun getLiveEmployees(): List<LiveEmployeeSnapshot>

    @GET("api/v1/locations/history/{userId}")
    suspend fun getLocationHistory(
        @Path("userId") userId: String,
        @Query("days") days: Int? = null
    ): List<LocationPingResponse>

    @GET("api/v1/geofences")
    suspend fun listGeofences(): List<GeofenceResponse>

    @POST("api/v1/geofences")
    suspend fun createGeofence(@Body body: GeofenceCreateRequest): GeofenceResponse

    @DELETE("api/v1/geofences/{geofenceId}")
    suspend fun deleteGeofence(@Path("geofenceId") geofenceId: String)

    @GET("api/v1/alerts")
    suspend fun listAlerts(@Query("status") status: String? = null): List<AlertResponse>

    @POST("api/v1/alerts/{alertId}/acknowledge")
    suspend fun acknowledgeAlert(@Path("alertId") alertId: String): AlertResponse

    @POST("api/v1/alerts/{alertId}/resolve")
    suspend fun resolveAlert(@Path("alertId") alertId: String): AlertResponse

    @DELETE("api/v1/alerts/{alertId}")
    suspend fun deleteAlert(@Path("alertId") alertId: String)

    @DELETE("api/v1/alerts")
    suspend fun clearAllAlerts()

    @GET("api/v1/admin/dashboard")
    suspend fun getDashboard(): DashboardStatsResponse

    @POST("api/v1/admin/invitations")
    suspend fun createInvitation(@Body body: CreateInvitationRequest): InvitationResponse

    @GET("api/v1/admin/employees")
    suspend fun listEmployees(): List<UserSummary>

    @GET("api/v1/admin/pending-employees")
    suspend fun listPendingEmployees(): List<UserSummary>

    @GET("api/v1/admin/revoked-employees")
    suspend fun listRevokedEmployees(): List<UserSummary>

    @POST("api/v1/admin/employees/{userId}/approve")
    suspend fun approveEmployee(@Path("userId") userId: String): UserSummary

    @POST("api/v1/admin/employees/{userId}/reject")
    suspend fun rejectEmployee(@Path("userId") userId: String)

    @POST("api/v1/admin/employees/{userId}/end-shift")
    suspend fun forceEndEmployeeShift(@Path("userId") userId: String): ForceEndShiftResponse

    @PATCH("api/v1/admin/employees/{userId}")
    suspend fun updateEmployee(
        @Path("userId") userId: String,
        @Body body: EmployeeUpdateRequest
    ): UserSummary

    @DELETE("api/v1/admin/employees/{userId}")
    suspend fun revokeEmployee(@Path("userId") userId: String)

    @GET("api/v1/admin/audit-logs")
    suspend fun listAuditLogs(): List<AuditLogResponse>

    @GET("api/v1/admin/integrity-events")
    suspend fun listIntegrityEvents(): List<IntegrityEventResponse>

    companion object {
        private val refreshLock = Any()

        fun create(tokenStore: TokenStore): WorkforceApi {
            val baseUrl = tokenStore.baseUrl.trimEnd('/') + "/"
            val gson = Gson()
            val plainClient = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()

            val okHttp = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val original = chain.request()
                    val path = original.url.encodedPath
                    val isPublicAuth = path.endsWith("/auth/login") ||
                        path.endsWith("/auth/register-invite") ||
                        path.endsWith("/auth/google") ||
                        path.endsWith("/auth/email-otp/request") ||
                        path.endsWith("/auth/email-otp/verify") ||
                        path.endsWith("/auth/forgot-password/request") ||
                        path.endsWith("/auth/forgot-password/verify") ||
                        path.endsWith("/auth/phone-otp/request") ||
                        path.endsWith("/auth/phone-otp/verify") ||
                        path.endsWith("/auth/pending-status") ||
                        path.endsWith("/auth/refresh")
                    val token = tokenStore.accessToken
                    val builder = original.newBuilder()
                    if (!isPublicAuth && !token.isNullOrBlank()) {
                        builder.header("Authorization", "Bearer $token")
                    }
                    chain.proceed(builder.build())
                }
                .authenticator { _, response ->
                    val path = response.request.url.encodedPath
                    if (path.endsWith("/auth/login") ||
                        path.endsWith("/auth/register-invite") ||
                        path.endsWith("/auth/google") ||
                        path.endsWith("/auth/email-otp/request") ||
                        path.endsWith("/auth/email-otp/verify") ||
                        path.endsWith("/auth/forgot-password/request") ||
                        path.endsWith("/auth/forgot-password/verify") ||
                        path.endsWith("/auth/phone-otp/request") ||
                        path.endsWith("/auth/phone-otp/verify") ||
                        path.endsWith("/auth/pending-status") ||
                        path.endsWith("/auth/refresh")
                    ) {
                        return@authenticator null
                    }
                    // Prevent infinite retry loops
                    if (response.request.header("X-Token-Refreshed") == "true") {
                        return@authenticator null
                    }
                    synchronized(refreshLock) {
                        val currentToken = tokenStore.accessToken
                        val reqAuth = response.request.header("Authorization")
                        if (!currentToken.isNullOrBlank() && reqAuth != "Bearer $currentToken") {
                            return@authenticator response.request.newBuilder()
                                .header("Authorization", "Bearer $currentToken")
                                .header("X-Token-Refreshed", "true")
                                .build()
                        }

                        val rawRefresh = tokenStore.refreshToken ?: return@authenticator null
                        val bodyJson = gson.toJson(RefreshRequest(rawRefresh))
                        val refreshReq = Request.Builder()
                            .url("${baseUrl}api/v1/auth/refresh")
                            .post(bodyJson.toRequestBody("application/json".toMediaType()))
                            .build()

                        runCatching {
                            plainClient.newCall(refreshReq).execute().use { res ->
                                if (!res.isSuccessful) {
                                    // Only log out on explicit auth rejection; keep session during temporary 502/503 restarts.
                                    if (res.code == 401 || res.code == 403) {
                                        tokenStore.clearSession()
                                    }
                                    return@authenticator null
                                }
                                val bodyStr = res.body?.string() ?: return@authenticator null
                                val tokens = gson.fromJson(bodyStr, TokenResponse::class.java)
                                tokenStore.saveSession(tokens)
                                return@authenticator response.request.newBuilder()
                                    .header("Authorization", "Bearer ${tokens.accessToken}")
                                    .header("X-Token-Refreshed", "true")
                                    .build()
                            }
                        }.getOrNull()
                    }
                }
                .build()

            return Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(okHttp)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(WorkforceApi::class.java)
        }
    }
}
