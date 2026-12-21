package com.workforceguardian.core.network

import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

interface WorkforceApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): TokenResponse

    @POST("api/v1/auth/register-invite")
    suspend fun registerWithInvite(@Body body: RegisterInviteRequest): TokenResponse

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): TokenResponse

    @POST("api/v1/auth/logout")
    suspend fun logout(@Body body: RefreshRequest)

    @GET("api/v1/auth/me")
    suspend fun me(): UserSummary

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
        @Query("days") days: Int = 7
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

    @GET("api/v1/admin/dashboard")
    suspend fun getDashboard(): DashboardStatsResponse

    @POST("api/v1/admin/invitations")
    suspend fun createInvitation(@Body body: CreateInvitationRequest): InvitationResponse

    @GET("api/v1/admin/audit-logs")
    suspend fun listAuditLogs(): List<AuditLogResponse>

    companion object {
        fun create(tokenStore: TokenStore): WorkforceApi {
            val baseUrl = tokenStore.baseUrl.trimEnd('/') + "/"
            val okHttp = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val original = chain.request()
                    val path = original.url.encodedPath
                    val isPublicAuth = path.endsWith("/auth/login") ||
                        path.endsWith("/auth/register-invite") ||
                        path.endsWith("/auth/refresh")
                    val token = tokenStore.accessToken
                    val builder = original.newBuilder()
                    if (!isPublicAuth && !token.isNullOrBlank()) {
                        builder.header("Authorization", "Bearer $token")
                    }
                    chain.proceed(builder.build())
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
