package com.workforceguardian.employee

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.workforceguardian.core.diagnostics.DeviceDiagnosticsHelper
import com.workforceguardian.core.network.DeviceRegisterRequest
import com.workforceguardian.core.network.GoogleAuthRequest
import com.workforceguardian.core.network.LocationPingResponse
import com.workforceguardian.core.network.LoginRequest
import com.workforceguardian.core.network.RegisterInviteRequest
import com.workforceguardian.core.network.ShiftEndRequest
import com.workforceguardian.core.network.ShiftStartRequest
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import com.workforceguardian.core.ui.StatusLiveGreen
import com.workforceguardian.core.ui.StatusRiskRed
import com.workforceguardian.core.ui.DeveloperCreditFooter
import com.workforceguardian.core.ui.WorkforceGuardianTheme
import com.workforceguardian.core.ui.WorkforceSplashScreen
import com.workforceguardian.employee.tracking.LocationTrackingService
import kotlinx.coroutines.launch
import org.json.JSONObject
import retrofit2.HttpException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tokenStore = TokenStore(this)
        setContent {
            WorkforceGuardianTheme {
                EmployeeAppRoot(tokenStore = tokenStore)
            }
        }
    }
}

@Composable
private fun EmployeeAppRoot(tokenStore: TokenStore) {
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2_200L)
        showSplash = false
    }
    if (showSplash) {
        WorkforceSplashScreen(appSubtitle = "Employee App")
        return
    }
    var loggedIn by remember { mutableStateOf(tokenStore.isLoggedIn) }
    if (!loggedIn) {
        AuthScreen(tokenStore = tokenStore, onAuthenticated = { loggedIn = true })
    } else {
        EmployeeMainScreen(
            tokenStore = tokenStore,
            onLogout = {
                tokenStore.clearSession()
                loggedIn = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthScreen(tokenStore: TokenStore, onAuthenticated: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isRegisterMode by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(tokenStore.baseUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var inviteToken by remember { mutableStateOf("") }
    var consentChecked by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("KarmDrishti — Employee") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                if (isRegisterMode) "Activate Invitation" else "Employee Sign In",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (isRegisterMode) {
                OutlinedTextField(
                    value = inviteToken,
                    onValueChange = { inviteToken = it },
                    label = { Text("Admin Invitation Token") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            } else {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Work Email") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            if (isRegisterMode) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentChecked, onCheckedChange = { consentChecked = it })
                    Text(
                        "I understand location is tracked ONLY during my active authorized shift with a visible notification. History is auto-deleted after 30 days.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            statusMessage?.let {
                Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        runCatching {
                            val api = WorkforceApi.create(tokenStore)
                            val diag = DeviceDiagnosticsHelper.collect(context)
                            val fp = tokenStore.getOrCreateDeviceFingerprint()
                            val rawInvite = inviteToken.trim()
                            val cleanToken = if (rawInvite.contains("/join/")) {
                                rawInvite.substringAfter("/join/").substringBefore("?").substringBefore("/").trim()
                            } else {
                                rawInvite
                            }
                            val tokens = if (isRegisterMode) {
                                api.registerWithInvite(
                                    RegisterInviteRequest(
                                        inviteToken = cleanToken,
                                        password = password,
                                        consentAccepted = consentChecked,
                                        deviceFingerprint = fp,
                                        manufacturer = diag.manufacturer,
                                        model = diag.model,
                                        androidVersion = diag.androidVersion,
                                        sdkInt = diag.sdkInt
                                    )
                                )
                            } else {
                                api.login(LoginRequest(email.trim(), password, fp))
                            }
                            tokenStore.saveSession(tokens)
                            tokenStore.consentAccepted = tokens.user.consentAcceptedAt != null || consentChecked
                            if (tokenStore.deviceId.isNullOrBlank()) {
                                val dev = api.registerDevice(
                                    DeviceRegisterRequest(
                                        deviceFingerprint = fp,
                                        deviceName = "${diag.manufacturer} ${diag.model}",
                                        manufacturer = diag.manufacturer,
                                        model = diag.model,
                                        androidVersion = diag.androidVersion,
                                        sdkInt = diag.sdkInt,
                                        isRootedReported = diag.isRootedIndicator
                                    )
                                )
                                tokenStore.deviceId = dev.id
                            }
                        }.onSuccess {
                            onAuthenticated()
                        }.onFailure { err ->
                            statusMessage = if (err is HttpException) {
                                val body = runCatching { err.response()?.errorBody()?.string() }.getOrNull()
                                val detail = runCatching { JSONObject(body ?: "").optString("detail") }.getOrNull()
                                if (!detail.isNullOrBlank()) detail else "HTTP ${err.code()}: ${err.message()}"
                            } else {
                                err.message ?: "Authentication failed"
                            }
                        }
                    }
                }
            ) {
                Text(if (isRegisterMode) "Accept Consent & Register" else "Sign In")
            }
            TextButton(onClick = { isRegisterMode = !isRegisterMode; statusMessage = null }) {
                Text(if (isRegisterMode) "Already registered? Sign in" else "Have an admin invite token? Register")
            }
            if (!isRegisterMode) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentChecked, onCheckedChange = { consentChecked = it })
                    Text(
                        "I consent to shift-based location tracking with a visible notification (for new Google Sign-In accounts).",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            statusMessage = null
                            runCatching {
                                val cm = CredentialManager.create(context)
                                val googleIdOption = GetGoogleIdOption.Builder()
                                    .setServerClientId("920409993184-jlq10uqk12svtablgo827ugiutdefq60.apps.googleusercontent.com")
                                    .setFilterByAuthorizedAccounts(false)
                                    .setAutoSelectEnabled(false)
                                    .build()
                                val request = GetCredentialRequest.Builder()
                                    .addCredentialOption(googleIdOption)
                                    .build()
                                val result = cm.getCredential(context, request)
                                val googleCred = GoogleIdTokenCredential.createFrom(result.credential.data)
                                val api = WorkforceApi.create(tokenStore)
                                val diag = DeviceDiagnosticsHelper.collect(context)
                                val fp = tokenStore.getOrCreateDeviceFingerprint()
                                val tokens = api.googleSignIn(
                                    GoogleAuthRequest(
                                        idToken = googleCred.idToken,
                                        consentAccepted = consentChecked,
                                        deviceFingerprint = fp,
                                        manufacturer = diag.manufacturer,
                                        model = diag.model,
                                        androidVersion = diag.androidVersion,
                                        sdkInt = diag.sdkInt
                                    )
                                )
                                tokenStore.saveSession(tokens)
                                tokenStore.consentAccepted = tokens.user.consentAcceptedAt != null || consentChecked
                            }.onSuccess {
                                onAuthenticated()
                            }.onFailure { err ->
                                statusMessage = if (err is HttpException) {
                                    val body = runCatching { err.response()?.errorBody()?.string() }.getOrNull()
                                    val detail = runCatching { JSONObject(body ?: "").optString("detail") }.getOrNull()
                                    if (!detail.isNullOrBlank()) detail else "HTTP ${err.code()}: ${err.message()}"
                                } else {
                                    err.message ?: "Google Sign-In failed"
                                }
                            }
                        }
                    }
                ) {
                    Text("Continue with Google (Verified Gmail)")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EmployeeMainScreen(tokenStore: TokenStore, onLogout: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trackingState by LocationTrackingService.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var activeShiftId by remember { mutableStateOf(tokenStore.activeShiftId) }
    var history by remember { mutableStateOf<List<LocationPingResponse>>(emptyList()) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var diagState by remember { mutableStateOf(DeviceDiagnosticsHelper.collect(context)) }
    var showRequirementsPopup by remember { mutableStateOf(false) }
    var devModeBlocked by remember { mutableStateOf(diagState.developerOptionsEnabled) }
    var mockPopupMessage by remember { mutableStateOf<String?>(null) }
    var revokedPopup by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val fresh = DeviceDiagnosticsHelper.collect(context)
                diagState = fresh
                devModeBlocked = fresh.developerOptionsEnabled
                val ok = fresh.fineLocationGranted &&
                    fresh.backgroundLocationGranted &&
                    fresh.gpsEnabled &&
                    fresh.batteryOptimizationIgnored &&
                    !fresh.developerOptionsEnabled
                if (!activeShiftId.isNullOrBlank()) {
                    if (!ok && !fresh.developerOptionsEnabled) {
                        showRequirementsPopup = true
                    } else if (ok) {
                        showRequirementsPopup = false
                        if (!trackingState.isTracking) {
                            LocationTrackingService.start(context)
                        }
                    }
                } else if (ok) {
                    showRequirementsPopup = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val allShiftRequirementsMet = diagState.fineLocationGranted &&
        diagState.backgroundLocationGranted &&
        diagState.gpsEnabled &&
        diagState.batteryOptimizationIgnored &&
        !diagState.developerOptionsEnabled

    val gpsResolutionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && !activeShiftId.isNullOrBlank() && !trackingState.isTracking) {
            LocationTrackingService.start(context)
        }
    }

    fun promptEnableGps() {
        val req = LocationSettingsRequest.Builder()
            .addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L).build())
            .setAlwaysShow(true)
            .build()
        LocationServices.getSettingsClient(context)
            .checkLocationSettings(req)
            .addOnFailureListener { ex ->
                if (ex is ResolvableApiException) {
                    runCatching {
                        gpsResolutionLauncher.launch(IntentSenderRequest.Builder(ex.resolution).build())
                    }.onFailure {
                        DeviceDiagnosticsHelper.openLocationSettings(context)
                    }
                } else {
                    DeviceDiagnosticsHelper.openLocationSettings(context)
                }
            }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            DeviceDiagnosticsHelper.collect(context).fineLocationGranted
        if (fineGranted) {
            promptEnableGps()
            if (!activeShiftId.isNullOrBlank() && !trackingState.isTracking) {
                LocationTrackingService.start(context)
            }
        }
    }

    // Automatically request location + notification permissions (and GPS toggle) on first open
    LaunchedEffect(Unit) {
        val diag = DeviceDiagnosticsHelper.collect(context)
        if (!diag.fineLocationGranted) {
            val perms = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        } else if (!diag.gpsEnabled) {
            promptEnableGps()
        }
    }

    LaunchedEffect(trackingState.isRevoked) {
        if (trackingState.isRevoked) {
            activeShiftId = null
            revokedPopup = true
        }
    }

    LaunchedEffect(trackingState.lastError) {
        val msg = trackingState.lastError ?: return@LaunchedEffect
        if (msg.contains("Developer Options", ignoreCase = true)) {
            devModeBlocked = true
        } else if (msg.contains("REQUIRED_SETUP_MISSING", ignoreCase = true)) {
            diagState = DeviceDiagnosticsHelper.collect(context)
            showRequirementsPopup = true
        } else if (msg.contains("Mock location", ignoreCase = true)) {
            mockPopupMessage = msg
        }
    }

    // Live-refresh diagnostics every 1.5s so downgraded permissions trigger popup IMMEDIATELY
    LaunchedEffect(Unit) {
        while (true) {
            val fresh = DeviceDiagnosticsHelper.collect(context)
            diagState = fresh
            devModeBlocked = fresh.developerOptionsEnabled
            val ok = fresh.fineLocationGranted &&
                fresh.backgroundLocationGranted &&
                fresh.gpsEnabled &&
                fresh.batteryOptimizationIgnored &&
                !fresh.developerOptionsEnabled
            if (!activeShiftId.isNullOrBlank()) {
                if (!ok && !fresh.developerOptionsEnabled) {
                    showRequirementsPopup = true
                } else if (ok) {
                    showRequirementsPopup = false
                    if (!trackingState.isTracking) {
                        LocationTrackingService.start(context)
                    }
                }
            } else if (ok) {
                showRequirementsPopup = false
            }
            kotlinx.coroutines.delay(1_500L)
        }
    }

    LaunchedEffect(tab) {
        val api = WorkforceApi.create(tokenStore)
        runCatching { api.getActiveShift() }.onSuccess { shift ->
            activeShiftId = shift?.id
            tokenStore.activeShiftId = shift?.id
            if (shift != null && !trackingState.isTracking) {
                val diag = DeviceDiagnosticsHelper.collect(context)
                diagState = diag
                if (diag.developerOptionsEnabled) {
                    statusBanner = "Developer Options is enabled. Turn it off in Settings to resume tracking."
                } else if (diag.fineLocationGranted && diag.backgroundLocationGranted && diag.gpsEnabled && diag.batteryOptimizationIgnored) {
                    LocationTrackingService.start(context)
                } else {
                    showRequirementsPopup = true
                }
            }
        }.onFailure { err ->
            if (err is HttpException && err.code() == 403) {
                val body = runCatching { err.response()?.errorBody()?.string() }.getOrDefault("")
                if (body?.contains("revoked", ignoreCase = true) == true) {
                    LocationTrackingService.stop(context)
                    statusBanner = "You are revoked"
                }
            }
        }
        if (tab == 2) {
            tokenStore.userId?.let { uid ->
                runCatching { api.getLocationHistory(uid) }
                    .onSuccess { history = it }
            }
        }
    }

    val showOverlay = devModeBlocked || revokedPopup || mockPopupMessage != null || showRequirementsPopup
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = if (showOverlay) Modifier.fillMaxSize().blur(12.dp) else Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("KarmDrishti") },
                actions = {
                    TextButton(onClick = {
                        LocationTrackingService.stop(context)
                        onLogout()
                    }) { Text("Sign Out") }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                    label = { Text("Shift") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.BatteryChargingFull, contentDescription = null) },
                    label = { Text("Diagnostics") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.History, contentDescription = null) },
                    label = { Text("History") }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
                    label = { Text("Privacy") }
                )
            }
        }
    ) { padding ->
        when (tab) {
            0 -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Hello, ${tokenStore.userName ?: "Employee"}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (trackingState.isTracking) StatusLiveGreen.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (trackingState.isTracking) "Status: TRACKING ACTIVE" else "Status: Tracking Off Shift",
                            fontWeight = FontWeight.Bold,
                            color = if (trackingState.isTracking) StatusLiveGreen else MaterialTheme.colorScheme.onSurface
                        )
                        Text("Requested interval: 5 seconds (actual delivery depends on GPS & OS battery policy)")
                        Text("Provider: ${trackingState.providerMode}")
                        trackingState.lastLatitude?.let { lat ->
                            Text("Latest fix: ${"%.5f".format(lat)}, ${"%.5f".format(trackingState.lastLongitude ?: 0.0)}")
                        }
                        trackingState.lastAccuracyMeters?.let { acc ->
                            Text("Reported accuracy: ±${acc.toInt()} m")
                        }
                        Text("Last sync: ${trackingState.lastSyncTime ?: tokenStore.lastSyncIso ?: "Not yet synced"}")
                        trackingState.lastError?.let {
                            Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                statusBanner?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }

                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = activeShiftId == null,
                    onClick = {
                        val diagCheck = DeviceDiagnosticsHelper.collect(context)
                        diagState = diagCheck
                        if (diagCheck.developerOptionsEnabled) {
                            devModeBlocked = true
                            statusBanner = "Developer Options is enabled. Disable Developer Options in Settings before starting your shift."
                            return@Button
                        }
                        if (!diagCheck.fineLocationGranted ||
                            !diagCheck.backgroundLocationGranted ||
                            !diagCheck.gpsEnabled ||
                            !diagCheck.batteryOptimizationIgnored
                        ) {
                            showRequirementsPopup = true
                            return@Button
                        }

                        scope.launch {
                            runCatching {
                                val api = WorkforceApi.create(tokenStore)
                                api.startShift(ShiftStartRequest(deviceId = tokenStore.deviceId))
                            }.onSuccess { shift ->
                                activeShiftId = shift.id
                                tokenStore.activeShiftId = shift.id
                                statusBanner = null
                                LocationTrackingService.start(context)
                            }.onFailure { err ->
                                statusBanner = "Could not start shift: ${err.message}"
                            }
                        }
                    }
                ) {
                    Text(if (allShiftRequirementsMet) "Start Shift & Enable Tracking" else "Complete Setup to Start Shift")
                }

                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = activeShiftId != null,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                    onClick = {
                        scope.launch {
                            runCatching {
                                val api = WorkforceApi.create(tokenStore)
                                api.endShift(ShiftEndRequest())
                            }.onSuccess {
                                activeShiftId = null
                                tokenStore.activeShiftId = null
                                statusBanner = null
                                LocationTrackingService.stop(context)
                            }.onFailure { err ->
                                statusBanner = "Could not end shift: ${err.message}"
                            }
                        }
                    }
                ) {
                    Text("End Shift & Stop Tracking")
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    DeveloperCreditFooter()
                }
            }

            1 -> {
                val diag = diagState
                val guidance = remember(diag.manufacturer) { DeviceDiagnosticsHelper.getOemGuidance(diag.manufacturer) }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Device Diagnostics", style = MaterialTheme.typography.titleLarge)
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Device: ${diag.manufacturer} ${diag.model} (Android ${diag.androidVersion})")
                            Text("GPS / Location Services: ${if (diag.gpsEnabled) "Enabled" else "DISABLED"}")
                            Text("Fine Location Permission: ${if (diag.fineLocationGranted) "Granted" else "MISSING"}")
                            Text("Background Permission: ${if (diag.backgroundLocationGranted) "Granted" else "MISSING"}")
                            Text("Battery Optimization Ignored: ${if (diag.batteryOptimizationIgnored) "Yes" else "No (may delay updates)"}")
                            Text(
                                "Developer Options: ${if (diag.developerOptionsEnabled) "ON (must be turned OFF)" else "OFF (OK)"}",
                                color = if (diag.developerOptionsEnabled) StatusRiskRed else StatusLiveGreen
                            )
                            Text("Battery: ${diag.batteryPercent ?: "N/A"}% ${if (diag.isCharging == true) "(Charging)" else ""}")
                            Text("Network: ${diag.networkType}")
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(guidance.brandFamily, fontWeight = FontWeight.Bold)
                            Text(guidance.summary, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(4.dp))
                            guidance.steps.forEachIndexed { idx, step ->
                                Text("${idx + 1}. $step", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = { DeviceDiagnosticsHelper.openLocationSettings(context) }
                        ) { Text("GPS Settings") }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = { DeviceDiagnosticsHelper.requestIgnoreBatteryOptimization(context) }
                        ) { Text("Battery") }
                    }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { DeviceDiagnosticsHelper.openAppSettings(context) }
                    ) { Text("Open App Info Settings") }
                }
            }

            2 -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text("Location History", style = MaterialTheme.typography.titleLarge)
                }
                if (history.isEmpty()) {
                    item { Text("No recorded pings yet. Location pings are stored only during active shifts.") }
                } else {
                    items(history.reversed().take(50)) { ping ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("${"%.5f".format(ping.latitude)}, ${"%.5f".format(ping.longitude)}  (±${ping.accuracyMeters.toInt()}m)")
                                Text(
                                    "${ping.recordedAt} • ${ping.provider} • Battery ${ping.batteryPercent ?: "?"}%",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            3 -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Privacy & Transparency", style = MaterialTheme.typography.titleLarge)
                Text("• Tracking operates ONLY during an authorized active work shift that you explicitly start.")
                Text("• A persistent visible notification remains shown while location tracking is active.")
                Text("• KarmDrishti never collects camera, microphone, contacts, SMS, call logs, or personal files.")
                Text("• All location history is retained until deleted by your organization administrator.")
                Text("• Integrity warnings (mock location, root indicators, teleportation) are treated as security signals, not absolute proof.")
                Spacer(Modifier.height(8.dp))
                Text("Support", style = MaterialTheme.typography.titleMedium)
                Text("Contact your organization administrator for shift adjustments, device replacement, or account issues.")
            }
        }
    }
    if (showOverlay) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    when {
                        revokedPopup -> {
                            Text("Account Revoked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = StatusRiskRed)
                            Text("You are revoked. Your session has been terminated by your administrator.")
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                                onClick = {
                                    revokedPopup = false
                                    tokenStore.clearSession()
                                    onLogout()
                                }
                            ) { Text("OK") }
                        }
                        devModeBlocked -> {
                            Text("Developer Options Detected", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = StatusRiskRed)
                            Text("Developer Options is currently turned ON on this device. Please turn off Developer Options in Settings to use KarmDrishti tracking.")
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                                onClick = { DeviceDiagnosticsHelper.openDeveloperOptionsSettings(context) }
                            ) { Text("Open Developer Settings") }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    devModeBlocked = DeviceDiagnosticsHelper.collect(context).developerOptionsEnabled
                                }
                            ) { Text("I Turned It Off — Recheck") }
                        }
                        mockPopupMessage != null -> {
                            Text("Mock Location Rejected", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = StatusRiskRed)
                            Text(mockPopupMessage ?: "Mock location detected and rejected.")
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                                onClick = { mockPopupMessage = null }
                            ) { Text("Dismiss") }
                        }
                        showRequirementsPopup -> {
                            val guidance = remember(diagState.manufacturer) {
                                DeviceDiagnosticsHelper.getOemGuidance(diagState.manufacturer)
                            }
                            Text(
                                "Required Setup Before Shift",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = StatusRiskRed
                            )
                            Text(
                                "Complete every item below on your ${diagState.manufacturer} device before starting tracking:",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "${if (diagState.fineLocationGranted) "✓" else "✗"} Precise Location Permission",
                                    color = if (diagState.fineLocationGranted) StatusLiveGreen else StatusRiskRed,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!diagState.fineLocationGranted) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            val perms = mutableListOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                perms.add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                            permLauncher.launch(perms.toTypedArray())
                                        }
                                    ) { Text("Grant Location Permission") }
                                }

                                Text(
                                    "${if (diagState.backgroundLocationGranted) "✓" else "✗"} Location: Allow All The Time",
                                    color = if (diagState.backgroundLocationGranted) StatusLiveGreen else StatusRiskRed,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!diagState.backgroundLocationGranted) {
                                    Text(
                                        "In App Info → Permissions → Location → select 'Allow all the time' and keep 'Use precise location' ON.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { DeviceDiagnosticsHelper.openAppSettings(context) }
                                    ) { Text("Open App Permissions") }
                                }

                                Text(
                                    "${if (diagState.gpsEnabled) "✓" else "✗"} GPS / Device Location ON",
                                    color = if (diagState.gpsEnabled) StatusLiveGreen else StatusRiskRed,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!diagState.gpsEnabled) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { promptEnableGps() }
                                    ) { Text("Turn On GPS") }
                                }

                                Text(
                                    "${if (diagState.batteryOptimizationIgnored) "✓" else "✗"} Battery Optimization Disabled",
                                    color = if (diagState.batteryOptimizationIgnored) StatusLiveGreen else StatusRiskRed,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!diagState.batteryOptimizationIgnored) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { DeviceDiagnosticsHelper.requestIgnoreBatteryOptimization(context) }
                                    ) { Text("Disable Battery Optimization") }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${guidance.brandFamily} tips:",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                guidance.steps.forEachIndexed { idx, step ->
                                    Text("${idx + 1}. $step", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val fresh = DeviceDiagnosticsHelper.collect(context)
                                    diagState = fresh
                                    devModeBlocked = fresh.developerOptionsEnabled
                                    if (fresh.fineLocationGranted &&
                                        fresh.backgroundLocationGranted &&
                                        fresh.gpsEnabled &&
                                        fresh.batteryOptimizationIgnored &&
                                        !fresh.developerOptionsEnabled
                                    ) {
                                        showRequirementsPopup = false
                                    }
                                }
                            ) { Text("Recheck Status") }
                            if (activeShiftId.isNullOrBlank()) {
                                TextButton(onClick = { showRequirementsPopup = false }) {
                                    Text("Close")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
