package com.workforceguardian.admin

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.workforceguardian.admin.map.WorkforceMapLibreView
import com.workforceguardian.admin.sms.SmsRelayService
import com.workforceguardian.admin.widget.AdminDashboardWidget
import com.workforceguardian.core.location.DailyVisitSummary
import com.workforceguardian.core.location.HistorySummarizer
import com.workforceguardian.core.network.AlertResponse
import com.workforceguardian.core.network.AuditLogResponse
import com.workforceguardian.core.network.ChangePasswordRequest
import com.workforceguardian.core.network.CreateInvitationRequest
import com.workforceguardian.core.network.DashboardStatsResponse
import com.workforceguardian.core.network.DeviceRevokeRequest
import com.workforceguardian.core.network.EmployeeUpdateRequest
import com.workforceguardian.core.network.ForgotPasswordRequest
import com.workforceguardian.core.network.ForgotPasswordVerifyRequest
import com.workforceguardian.core.network.GeofenceCreateRequest
import com.workforceguardian.core.network.GeofenceResponse
import com.workforceguardian.core.network.IntegrityEventResponse
import com.workforceguardian.core.network.InvitationResponse
import com.workforceguardian.core.network.LiveEmployeeSnapshot
import com.workforceguardian.core.network.LocationPingResponse
import com.workforceguardian.core.network.LoginRequest
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import com.workforceguardian.core.network.friendlyApiError
import com.workforceguardian.core.ui.StatusLiveGreen
import com.workforceguardian.core.ui.StatusRiskRed
import com.workforceguardian.core.ui.StatusStaleAmber
import com.workforceguardian.core.ui.DeveloperCreditFooter
import com.workforceguardian.core.ui.WorkforceGuardianTheme
import com.workforceguardian.core.ui.WorkforceSplashScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tokenStore = TokenStore(this)
        setContent {
            WorkforceGuardianTheme {
                AdminAppRoot(activity = this, tokenStore = tokenStore)
            }
        }
    }
}

private fun promptBiometricUnlock(
    activity: FragmentActivity,
    onUnlocked: () -> Unit,
    onError: (String) -> Unit
) {
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG
    val canAuth = BiometricManager.from(activity).canAuthenticate(authenticators)
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
        onError("Fingerprint biometric is not enrolled on this device.")
        return
    }
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onUnlocked()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }
        }
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock KarmDrishti Admin")
        .setSubtitle("Verify your fingerprint to continue")
        .setNegativeButtonText("Cancel")
        .setAllowedAuthenticators(authenticators)
        .build()
    prompt.authenticate(info)
}

@Composable
private fun AdminAppRoot(activity: FragmentActivity, tokenStore: TokenStore) {
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(2_200L)
        showSplash = false
    }
    if (showSplash) {
        WorkforceSplashScreen(appSubtitle = "Admin App")
        return
    }
    var loggedIn by remember { mutableStateOf(tokenStore.isLoggedIn) }
    var unlocked by remember { mutableStateOf(false) }
    var bioError by remember { mutableStateOf<String?>(null) }

    if (!loggedIn) {
        AdminLoginScreen(tokenStore = tokenStore, onLogin = {
            loggedIn = true
            unlocked = true
        })
    } else if (!unlocked) {
        LaunchedEffect(Unit) {
            promptBiometricUnlock(
                activity = activity,
                onUnlocked = { unlocked = true; bioError = null },
                onError = { bioError = it }
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Fingerprint,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 16.dp).height(64.dp)
            )
            Text("Admin Locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                bioError ?: "Verify your fingerprint to access the Admin dashboard",
                color = if (bioError != null) StatusRiskRed else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = {
                bioError = null
                promptBiometricUnlock(
                    activity = activity,
                    onUnlocked = { unlocked = true; bioError = null },
                    onError = { bioError = it }
                )
            }) { Text("Unlock with Fingerprint") }
        }
    } else {
        AdminMainScreen(
            tokenStore = tokenStore,
            onLogout = {
                tokenStore.clearSession()
                loggedIn = false
                unlocked = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminLoginScreen(tokenStore: TokenStore, onLogin: () -> Unit) {
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(tokenStore.baseUrl) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isSigningIn by remember { mutableStateOf(false) }
    var showForgotDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current

    Scaffold(topBar = { TopAppBar(title = { Text("KarmDrishti — Admin") }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Administrator Sign In", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Admin Email") },
                enabled = !isSigningIn,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                enabled = !isSigningIn,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            error?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }
            Button(
                modifier = Modifier.fillMaxWidth().height(50.dp),
                enabled = !isSigningIn && email.isNotBlank() && password.isNotEmpty(),
                onClick = {
                    if (isSigningIn) return@Button
                    scope.launch {
                        isSigningIn = true
                        error = null
                        runCatching {
                            val api = WorkforceApi.create(tokenStore)
                            val tokens = api.login(LoginRequest(email.trim(), password))
                            if (tokens.user.role != "admin") {
                                error("Access denied: administrator account required.")
                            }
                            tokenStore.saveSession(tokens)
                        }.onSuccess { onLogin() }
                            .onFailure { err ->
                                error = if (err is retrofit2.HttpException && (err.code() == 401 || err.code() == 422)) {
                                    "Invalid email or password."
                                } else {
                                    friendlyApiError(err, "Sign in failed. Please try again.")
                                }
                            }
                        isSigningIn = false
                    }
                }
            ) {
                if (isSigningIn) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = androidx.compose.ui.graphics.Color.White
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Signing in...")
                } else {
                    Text("Sign In")
                }
            }
            TextButton(
                modifier = Modifier.fillMaxWidth(),
                enabled = !isSigningIn,
                onClick = { showForgotDialog = true }
            ) { Text("Forgot password?") }
        }
    }

    if (showForgotDialog) {
        var resetEmail by remember { mutableStateOf(email) }
        var resetCode by remember { mutableStateOf("") }
        var newPass by remember { mutableStateOf("") }
        var codeSent by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var resetError by remember { mutableStateOf<String?>(null) }
        var resetInfo by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!busy) showForgotDialog = false },
            title = { Text("Reset Admin Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = resetEmail,
                        onValueChange = { resetEmail = it; resetError = null },
                        label = { Text("Admin Email") },
                        enabled = !busy && !codeSent,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (codeSent) {
                        OutlinedTextField(
                            value = resetCode,
                            onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) resetCode = it },
                            label = { Text("6-digit verification code") },
                            enabled = !busy,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newPass,
                            onValueChange = { newPass = it },
                            label = { Text("New Password (min 10 chars)") },
                            visualTransformation = PasswordVisualTransformation(),
                            enabled = !busy,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    resetInfo?.let { Text(it, color = StatusLiveGreen, style = MaterialTheme.typography.bodySmall) }
                    resetError?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && if (!codeSent) resetEmail.contains("@") else (resetCode.length == 6 && newPass.length >= 10),
                    onClick = {
                        busy = true
                        resetError = null
                        resetInfo = null
                        scope.launch {
                            val api = WorkforceApi.create(tokenStore)
                            if (!codeSent) {
                                runCatching { api.requestPasswordReset(ForgotPasswordRequest(resetEmail.trim())) }
                                    .onSuccess {
                                        codeSent = true
                                        resetInfo = "Verification code sent to ${resetEmail.trim()}."
                                    }
                                    .onFailure { err ->
                                        resetError = friendlyApiError(err, "Could not send reset code.")
                                    }
                            } else {
                                runCatching {
                                    api.verifyPasswordReset(
                                        ForgotPasswordVerifyRequest(
                                            email = resetEmail.trim(),
                                            otp = resetCode.trim(),
                                            newPassword = newPass
                                        )
                                    )
                                }.onSuccess {
                                    Toast.makeText(context, "Password reset! Sign in now.", Toast.LENGTH_SHORT).show()
                                    email = resetEmail.trim()
                                    password = ""
                                    showForgotDialog = false
                                }.onFailure { err ->
                                    resetError = friendlyApiError(err, "Password reset failed.")
                                }
                            }
                            busy = false
                        }
                    }
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                    } else {
                        Text(if (!codeSent) "Send Code" else "Reset Password")
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showForgotDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private const val ADMIN_ALERT_CHANNEL_ID = "karmdrishti_admin_alerts"
private const val ADMIN_ALERT_PREFS = "karmdrishti_admin_alert_prefs"
private const val KEY_SEEN_ALERT_IDS = "seen_alert_ids"
private const val KEY_ALERTS_INITIALIZED = "alerts_initialized"

private fun ensureAdminAlertChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            ADMIN_ALERT_CHANNEL_ID,
            "KarmDrishti Admin Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts for signal lost, GPS disabled, permission revoked, mock location, geofence, and low battery."
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }
}

private fun notifyNewOpenAlerts(context: Context, fetchedAlerts: List<AlertResponse>) {
    val prefs = context.getSharedPreferences(ADMIN_ALERT_PREFS, Context.MODE_PRIVATE)
    val openAlerts = fetchedAlerts.filter { it.status == "open" }
    val seen = prefs.getStringSet(KEY_SEEN_ALERT_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
    val initialized = prefs.getBoolean(KEY_ALERTS_INITIALIZED, false)

    if (!initialized) {
        // Seed existing open alerts once so first launch does not spam old alerts.
        seen.addAll(openAlerts.map { it.id })
        prefs.edit()
            .putStringSet(KEY_SEEN_ALERT_IDS, seen)
            .putBoolean(KEY_ALERTS_INITIALIZED, true)
            .apply()
        return
    }

    val newAlerts = openAlerts.filter { it.id !in seen }
    if (newAlerts.isEmpty()) return

    seen.addAll(newAlerts.map { it.id })
    // Keep set bounded to avoid unbounded SharedPreferences growth.
    val trimmed = if (seen.size > 300) seen.toList().takeLast(300).toSet() else seen
    prefs.edit().putStringSet(KEY_SEEN_ALERT_IDS, trimmed).apply()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }

    val tapIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pendingIntent = PendingIntent.getActivity(
        context,
        0,
        tapIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val nm = NotificationManagerCompat.from(context)
    newAlerts.take(5).forEach { alert ->
        val notif = NotificationCompat.Builder(context, ADMIN_ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(alert.title)
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setPriority(
                if (alert.severity == "critical") NotificationCompat.PRIORITY_MAX
                else NotificationCompat.PRIORITY_HIGH
            )
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        runCatching { nm.notify(alert.id.hashCode(), notif) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminMainScreen(tokenStore: TokenStore, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    val api = remember(tokenStore.baseUrl) { WorkforceApi.create(tokenStore) }

    var tab by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf<DashboardStatsResponse?>(null) }
    var employees by remember { mutableStateOf<List<LiveEmployeeSnapshot>>(emptyList()) }
    var geofences by remember { mutableStateOf<List<GeofenceResponse>>(emptyList()) }
    var alerts by remember { mutableStateOf<List<AlertResponse>>(emptyList()) }
    var pendingEmployees by remember { mutableStateOf<List<com.workforceguardian.core.network.UserSummary>>(emptyList()) }
    var revokedEmployees by remember { mutableStateOf<List<com.workforceguardian.core.network.UserSummary>>(emptyList()) }
    var confirmAction by remember { mutableStateOf<Pair<com.workforceguardian.core.network.UserSummary, Boolean>?>(null) }
    var confirmDeleteEmployee by remember { mutableStateOf<LiveEmployeeSnapshot?>(null) }
    var auditLogs by remember { mutableStateOf<List<AuditLogResponse>>(emptyList()) }
    var integrityEvents by remember { mutableStateOf<List<IntegrityEventResponse>>(emptyList()) }
    var showRiskDialog by remember { mutableStateOf(false) }
    var selectedEmployee by remember { mutableStateOf<LiveEmployeeSnapshot?>(null) }
    var selectedHistory by remember { mutableStateOf<List<LocationPingResponse>>(emptyList()) }
    var playbackIndex by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var filterStatus by remember { mutableStateOf("all") }
    var showInviteDialog by remember { mutableStateOf(false) }
    var pickGeofenceMode by remember { mutableStateOf(false) }
    var pickedGeofenceLatLon by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var showCreateGeofenceDialog by remember { mutableStateOf(false) }
    var editingEmployee by remember { mutableStateOf<LiveEmployeeSnapshot?>(null) }
    var editingEmployeePhone by remember { mutableStateOf("") }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var historyUserId by remember { mutableStateOf<String?>(null) }
    var history30d by remember { mutableStateOf<List<DailyVisitSummary>>(emptyList()) }
    var historyLoading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val smsPrefs = remember { context.getSharedPreferences(SmsRelayService.PREFS_NAME, Context.MODE_PRIVATE) }
    var smsRelayEnabled by remember { mutableStateOf(smsPrefs.getBoolean(SmsRelayService.KEY_ENABLED, true)) }
    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasSmsPermission = granted
        if (granted && smsRelayEnabled) {
            SmsRelayService.start(context)
        }
    }

    LaunchedEffect(Unit) {
        ensureAdminAlertChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
        }
    }

    LaunchedEffect(smsRelayEnabled, hasSmsPermission) {
        if (smsRelayEnabled && hasSmsPermission) {
            SmsRelayService.start(context)
        } else {
            SmsRelayService.stop(context)
        }
    }

    fun refreshAll() {
        if (isRefreshing) return
        scope.launch {
            isRefreshing = true
            try {
                coroutineScope {
                    val dJob = async {
                        runCatching { api.getDashboard() }
                            .onSuccess {
                                stats = it
                                loadError = null
                                AdminDashboardWidget.pushStats(context, it)
                            }
                            .onFailure { err ->
                                loadError = friendlyApiError(err, "Failed to load dashboard.")
                                if (!tokenStore.isLoggedIn) onLogout()
                            }
                    }
                    val eJob = async { runCatching { api.getLiveEmployees() }.onSuccess { employees = it } }
                    val gJob = async { runCatching { api.listGeofences() }.onSuccess { geofences = it } }
                    val aJob = async {
                        runCatching { api.listAlerts() }.onSuccess {
                            alerts = it
                            notifyNewOpenAlerts(context, it)
                        }
                    }
                    val pJob = async { runCatching { api.listPendingEmployees() }.onSuccess { pendingEmployees = it } }
                    val rJob = async { runCatching { api.listRevokedEmployees() }.onSuccess { revokedEmployees = it } }
                    val lJob = async { runCatching { api.listAuditLogs() }.onSuccess { auditLogs = it } }
                    val iJob = async { runCatching { api.listIntegrityEvents() }.onSuccess { integrityEvents = it } }
                    awaitAll(dJob, eJob, gJob, aJob, pJob, rJob, lJob, iJob)
                }
            } finally {
                isRefreshing = false
            }
        }
    }

    // Continuous 5-second live sync across ALL Admin tabs (Home, Live Map, Team, Alerts)
    LaunchedEffect(Unit) {
        while (true) {
            refreshAll()
            kotlinx.coroutines.delay(5_000L)
        }
    }
    LaunchedEffect(tab) {
        refreshAll()
    }

    Scaffold(
        topBar = {
            androidx.compose.foundation.layout.Column {
                TopAppBar(
                    colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color(0xFF0F172A)
                    ),
                    title = {
                        Text(
                            when (tab) {
                                0 -> "Home"
                                1 -> "Live Map"
                                2 -> "Team"
                                else -> "Alerts"
                            },
                            maxLines = 1,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF0F172A)
                        )
                    },
                    actions = {
                        IconButton(enabled = !isRefreshing, onClick = { refreshAll() }) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF0F766E)
                                )
                            } else {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Refresh",
                                    tint = Color(0xFF334155)
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = "More options",
                                    tint = Color(0xFF334155)
                                )
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                containerColor = Color.White
                            ) {
                                androidx.compose.material3.DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.Sms,
                                            contentDescription = null,
                                            tint = if (hasSmsPermission && smsRelayEnabled) Color(0xFF0F766E) else Color(0xFF64748B)
                                        )
                                    },
                                    text = {
                                        Text(
                                            when {
                                                !hasSmsPermission -> "Allow SMS Relay"
                                                smsRelayEnabled -> "SMS Relay: ON"
                                                else -> "SMS Relay: OFF"
                                            },
                                            color = Color(0xFF0F172A)
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        if (!hasSmsPermission) {
                                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                                        } else {
                                            smsRelayEnabled = !smsRelayEnabled
                                            smsPrefs.edit().putBoolean(SmsRelayService.KEY_ENABLED, smsRelayEnabled).apply()
                                            val count = smsPrefs.getInt(SmsRelayService.KEY_SENT_COUNT, 0)
                                            android.widget.Toast.makeText(
                                                context,
                                                if (smsRelayEnabled) "SIM SMS Relay ON (2.5s · $count sent)" else "SIM SMS Relay OFF",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.LockReset,
                                            contentDescription = null,
                                            tint = Color(0xFF334155)
                                        )
                                    },
                                    text = { Text("Change Password", color = Color(0xFF0F172A)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showChangePasswordDialog = true
                                    }
                                )
                                androidx.compose.material3.HorizontalDivider(color = Color(0xFFF1F5F9))
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Sign Out", color = Color(0xFF334155)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        SmsRelayService.stop(context)
                                        onLogout()
                                    }
                                )
                            }
                        }
                    }
                )
                androidx.compose.material3.HorizontalDivider(color = Color(0xFFE2E8F0))
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Dashboard, null) }, label = { Text("Home") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Map, null) }, label = { Text("Live Map") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.People, null) }, label = { Text("Team") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Notifications, null) }, label = { Text("Alerts") })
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Workforce Overview", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (isRefreshing && stats == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (pendingEmployees.isNotEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFFFFBEB)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, StatusStaleAmber)
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Pending Employee Approvals (${pendingEmployees.size})",
                                fontWeight = FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color(0xFF92400E)
                            )
                            pendingEmployees.forEach { req ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(req.fullName, fontWeight = FontWeight.SemiBold)
                                        Text(req.email, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF475569))
                                        req.phone?.takeIf { it.isNotBlank() }?.let {
                                            Text("Mobile: $it", style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF0F172A))
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { confirmAction = req to false }) {
                                            Text("Reject", color = StatusRiskRed)
                                        }
                                        Button(
                                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = StatusLiveGreen),
                                            onClick = { confirmAction = req to true }
                                        ) { Text("Accept") }
                                    }
                                }
                            }
                        }
                    }
                }
                stats?.let { s ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard("Total", s.totalEmployees.toString(), Modifier.weight(1f)) { tab = 2 }
                        StatCard("Active", s.activeEmployees.toString(), Modifier.weight(1f)) { tab = 2 }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard("Tracking Now", s.currentlyTracking.toString(), Modifier.weight(1f)) { tab = 2; filterStatus = "tracking" }
                        StatCard("Stale", s.staleTracking.toString(), Modifier.weight(1f)) { tab = 2; filterStatus = "stale" }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatCard("Open Alerts", s.openAlerts.toString(), Modifier.weight(1f)) { tab = 3 }
                        StatCard("Risk Events 24h", s.highRiskEvents24h.toString(), Modifier.weight(1f)) {
                            refreshAll()
                            showRiskDialog = true
                        }
                    }
                } ?: Text(loadError ?: "Loading dashboard metrics...", color = if (loadError != null) StatusRiskRed else MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    DeveloperCreditFooter()
                }
                Spacer(Modifier.height(4.dp))
                Text("Geofences (${geofences.size})", style = MaterialTheme.typography.titleMedium)
                geofences.forEach { f ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.SemiBold)
                                Text("Type: ${f.fenceType} • Radius: ${f.radiusMeters ?: "polygon"} m", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { api.deleteGeofence(f.id) }
                                        .onSuccess {
                                            geofences = geofences.filterNot { it.id == f.id }
                                            refreshAll()
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(context, "Delete failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                        }
                                }
                            }) { Text("Delete", color = StatusRiskRed) }
                        }
                    }
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        pickedGeofenceLatLon = 22.8023 to 88.7900
                        showCreateGeofenceDialog = true
                    }
                ) { Text("Add Geofence (Paste Google Maps Coords)") }

                Spacer(Modifier.height(8.dp))
                Text("30-Day Location History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (employees.isEmpty()) {
                    Text("No active employees yet.", style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF64748B))
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        employees.take(4).forEach { emp ->
                            FilterChip(
                                selected = historyUserId == emp.userId,
                                onClick = {
                                    historyUserId = emp.userId
                                    historyLoading = true
                                    scope.launch {
                                        runCatching {
                                            val raw = api.getLocationHistory(emp.userId, days = 30)
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                HistorySummarizer.summarize(context, raw, geofences)
                                            }
                                        }
                                            .onSuccess { history30d = it }
                                            .onFailure {
                                                Toast.makeText(context, "Could not load history", Toast.LENGTH_SHORT).show()
                                            }
                                        historyLoading = false
                                    }
                                },
                                label = { Text(emp.fullName.substringBefore(" "), maxLines = 1) }
                            )
                        }
                    }
                    when {
                        historyLoading -> Row(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Loading 30-day history...", style = MaterialTheme.typography.bodySmall)
                        }
                        historyUserId == null -> Text(
                            "Select an employee above to view their last 30 days of location records.",
                            style = MaterialTheme.typography.bodySmall,
                            color = androidx.compose.ui.graphics.Color(0xFF64748B)
                        )
                        history30d.isEmpty() -> Text(
                            "No location records in the last 30 days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = androidx.compose.ui.graphics.Color(0xFF64748B)
                        )
                        else -> {
                            Text(
                                "${history30d.size} location stop(s) in the last 30 days",
                                style = MaterialTheme.typography.labelSmall,
                                color = androidx.compose.ui.graphics.Color(0xFF475569)
                            )
                            history30d.take(30).forEach { visit ->
                                Card(
                                    Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFE2E8F0))
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                visit.placeName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = androidx.compose.ui.graphics.Color(0xFF0F172A)
                                            )
                                            Text(
                                                visit.dayLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = androidx.compose.ui.graphics.Color(0xFF2563EB),
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                        Text(
                                            "${visit.timeRange} • ${"%.5f".format(visit.latitude)}, ${"%.5f".format(visit.longitude)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = androidx.compose.ui.graphics.Color(0xFF64748B)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "Recent Activity (${auditLogs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF0F172A)
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (auditLogs.isEmpty()) {
                            Text(
                                "No recent activity yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF64748B)
                            )
                        } else {
                            auditLogs.take(8).forEachIndexed { idx, log ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Text(
                                        humanizeAuditAction(log.action, log.targetType),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFF0F172A),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        formatLocalTimeShort(log.createdAt),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF64748B)
                                    )
                                }
                                if (idx < minOf(auditLogs.size, 8) - 1) {
                                    androidx.compose.material3.HorizontalDivider(color = Color(0xFFF1F5F9))
                                }
                            }
                        }
                    }
                }
            }

            1 -> Box(Modifier.fillMaxSize().padding(padding)) {
                WorkforceMapLibreView(
                    employees = employees,
                    geofences = geofences,
                    routeHistory = selectedHistory,
                    pickGeofenceMode = pickGeofenceMode,
                    pickedLocation = pickedGeofenceLatLon,
                    onMapTap = { lat, lon ->
                        pickedGeofenceLatLon = lat to lon
                        pickGeofenceMode = false
                        showCreateGeofenceDialog = true
                    },
                    onEmployeeClick = { emp ->
                        selectedEmployee = emp
                        scope.launch {
                            runCatching { api.getLocationHistory(emp.userId) }
                                .onSuccess {
                                    selectedHistory = it
                                    playbackIndex = (it.size - 1).coerceAtLeast(0)
                                }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (pickGeofenceMode) {
                    Card(
                        modifier = Modifier
                            .align(androidx.compose.ui.Alignment.TopCenter)
                            .padding(12.dp),
                        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFF1E293B))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Tap anywhere on the map to place geofence",
                                color = androidx.compose.ui.graphics.Color.White,
                                style = MaterialTheme.typography.bodySmall
                            )
                            TextButton(onClick = { pickGeofenceMode = false }) {
                                Text("Cancel", color = androidx.compose.ui.graphics.Color(0xFFFCA5A5))
                            }
                        }
                    }
                }
                ExtendedFloatingActionButton(
                    modifier = Modifier
                        .align(androidx.compose.ui.Alignment.BottomEnd)
                        .padding(16.dp),
                    onClick = {
                        pickedGeofenceLatLon = null
                        pickGeofenceMode = !pickGeofenceMode
                    },
                    icon = { Icon(Icons.Default.AddLocationAlt, contentDescription = null) },
                    text = { Text(if (pickGeofenceMode) "Cancel" else "+ Geofence") }
                )
            }

            2 -> {
                val filtered = employees.filter { emp ->
                    val matchesSearch = search.isBlank() ||
                        emp.fullName.contains(search, true) ||
                        emp.email.contains(search, true)
                    val matchesStatus = filterStatus == "all" || emp.trackingStatus == filterStatus
                    matchesSearch && matchesStatus
                }
                Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text("Search employees") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("all", "tracking", "stale", "idle").forEach { st ->
                            FilterChip(
                                selected = filterStatus == st,
                                onClick = { filterStatus = st },
                                label = { Text(st.replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (pendingEmployees.isNotEmpty()) {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFFFFBEB)),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, StatusStaleAmber)
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            "Pending Approvals (${pendingEmployees.size})",
                                            fontWeight = FontWeight.Bold,
                                            color = androidx.compose.ui.graphics.Color(0xFF92400E)
                                        )
                                        pendingEmployees.forEach { req ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(req.fullName, fontWeight = FontWeight.SemiBold)
                                                    Text(req.email, style = MaterialTheme.typography.bodySmall)
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    TextButton(onClick = { confirmAction = req to false }) {
                                                        Text("Reject", color = StatusRiskRed)
                                                    }
                                                    Button(
                                                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = StatusLiveGreen),
                                                        onClick = { confirmAction = req to true }
                                                    ) { Text("Accept") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        items(filtered) { emp ->
                            val badgeColor = when (emp.trackingStatus) {
                                "tracking" -> StatusLiveGreen
                                "stale" -> StatusStaleAmber
                                else -> StatusRiskRed
                            }
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedEmployee = emp
                                        scope.launch {
                                            runCatching { api.getLocationHistory(emp.userId) }
                                                .onSuccess {
                                                    selectedHistory = it
                                                    playbackIndex = (it.size - 1).coerceAtLeast(0)
                                                }
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(emp.fullName, fontWeight = FontWeight.SemiBold)
                                        Text("Status: ${emp.trackingStatus.uppercase()}", color = badgeColor, style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            "Battery: ${emp.batteryPercent ?: "?"}% • ${emp.manufacturer ?: "Device"} ${emp.model ?: ""} • Risk: ${emp.integrityScore}/100",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    if (!emp.phone.isNullOrBlank()) {
                                        IconButton(onClick = {
                                            val dialIntent = Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:${emp.phone}"))
                                            runCatching { context.startActivity(dialIntent) }
                                                .onFailure { Toast.makeText(context, "Unable to open dialer", Toast.LENGTH_SHORT).show() }
                                        }) {
                                            Icon(
                                                imageVector = Icons.Default.Call,
                                                contentDescription = "Call ${emp.fullName}",
                                                tint = StatusLiveGreen
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (revokedEmployees.isNotEmpty()) {
                            item {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Revoked / Blocked Accounts (${revokedEmployees.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StatusRiskRed
                                )
                            }
                            items(revokedEmployees) { rev ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFFEF2F2)),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, StatusRiskRed.copy(alpha = 0.4f))
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(rev.fullName, fontWeight = FontWeight.SemiBold)
                                            Text(rev.email, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF475569))
                                            rev.phone?.takeIf { it.isNotBlank() }?.let {
                                                Text("Mobile: $it", style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            TextButton(onClick = {
                                                confirmDeleteEmployee = LiveEmployeeSnapshot(
                                                    userId = rev.id,
                                                    fullName = rev.fullName,
                                                    email = rev.email,
                                                    phone = rev.phone,
                                                    employeeCode = rev.employeeCode,
                                                    department = rev.department,
                                                    isActive = false,
                                                    trackingStatus = "offline"
                                                )
                                            }) { Text("Delete", color = StatusRiskRed) }
                                            Button(
                                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = StatusLiveGreen),
                                                onClick = { confirmAction = rev to true }
                                            ) { Text("Accept") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            3 -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Alerts & Integrity Warnings", style = MaterialTheme.typography.titleLarge)
                        if (alerts.isNotEmpty()) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { api.clearAllAlerts() }
                                        .onSuccess {
                                            alerts = emptyList()
                                            refreshAll()
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(context, "Clear failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                        }
                                }
                            }) { Text("Clear All", color = StatusRiskRed) }
                        }
                    }
                }
                if (alerts.isEmpty()) {
                    item { Text("No alerts recorded.") }
                } else {
                    items(alerts) { alert ->
                        Card(
                            Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = if (alert.severity == "critical") StatusRiskRed.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surface
                            )
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(alert.title, fontWeight = FontWeight.SemiBold)
                                Text(alert.message, style = MaterialTheme.typography.bodySmall)
                                Text("Status: ${alert.status} • ${alert.createdAt.take(19)}", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (alert.status == "open") {
                                        TextButton(onClick = {
                                            scope.launch {
                                                runCatching { api.acknowledgeAlert(alert.id) }.onSuccess { refreshAll() }
                                            }
                                        }) { Text("Acknowledge") }
                                        TextButton(onClick = {
                                            scope.launch {
                                                runCatching { api.resolveAlert(alert.id) }.onSuccess { refreshAll() }
                                            }
                                        }) { Text("Resolve") }
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { api.deleteAlert(alert.id) }
                                                .onSuccess {
                                                    alerts = alerts.filterNot { it.id == alert.id }
                                                    refreshAll()
                                                }
                                                .onFailure { err ->
                                                    Toast.makeText(context, "Delete failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                                }
                                        }
                                    }) { Text("Delete", color = StatusRiskRed) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDeleteEmployee?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteEmployee = null },
            title = { Text("Confirm Delete Employee") },
            text = {
                Text(
                    "Permanently delete ${target.fullName} (${target.email}) and their bound device/location records? " +
                        "They can create a fresh account with the same Gmail after deletion (requires your approval)."
                )
            },
            confirmButton = {
                Button(
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                    onClick = {
                        confirmDeleteEmployee = null
                        scope.launch {
                            runCatching {
                                api.revokeEmployee(target.userId)
                            }.onSuccess {
                                Toast.makeText(context, "${target.fullName} deleted", Toast.LENGTH_SHORT).show()
                                selectedEmployee = null
                                selectedHistory = emptyList()
                                employees = employees.filterNot { it.userId == target.userId }
                                refreshAll()
                            }.onFailure { err ->
                                Toast.makeText(context, "Delete failed: ${friendlyApiError(err)}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) { Text("Delete Permanently") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteEmployee = null }) { Text("Cancel") }
            }
        )
    }

    confirmAction?.let { (applicant, isApprove) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(if (isApprove) "Confirm Accept Employee" else "Confirm Revoke Account") },
            text = {
                Text(
                    if (isApprove) {
                        "Are you sure you want to APPROVE ${applicant.fullName} (${applicant.email}) and grant access to KarmDrishti?"
                    } else {
                        "Are you sure you want to REVOKE ${applicant.fullName} (${applicant.email})? They will see 'You are revoked' and stay blocked until you Accept or Delete them."
                    }
                )
            },
            confirmButton = {
                Button(
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = if (isApprove) StatusLiveGreen else StatusStaleAmber
                    ),
                    onClick = {
                        confirmAction = null
                        scope.launch {
                            runCatching {
                                if (isApprove) {
                                    api.approveEmployee(applicant.id)
                                } else {
                                    api.rejectEmployee(applicant.id)
                                }
                            }.onSuccess {
                                Toast.makeText(
                                    context,
                                    if (isApprove) "${applicant.fullName} approved" else "${applicant.fullName} revoked",
                                    Toast.LENGTH_SHORT
                                ).show()
                                pendingEmployees = pendingEmployees.filterNot { it.id == applicant.id }
                                revokedEmployees = revokedEmployees.filterNot { it.id == applicant.id }
                                if (!isApprove && selectedEmployee?.userId == applicant.id) {
                                    selectedEmployee = null
                                }
                                refreshAll()
                            }.onFailure { err ->
                                Toast.makeText(context, "Action failed: ${friendlyApiError(err)}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) { Text(if (isApprove) "Confirm Accept" else "Confirm Revoke") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("Cancel") }
            }
        )
    }

    if (showChangePasswordDialog) {
        var currentPass by remember { mutableStateOf("") }
        var newPass by remember { mutableStateOf("") }
        var confirmPass by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var pwError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!busy) showChangePasswordDialog = false },
            title = { Text("Change Admin Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = currentPass,
                        onValueChange = { currentPass = it; pwError = null },
                        label = { Text("Current Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it; pwError = null },
                        label = { Text("New Password (min 10 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = { confirmPass = it; pwError = null },
                        label = { Text("Confirm New Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    pwError?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && currentPass.isNotEmpty() && newPass.length >= 10,
                    onClick = {
                        if (newPass != confirmPass) {
                            pwError = "New passwords do not match."
                            return@Button
                        }
                        busy = true
                        pwError = null
                        scope.launch {
                            runCatching {
                                api.changePassword(ChangePasswordRequest(currentPass, newPass))
                            }.onSuccess {
                                Toast.makeText(context, "Password updated. Sign in again.", Toast.LENGTH_SHORT).show()
                                showChangePasswordDialog = false
                                onLogout()
                            }.onFailure { err ->
                                pwError = friendlyApiError(err, "Failed to update password.")
                            }
                            busy = false
                        }
                    }
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                    } else {
                        Text("Update Password")
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showChangePasswordDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showRiskDialog) {
        AlertDialog(
            onDismissRequest = { showRiskDialog = false },
            title = { Text("Risk / Integrity Events (${integrityEvents.size})") },
            text = {
                if (integrityEvents.isEmpty()) {
                    Text("No integrity risk events recorded yet.")
                } else {
                    LazyColumn(
                        modifier = Modifier.height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(integrityEvents) { ev ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "Score: ${ev.riskScore}/100",
                                        fontWeight = FontWeight.Bold,
                                        color = if (ev.riskScore >= 70) StatusRiskRed else StatusStaleAmber
                                    )
                                    Text(
                                        ev.signals.joinToString(", "),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(
                                        ev.createdAt.take(19).replace("T", " "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRiskDialog = false }) { Text("Close") }
            }
        )
    }

    if (showInviteDialog) {
        var invName by remember { mutableStateOf("") }
        var invEmail by remember { mutableStateOf("") }
        var invCode by remember { mutableStateOf("") }
        var invDept by remember { mutableStateOf("") }
        var createdInvite by remember { mutableStateOf<InvitationResponse?>(null) }
        var invError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showInviteDialog = false },
            title = { Text(if (createdInvite == null) "Invite Employee" else "Invitation Ready") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val result = createdInvite
                    if (result == null) {
                        OutlinedTextField(
                            value = invName,
                            onValueChange = { invName = it },
                            label = { Text("Full Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = invEmail,
                            onValueChange = { invEmail = it },
                            label = { Text("Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = invCode,
                            onValueChange = { invCode = it },
                            label = { Text("Employee Code (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = invDept,
                            onValueChange = { invDept = it },
                            label = { Text("Department (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        invError?.let {
                            Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        val inviteLink = "${tokenStore.baseUrl.trimEnd('/')}/join/${result.inviteToken ?: ""}"
                        Text("Send this single setup link to ${result.fullName}:", style = MaterialTheme.typography.bodySmall)
                        Card(Modifier.fillMaxWidth()) {
                            Text(
                                text = inviteLink,
                                modifier = Modifier.padding(12.dp),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(
                            "When they open the link, they fill name/code/department/phone, set a password, accept consent, and appear on your dashboard immediately.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                val result = createdInvite
                if (result == null) {
                    Button(
                        onClick = {
                            scope.launch {
                                invError = null
                                runCatching {
                                    api.createInvitation(
                                        CreateInvitationRequest(
                                            email = invEmail.trim(),
                                            fullName = invName.trim(),
                                            employeeCode = invCode.trim().ifBlank { null },
                                            department = invDept.trim().ifBlank { null }
                                        )
                                    )
                                }.onSuccess {
                                    createdInvite = it
                                    refreshAll()
                                }.onFailure { err ->
                                    invError = err.message ?: "Failed to create invitation"
                                }
                            }
                        }
                    ) { Text("Generate Token") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val inviteLink = "${tokenStore.baseUrl.trimEnd('/')}/join/${result.inviteToken ?: ""}"
                        OutlinedButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Invite Link", inviteLink))
                            Toast.makeText(context, "Invite link copied", Toast.LENGTH_SHORT).show()
                        }) { Text("Copy Link") }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showInviteDialog = false }) { Text("Close") }
            }
        )
    }

    selectedEmployee?.let { emp ->
        val statusColor = when (emp.trackingStatus) {
            "tracking" -> StatusLiveGreen
            "stale" -> StatusStaleAmber
            else -> StatusRiskRed
        }
        val statusBg = when (emp.trackingStatus) {
            "tracking" -> androidx.compose.ui.graphics.Color(0xFFDCFCE7)
            "stale" -> androidx.compose.ui.graphics.Color(0xFFFEF3C7)
            else -> androidx.compose.ui.graphics.Color(0xFFFEE2E2)
        }
        val lastSyncDisplay = remember(emp.lastReceivedAt) {
            formatLocalTimeShort(emp.lastReceivedAt)
        }

        ModalBottomSheet(
            onDismissRequest = { selectedEmployee = null },
            containerColor = androidx.compose.ui.graphics.Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header: Name + Email + Status Pill (no raw shift UUID)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            emp.fullName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color(0xFF0F172A)
                        )
                        Text(
                            emp.email,
                            style = MaterialTheme.typography.bodySmall,
                            color = androidx.compose.ui.graphics.Color(0xFF64748B)
                        )
                    }
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                        color = if (emp.shiftId != null && emp.trackingStatus == "tracking") Color(0xFFECFDF5) else Color(0xFFF1F5F9),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (emp.shiftId != null && emp.trackingStatus == "tracking") Color(0xFFA7F3D0) else Color(0xFFE2E8F0)
                        )
                    ) {
                        Text(
                            text = if (emp.shiftId != null) emp.trackingStatus.uppercase() else "OFF SHIFT",
                            color = if (emp.shiftId != null && emp.trackingStatus == "tracking") Color(0xFF0F766E) else Color(0xFF475569),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                // Clean 2-column Info Grid
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFF8FAFC)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFE2E8F0)),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SheetInfoCell("Phone", emp.phone?.takeIf { it.isNotBlank() } ?: "Not set", Modifier.weight(1f))
                            SheetInfoCell("SIM Carrier", emp.simSummary ?: "Pending", Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val mfg = emp.manufacturer.orEmpty().trim()
                            val mdl = emp.model.orEmpty().trim()
                            val deviceText = when {
                                mfg.isBlank() && mdl.isBlank() -> "Unknown"
                                mdl.startsWith(mfg, ignoreCase = true) -> mdl
                                else -> "$mfg $mdl".trim()
                            }
                            SheetInfoCell("Device", deviceText, Modifier.weight(1f))
                            SheetInfoCell("Android", emp.androidVersion ?: "?", Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SheetInfoCell(
                                "Battery",
                                "${emp.batteryPercent ?: "?"}%${if (emp.isCharging == true) " (Charging)" else ""}",
                                Modifier.weight(1f)
                            )
                            SheetInfoCell("Accuracy", emp.accuracyMeters?.let { "±${it.toInt()} m" } ?: "N/A", Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SheetInfoCell(
                                "Coordinates",
                                "${emp.latitude?.let { "%.5f".format(it) } ?: "N/A"}, ${emp.longitude?.let { "%.5f".format(it) } ?: "N/A"}",
                                Modifier.weight(1f)
                            )
                            SheetInfoCell("Last Sync", lastSyncDisplay, Modifier.weight(1f))
                        }
                    }
                }

                if (emp.integrityScore >= 40) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFFEF2F2)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, StatusRiskRed.copy(alpha = 0.4f))
                    ) {
                        Text(
                            "Integrity Alert (${emp.integrityScore}/100): ${emp.integrityFlags.joinToString(", ")}",
                            color = StatusRiskRed,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                if (selectedHistory.isNotEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color(0xFFF8FAFC)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFE2E8F0)),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Route Playback",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = androidx.compose.ui.graphics.Color(0xFF0F172A)
                                )
                                Text(
                                    "${selectedHistory.size} pts",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = androidx.compose.ui.graphics.Color(0xFF64748B)
                                )
                            }
                            Slider(
                                value = playbackIndex.toFloat(),
                                onValueChange = { playbackIndex = it.toInt().coerceIn(0, selectedHistory.lastIndex) },
                                valueRange = 0f..selectedHistory.lastIndex.coerceAtLeast(1).toFloat(),
                                colors = androidx.compose.material3.SliderDefaults.colors(
                                    thumbColor = Color(0xFF0F766E),
                                    activeTrackColor = Color(0xFF0F766E),
                                    inactiveTrackColor = Color(0xFFE2E8F0)
                                )
                            )
                            val pt = selectedHistory[playbackIndex.coerceIn(0, selectedHistory.lastIndex)]
                            Text(
                                "${formatLocalTimeShort(pt.recordedAt)} • ${"%.5f".format(pt.latitude)}, ${"%.5f".format(pt.longitude)} (±${pt.accuracyMeters.toInt()}m)",
                                style = MaterialTheme.typography.labelSmall,
                                color = androidx.compose.ui.graphics.Color(0xFF475569)
                            )
                        }
                    }
                }

                // Minimalist Mono Green & White 2×2 Action Grid
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f).height(46.dp),
                        enabled = !emp.phone.isNullOrBlank(),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0F766E),
                            contentColor = Color.White
                        ),
                        onClick = {
                            val dialIntent = Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:${emp.phone}"))
                            runCatching { context.startActivity(dialIntent) }
                                .onFailure { Toast.makeText(context, "Unable to open dialer", Toast.LENGTH_SHORT).show() }
                        }
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Call", fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFCBD5E1)),
                        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF0F172A)
                        ),
                        onClick = {
                            editingEmployee = emp
                            editingEmployeePhone = emp.phone.orEmpty()
                            scope.launch {
                                runCatching { api.listEmployees() }.onSuccess { list ->
                                    list.firstOrNull { it.id == emp.userId }?.phone?.let { p ->
                                        if (editingEmployee?.userId == emp.userId && editingEmployeePhone.isBlank()) {
                                            editingEmployeePhone = p
                                        }
                                    }
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF0F766E))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit", fontWeight = FontWeight.Medium)
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFCBD5E1)),
                        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF334155)
                        ),
                        onClick = {
                            confirmAction = com.workforceguardian.core.network.UserSummary(
                                id = emp.userId,
                                orgId = "",
                                email = emp.email,
                                fullName = emp.fullName,
                                phone = emp.phone,
                                employeeCode = emp.employeeCode,
                                department = emp.department,
                                role = "employee",
                                isActive = emp.isActive
                            ) to false
                        }
                    ) { Text("Revoke", fontWeight = FontWeight.Medium) }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF0F172A)),
                        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFFF8FAFC),
                            contentColor = Color(0xFF0F172A)
                        ),
                        onClick = { confirmDeleteEmployee = emp }
                    ) { Text("Delete", fontWeight = FontWeight.Medium) }
                }
                if (!emp.shiftId.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        onClick = {
                            scope.launch {
                                runCatching { api.forceEndEmployeeShift(emp.userId) }
                                    .onSuccess { res ->
                                        Toast.makeText(
                                            context,
                                            if (res.endedShifts > 0) "Shift ended & tracking paused for ${emp.fullName}" else "No active shift found",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        selectedEmployee = null
                                        refreshAll()
                                    }
                                    .onFailure { err ->
                                        Toast.makeText(context, friendlyApiError(err, "Failed to end shift."), Toast.LENGTH_SHORT).show()
                                    }
                            }
                        }
                    ) { Text("End Shift (Pause Tracking)", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }

    if (showCreateGeofenceDialog && pickedGeofenceLatLon != null) {
        val (initLat, initLon) = pickedGeofenceLatLon!!
        var coordsText by remember(initLat, initLon) {
            mutableStateOf("${"%.6f".format(initLat)}, ${"%.6f".format(initLon)}")
        }
        var zoneType by remember(initLat, initLon) { mutableStateOf("primary") }
        var fenceName by remember(initLat, initLon) { mutableStateOf("Primary - Equipment Controller") }
        var radiusMeters by remember(initLat, initLon) { mutableStateOf(60f) }
        var saving by remember { mutableStateOf(false) }
        var geoError by remember { mutableStateOf<String?>(null) }

        fun parseLatLon(raw: String): Pair<Double, Double>? {
            val parts = raw.replace(" ", "").split(",")
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lon = parts[1].toDoubleOrNull() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return lat to lon
        }

        AlertDialog(
            onDismissRequest = {
                if (!saving) {
                    showCreateGeofenceDialog = false
                    pickedGeofenceLatLon = null
                }
            },
            title = { Text("Create Geofence") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = coordsText,
                        onValueChange = { coordsText = it; geoError = null },
                        label = { Text("Lat, Lon (paste from Google Maps)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = zoneType == "primary",
                            onClick = {
                                zoneType = "primary"
                                if (!fenceName.contains("primary", ignoreCase = true)) {
                                    fenceName = "Primary - Equipment Controller"
                                }
                                if (radiusMeters > 150f) radiusMeters = 60f
                            },
                            label = { Text("Primary (Red)") }
                        )
                        FilterChip(
                            selected = zoneType == "secondary",
                            onClick = {
                                zoneType = "secondary"
                                if (!fenceName.contains("secondary", ignoreCase = true)) {
                                    fenceName = "Secondary - Zone"
                                }
                                if (radiusMeters < 150f) radiusMeters = 300f
                            },
                            label = { Text("Secondary (Black)") }
                        )
                    }
                    OutlinedTextField(
                        value = fenceName,
                        onValueChange = { fenceName = it },
                        label = { Text("Geofence Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Radius: ${radiusMeters.toInt()} m", fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = radiusMeters,
                        onValueChange = { radiusMeters = it },
                        valueRange = 15f..2000f
                    )
                    geoError?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving && fenceName.isNotBlank(),
                    onClick = {
                        val parsed = parseLatLon(coordsText)
                        if (parsed == null) {
                            geoError = "Enter valid coordinates like: 22.80234, 88.79012"
                            return@Button
                        }
                        val (lat, lon) = parsed
                        saving = true
                        geoError = null
                        scope.launch {
                            runCatching {
                                api.createGeofence(
                                    GeofenceCreateRequest(
                                        name = fenceName.trim(),
                                        fenceType = "circle",
                                        centerLat = lat,
                                        centerLon = lon,
                                        radiusMeters = radiusMeters.toDouble()
                                    )
                                )
                            }.onSuccess {
                                Toast.makeText(context, "Geofence '${it.name}' created", Toast.LENGTH_SHORT).show()
                                showCreateGeofenceDialog = false
                                pickedGeofenceLatLon = null
                                refreshAll()
                            }.onFailure { err ->
                                geoError = friendlyApiError(err, "Failed to create geofence.")
                            }
                            saving = false
                        }
                    }
                ) {
                    if (saving) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Creating...")
                    } else {
                        Text("Create")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !saving,
                    onClick = {
                        showCreateGeofenceDialog = false
                        pickedGeofenceLatLon = null
                    }
                ) { Text("Cancel") }
            }
        )
    }

    editingEmployee?.let { emp ->
        var fullName by remember(emp.userId) { mutableStateOf(emp.fullName) }
        var empCode by remember(emp.userId) { mutableStateOf(emp.employeeCode.orEmpty()) }
        var department by remember(emp.userId) { mutableStateOf(emp.department.orEmpty()) }
        var phone by remember(emp.userId, editingEmployeePhone) { mutableStateOf(editingEmployeePhone) }
        var saving by remember { mutableStateOf(false) }
        var editError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!saving) editingEmployee = null },
            title = { Text("Edit Employee") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = fullName,
                        onValueChange = { fullName = it },
                        label = { Text("Full Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = empCode,
                        onValueChange = { empCode = it },
                        label = { Text("Employee Code") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = department,
                        onValueChange = { department = it },
                        label = { Text("Department") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text("Phone") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    editError?.let { Text(it, color = StatusRiskRed, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving && fullName.isNotBlank(),
                    onClick = {
                        saving = true
                        editError = null
                        scope.launch {
                            runCatching {
                                api.updateEmployee(
                                    emp.userId,
                                    EmployeeUpdateRequest(
                                        fullName = fullName.trim(),
                                        employeeCode = empCode.trim().ifBlank { null },
                                        department = department.trim().ifBlank { null },
                                        phone = phone.trim().ifBlank { null }
                                    )
                                )
                            }.onSuccess { updated ->
                                Toast.makeText(context, "Updated ${updated.fullName}", Toast.LENGTH_SHORT).show()
                                selectedEmployee = selectedEmployee?.copy(
                                    fullName = updated.fullName,
                                    phone = updated.phone,
                                    employeeCode = updated.employeeCode,
                                    department = updated.department
                                )
                                editingEmployee = null
                                refreshAll()
                            }.onFailure { err ->
                                editError = friendlyApiError(err, "Update failed.")
                            }
                            saving = false
                        }
                    }
                ) {
                    if (saving) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Saving...")
                    } else {
                        Text("Save")
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { editingEmployee = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SheetInfoCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = androidx.compose.ui.graphics.Color(0xFF64748B),
            fontWeight = FontWeight.Medium
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = androidx.compose.ui.graphics.Color(0xFF0F172A),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

private fun humanizeAuditAction(action: String, targetType: String): String {
    return when (action.lowercase()) {
        "auth.login" -> "Signed in with password"
        "auth.google_sign_in" -> "Employee signed in with Google"
        "auth.email_otp_sign_in" -> "Employee signed in with email"
        "auth.pending_approved_auto_login" -> "Approved employee auto signed in"
        "auth.access_request" -> "New employee requested access"
        "auth.register_invite" -> "Employee joined using invite"
        "auth.register_web_link" -> "Employee joined using web link"
        "auth.change_password" -> "Admin password changed"
        "auth.forgot_password_reset" -> "Admin password reset"
        "employee.approve" -> "Admin approved an employee"
        "employee.reject" -> "Admin revoked an employee"
        "employee.update" -> "Employee details updated"
        "employee.delete" -> "Admin deleted an employee"
        "employee.self_delete" -> "Employee deleted their account"
        "employee.force_end_shift" -> "Admin ended an employee shift"
        "invitation.create" -> "New invite created"
        "device.register" -> "New phone linked to account"
        "device.revoke" -> "Employee phone revoked"
        "shift.start" -> "Employee started shift"
        "shift.end" -> "Employee ended shift"
        "geofence.create" -> "Location zone added"
        "geofence.delete" -> "Location zone removed"
        "retention.purge" -> "Old location history cleaned up"
        else -> {
            val cleanAction = action.replace(".", " ").replace("_", " ").replaceFirstChar { it.uppercase() }
            val cleanTarget = targetType.replace("_", " ")
            if (cleanTarget.isNotBlank()) "$cleanAction ($cleanTarget)" else cleanAction
        }
    }
}

private fun formatLocalTimeShort(iso: String?): String {
    if (iso.isNullOrBlank()) return "Never"
    return runCatching {
        val instant = java.time.Instant.parse(if (iso.endsWith("Z") || iso.contains("+")) iso else "${iso}Z")
        val local = instant.atZone(java.time.ZoneId.systemDefault())
        java.time.format.DateTimeFormatter.ofPattern("dd MMM, hh:mm a").format(local)
    }.getOrElse { iso.take(16).replace("T", " ") }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Card(
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
        colors = CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFE2E8F0))
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color(0xFF64748B))
        }
    }
}
