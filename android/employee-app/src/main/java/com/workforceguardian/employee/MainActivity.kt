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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import com.workforceguardian.core.diagnostics.SimBindingHelper
import com.workforceguardian.core.location.DailyVisitSummary
import com.workforceguardian.core.location.HistorySummarizer
import com.workforceguardian.core.network.DeviceDiagnosticsRequest
import com.workforceguardian.core.network.DeviceRegisterRequest
import com.workforceguardian.core.network.EmailOtpRequest
import com.workforceguardian.core.network.EmailOtpVerifyRequest
import com.workforceguardian.core.network.PendingStatusRequest
import com.workforceguardian.core.network.PhoneOtpRequest
import com.workforceguardian.core.network.PhoneOtpVerifyRequest
import com.workforceguardian.core.network.GoogleAuthRequest
import com.workforceguardian.core.network.LocationPingResponse
import com.workforceguardian.core.network.LoginRequest
import com.workforceguardian.core.network.RegisterInviteRequest
import com.workforceguardian.core.network.ShiftEndRequest
import com.workforceguardian.core.network.ShiftStartRequest
import com.workforceguardian.core.network.TokenStore
import com.workforceguardian.core.network.WorkforceApi
import com.workforceguardian.core.network.friendlyApiError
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
    var pendingApproval by remember { mutableStateOf(tokenStore.isPendingApproval) }
    var authBannerError by remember { mutableStateOf<String?>(null) }
    when {
        loggedIn -> EmployeeMainScreen(
            tokenStore = tokenStore,
            onLogout = {
                tokenStore.clearSession()
                loggedIn = false
            }
        )
        pendingApproval -> PendingApprovalScreen(
            tokenStore = tokenStore,
            onApproved = {
                pendingApproval = false
                authBannerError = null
                loggedIn = true
            },
            onCleared = { message ->
                tokenStore.clearPendingApproval()
                pendingApproval = false
                authBannerError = message
            }
        )
        else -> AuthScreen(
            tokenStore = tokenStore,
            initialError = authBannerError,
            onAuthenticated = {
                authBannerError = null
                loggedIn = true
            },
            onPendingApproval = {
                authBannerError = null
                pendingApproval = true
            }
        )
    }
}


private data class ParsedPendingApproval(
    val token: String,
    val email: String?,
    val fullName: String?,
    val phone: String?
)

private fun extractPendingApproval(err: Throwable): ParsedPendingApproval? {
    val http = err as? HttpException ?: return null
    if (http.code() != 403) return null
    return runCatching {
        val raw = http.response()?.errorBody()?.string() ?: return null
        val json = JSONObject(raw)
        val token = json.optString("pending_token", "").trim()
        if (token.length < 20) return null
        ParsedPendingApproval(
            token = token,
            email = json.optString("email").takeIf { it.isNotBlank() && it != "null" },
            fullName = json.optString("full_name").takeIf { it.isNotBlank() && it != "null" },
            phone = json.optString("phone").takeIf { it.isNotBlank() && it != "null" }
        )
    }.getOrNull()
}

@Composable
private fun PendingApprovalScreen(
    tokenStore: TokenStore,
    onApproved: () -> Unit,
    onCleared: (String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var lastError by remember { mutableStateOf<String?>(null) }

    suspend fun pollOnce(manual: Boolean) {
        val pToken = tokenStore.pendingApprovalToken ?: run {
            onCleared(null)
            return
        }
        if (manual) checking = true
        runCatching {
            val api = WorkforceApi.create(tokenStore)
            val diag = DeviceDiagnosticsHelper.collect(context)
            val fp = tokenStore.getOrCreateDeviceFingerprint()
            api.checkPendingStatus(
                PendingStatusRequest(
                    pendingToken = pToken,
                    deviceFingerprint = fp,
                    manufacturer = diag.manufacturer,
                    model = diag.model,
                    androidVersion = diag.androidVersion,
                    sdkInt = diag.sdkInt
                )
            )
        }.onSuccess { res ->
            lastError = null
            when (res.status) {
                "approved" -> {
                    val tokens = res.tokens
                    if (tokens != null) {
                        tokenStore.saveSession(tokens)
                        tokenStore.consentAccepted = true
                        tokenStore.clearPendingApproval()
                        onApproved()
                    }
                }
                "pending" -> {
                    tokenStore.savePendingApproval(
                        pToken,
                        res.email ?: tokenStore.pendingApprovalEmail,
                        res.fullName ?: tokenStore.pendingApprovalName,
                        res.phone ?: tokenStore.pendingApprovalPhone
                    )
                }
                "rejected" -> onCleared("Access denied by administrator. / অ্যাডমিন আপনার অনুরোধ প্রত্যাখ্যান করেছেন।")
                "revoked" -> onCleared("You are revoked / আপনার অ্যাকাউন্ট বাতিল করা হয়েছে।")
                "deleted" -> onCleared("This request was removed by administrator. / অ্যাডমিন এই অনুরোধটি মুছে দিয়েছেন।")
                else -> {}
            }
        }.onFailure { err ->
            val http = err as? HttpException
            if (http?.code() == 401 || http?.code() == 403) {
                onCleared(extractFriendlyHttpError(err, "Please sign in again."))
            } else if (manual) {
                lastError = extractFriendlyHttpError(err, "Unable to reach server.")
            }
        }
        if (manual) checking = false
    }

    LaunchedEffect(Unit) {
        while (true) {
            pollOnce(manual = false)
            kotlinx.coroutines.delay(4_000L)
        }
    }

    Scaffold(containerColor = Color(0xFFF8FAFC)) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        strokeWidth = 3.dp,
                        color = Color(0xFF0F766E)
                    )
                    Text(
                        "Pending for Verification",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Text(
                        "যাচাইকরণের জন্য অপেক্ষমাণ",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF0F172A)
                    )
                    Text(
                        "Your account request has been sent to the administrator. You will be logged in automatically once approved — no need to sign in again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF334155)
                    )
                    Text(
                        "আপনার অ্যাকাউন্টের অনুরোধ অ্যাডমিনের কাছে পাঠানো হয়েছে। অ্যাডমিন অনুমোদন করলেই আপনি স্বয়ংক্রিয়ভাবে ড্যাশবোর্ডে প্রবেশ করবেন — পুনরায় লগইন করার প্রয়োজন নেই।",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF334155)
                    )
                    val email = tokenStore.pendingApprovalEmail
                    val phone = tokenStore.pendingApprovalPhone
                    if (!email.isNullOrBlank() || !phone.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFF1F5F9)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!email.isNullOrBlank()) {
                                    Text(
                                        "Email: $email",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF0F172A),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (!phone.isNullOrBlank()) {
                                    Text(
                                        "Mobile: $phone",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF0F172A),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    if (!lastError.isNullOrBlank()) {
                        Text(
                            lastError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusRiskRed
                        )
                    }
                    Button(
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        enabled = !checking,
                        shape = RoundedCornerShape(10.dp),
                        onClick = { scope.launch { pollOnce(manual = true) } }
                    ) {
                        if (checking) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Checking...")
                        } else {
                            Text("Check Status / অবস্থা দেখুন")
                        }
                    }
                    TextButton(onClick = { onCleared(null) }) {
                        Text("Use different account", color = Color(0xFF64748B))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            DeveloperCreditFooter()
        }
    }
}


@Composable
private fun GoogleGLogo(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(22.dp)) {
        val strokeWidth = size.minDimension * 0.21f
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Butt)

        // Red (top-left arc)
        drawArc(color = Color(0xFFEA4335), startAngle = 212f, sweepAngle = 112f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        // Yellow (left arc)
        drawArc(color = Color(0xFFFBBC05), startAngle = 135f, sweepAngle = 80f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        // Green (bottom arc)
        drawArc(color = Color(0xFF34A853), startAngle = 42f, sweepAngle = 98f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        // Blue (right arc)
        drawArc(color = Color(0xFF4285F4), startAngle = -8f, sweepAngle = 55f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        // Blue horizontal crossbar
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.50f, size.height * 0.50f),
            end = Offset(size.width * 0.96f, size.height * 0.50f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Butt
        )
    }
}


private fun extractFriendlyHttpError(err: Throwable, fallback: String): String =
    friendlyApiError(err, fallback)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthScreen(
    tokenStore: TokenStore,
    initialError: String? = null,
    onAuthenticated: () -> Unit,
    onPendingApproval: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var consentChecked by remember { mutableStateOf(false) }
    var mobileNumber by remember { mutableStateOf("") }
    var smsVerificationId by remember { mutableStateOf<String?>(null) }
    var smsCode by remember { mutableStateOf("") }
    var smsSending by remember { mutableStateOf(false) }
    var smsVerifying by remember { mutableStateOf(false) }
    var verifiedPhoneToken by remember { mutableStateOf<String?>(null) }
    var verifiedPhoneDisplay by remember { mutableStateOf<String?>(null) }
    var isGoogleLoading by remember { mutableStateOf(false) }
    var showEmailOtp by remember { mutableStateOf(false) }
    var otpEmail by remember { mutableStateOf("") }
    var otpFullName by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var otpSent by remember { mutableStateOf(false) }
    var isOtpLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(initialError) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = Color(0xFFF8FAFC)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.height(12.dp))
            Image(
                painter = painterResource(id = com.workforceguardian.core.R.drawable.ic_karmdrishti_logo),
                contentDescription = "KarmDrishti Logo",
                modifier = Modifier.size(72.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "KarmDrishti",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A)
            )
            Text(
                "Sign in to start your shift",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF64748B)
            )

            Spacer(Modifier.height(24.dp))

            // Primary Auth Card: Consent above authentic Google Sign-In button
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Color.White,
                border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Consent ALWAYS at the top (single checkbox, English + Bengali)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, if (consentChecked) Color(0xFF16A34A) else Color(0xFFE2E8F0))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = consentChecked,
                                onCheckedChange = {
                                    consentChecked = it
                                    if (it) statusMessage = null
                                }
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "I consent to sharing my mobile number and shift-based location tracking with a visible notification while on duty.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF334155)
                                )
                                Text(
                                    "আমি আমার মোবাইল নম্বর প্রদান এবং ডিউটি চলাকালীন দৃশ্যমান বিজ্ঞপ্তি সহ শিফট-ভিত্তিক লোকেশন ট্র্যাকিংয়ে সম্মতি দিচ্ছি।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF475569)
                                )
                            }
                        }
                    }

                    // 2. Mandatory Mobile Number BELOW Consent (verified via Admin SIM SMS relay)
                    OutlinedTextField(
                        value = mobileNumber,
                        onValueChange = { input ->
                            val filtered = input.filter { it.isDigit() || it == '+' }.take(15)
                            if (filtered != mobileNumber) {
                                mobileNumber = filtered
                                verifiedPhoneToken = null
                                verifiedPhoneDisplay = null
                                smsVerificationId = null
                                smsCode = ""
                            }
                            statusMessage = null
                        },
                        label = { Text("Mobile Number *", maxLines = 1) },
                        placeholder = { Text("10-digit number / ১০ সংখ্যার নম্বর", style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        enabled = !smsSending && !smsVerifying,
                        shape = RoundedCornerShape(12.dp),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            unfocusedBorderColor = Color(0xFFE2E8F0),
                            focusedBorderColor = Color(0xFF0F766E)
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (verifiedPhoneToken != null) {
                        Text(
                            "✓ Mobile verified via SMS (${verifiedPhoneDisplay ?: mobileNumber})",
                            color = StatusLiveGreen,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (mobileNumber.count { it.isDigit() } >= 10) {
                        if (smsVerificationId == null) {
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth().height(42.dp),
                                enabled = !smsSending && !isGoogleLoading && !isOtpLoading,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF0F766E)),
                                onClick = {
                                    val digits = mobileNumber.filter { it.isDigit() }
                                    val e164 = if (mobileNumber.trim().startsWith("+")) {
                                        mobileNumber.trim()
                                    } else {
                                        "+91${digits.takeLast(10)}"
                                    }
                                    smsSending = true
                                    statusMessage = null
                                    infoMessage = null
                                    scope.launch {
                                        runCatching {
                                            val api = WorkforceApi.create(tokenStore)
                                            api.requestPhoneOtp(PhoneOtpRequest(phone = e164))
                                        }.onSuccess { res ->
                                            smsVerificationId = res.phone
                                            smsSending = false
                                            infoMessage = "Code queued for ${res.phone}. Check your SMS in a few seconds."
                                        }.onFailure { err ->
                                            smsSending = false
                                            statusMessage = extractFriendlyHttpError(err, "Could not request SMS code")
                                        }
                                    }
                                }
                            ) {
                                if (smsSending) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFF0F766E))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Sending SMS...", color = Color(0xFF0F766E))
                                } else {
                                    Text("Verify mobile via SMS", color = Color(0xFF0F766E), fontWeight = FontWeight.Medium)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = smsCode,
                                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) smsCode = it },
                                    label = { Text("SMS code") },
                                    singleLine = true,
                                    enabled = !smsVerifying,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    enabled = !smsVerifying && smsCode.length == 6,
                                    shape = RoundedCornerShape(10.dp),
                                    onClick = {
                                        val targetPhone = smsVerificationId ?: return@Button
                                        smsVerifying = true
                                        statusMessage = null
                                        scope.launch {
                                            runCatching {
                                                val api = WorkforceApi.create(tokenStore)
                                                api.verifyPhoneOtp(PhoneOtpVerifyRequest(phone = targetPhone, otp = smsCode.trim()))
                                            }.onSuccess { res ->
                                                verifiedPhoneToken = res.phoneVerificationToken
                                                verifiedPhoneDisplay = res.phone
                                                smsVerifying = false
                                                infoMessage = "Mobile number verified."
                                            }.onFailure { err ->
                                                smsVerifying = false
                                                statusMessage = extractFriendlyHttpError(err, "Invalid SMS code")
                                            }
                                        }
                                    }
                                ) {
                                    if (smsVerifying) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    } else {
                                        Text("Verify")
                                    }
                                }
                            }
                        }
                    }

                    // 3. Authentic Google Sign-In button (Primary Focus)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFDADCE0)),
                        shadowElevation = 1.dp,
                        onClick = {
                            if (isGoogleLoading || isOtpLoading) return@Surface
                            if (mobileNumber.count { it.isDigit() } < 10) {
                                statusMessage = "Please enter your valid 10-digit mobile number first."
                                return@Surface
                            }
                            if (!consentChecked) {
                                statusMessage = "Please accept the tracking consent checkbox above first."
                                return@Surface
                            }
                            scope.launch {
                                isGoogleLoading = true
                                statusMessage = null
                                infoMessage = null
                                var lastGoogleIdToken: String? = null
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
                                    lastGoogleIdToken = googleCred.idToken
                                    val api = WorkforceApi.create(tokenStore)
                                    val diag = DeviceDiagnosticsHelper.collect(context)
                                    val fp = tokenStore.getOrCreateDeviceFingerprint()
                                    val tokens = api.googleSignIn(
                                        GoogleAuthRequest(
                                            idToken = googleCred.idToken,
                                            phone = mobileNumber.trim().ifBlank { null },
                                            phoneVerificationToken = verifiedPhoneToken,
                                            consentAccepted = true,
                                            deviceFingerprint = fp,
                                            manufacturer = diag.manufacturer,
                                            model = diag.model,
                                            androidVersion = diag.androidVersion,
                                            sdkInt = diag.sdkInt
                                        )
                                    )
                                    tokenStore.saveSession(tokens)
                                    tokenStore.consentAccepted = true
                                }.onSuccess {
                                    tokenStore.clearPendingApproval()
                                    onAuthenticated()
                                }.onFailure { err ->
                                    val pending = extractPendingApproval(err)
                                    if (pending != null) {
                                        tokenStore.savePendingApproval(pending.token, pending.email, pending.fullName, pending.phone)
                                        onPendingApproval()
                                    } else {
                                        statusMessage = extractFriendlyHttpError(err, "Google Sign-In failed")
                                    }
                                }
                                isGoogleLoading = false
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isGoogleLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Signing in...", fontWeight = FontWeight.Medium, color = Color(0xFF1F1F1F))
                            } else {
                                GoogleGLogo()
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "Continue with Google",
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF1F1F1F)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFFE2E8F0))
                        Text(
                            "OR",
                            modifier = Modifier.padding(horizontal = 12.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )
                        HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFFE2E8F0))
                    }

                    // Secondary Focus: Different Email + OTP verification (zero admin involvement)
                    if (!showEmailOtp) {
                        OutlinedButton(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
                            onClick = {
                                showEmailOtp = true
                                statusMessage = null
                                infoMessage = null
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Email,
                                contentDescription = null,
                                tint = Color(0xFF475569),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Sign in with email",
                                color = Color(0xFF334155),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Verify email with a 6-digit code",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF0F172A)
                            )
                            OutlinedTextField(
                                value = otpEmail,
                                onValueChange = { otpEmail = it; statusMessage = null },
                                label = { Text("Email address") },
                                enabled = !otpSent && !isOtpLoading,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (!otpSent) {
                                OutlinedTextField(
                                    value = otpFullName,
                                    onValueChange = { otpFullName = it },
                                    label = { Text("Full Name (for new account)") },
                                    enabled = !isOtpLoading,
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    enabled = !isOtpLoading && otpEmail.contains("@"),
                                    onClick = {
                                        if (mobileNumber.count { it.isDigit() } < 10) {
                                            statusMessage = "Please enter your valid 10-digit mobile number first."
                                            return@Button
                                        }
                                        if (!consentChecked) {
                                            statusMessage = "Please accept the tracking consent checkbox above first."
                                            return@Button
                                        }
                                        scope.launch {
                                            isOtpLoading = true
                                            statusMessage = null
                                            infoMessage = null
                                            runCatching {
                                                WorkforceApi.create(tokenStore).requestEmailOtp(
                                                    EmailOtpRequest(email = otpEmail.trim())
                                                )
                                            }.onSuccess {
                                                otpSent = true
                                                infoMessage = "6-digit verification code sent to ${otpEmail.trim()}."
                                            }.onFailure { err ->
                                                statusMessage = extractFriendlyHttpError(err, "Could not send code")
                                            }
                                            isOtpLoading = false
                                        }
                                    }
                                ) {
                                    if (isOtpLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Sending code...")
                                    } else {
                                        Text("Send Verification Code")
                                    }
                                }
                            } else {
                                OutlinedTextField(
                                    value = otpCode,
                                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) otpCode = it },
                                    label = { Text("6-digit verification code") },
                                    enabled = !isOtpLoading,
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    enabled = !isOtpLoading && otpCode.length == 6,
                                    onClick = {
                                        if (mobileNumber.count { it.isDigit() } < 10) {
                                            statusMessage = "Please enter your valid 10-digit mobile number first."
                                            return@Button
                                        }
                                        if (!consentChecked) {
                                            statusMessage = "Please accept the tracking consent checkbox above first."
                                            return@Button
                                        }
                                        scope.launch {
                                            isOtpLoading = true
                                            statusMessage = null
                                            infoMessage = null
                                            runCatching {
                                                val api = WorkforceApi.create(tokenStore)
                                                val diag = DeviceDiagnosticsHelper.collect(context)
                                                val fp = tokenStore.getOrCreateDeviceFingerprint()
                                                val tokens = api.verifyEmailOtp(
                                                    EmailOtpVerifyRequest(
                                                        email = otpEmail.trim(),
                                                        otp = otpCode.trim(),
                                                        fullName = otpFullName.trim().ifBlank { null },
                                                        phone = mobileNumber.trim().ifBlank { null },
                                                        phoneVerificationToken = verifiedPhoneToken,
                                                        consentAccepted = true,
                                                        deviceFingerprint = fp,
                                                        manufacturer = diag.manufacturer,
                                                        model = diag.model,
                                                        androidVersion = diag.androidVersion,
                                                        sdkInt = diag.sdkInt
                                                    )
                                                )
                                                tokenStore.saveSession(tokens)
                                                tokenStore.consentAccepted = true
                                            }.onSuccess {
                                                tokenStore.clearPendingApproval()
                                                onAuthenticated()
                                            }.onFailure { err ->
                                                val pending = extractPendingApproval(err)
                                                if (pending != null) {
                                                    tokenStore.savePendingApproval(pending.token, pending.email, pending.fullName, pending.phone)
                                                    onPendingApproval()
                                                } else {
                                                    statusMessage = extractFriendlyHttpError(err, "Code verification failed")
                                                }
                                            }
                                            isOtpLoading = false
                                        }
                                    }
                                ) {
                                    if (isOtpLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Verifying...")
                                    } else {
                                        Text("Verify & Sign In")
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(
                                        enabled = !isOtpLoading,
                                        onClick = {
                                            otpSent = false
                                            otpCode = ""
                                            infoMessage = null
                                            statusMessage = null
                                        }
                                    ) { Text("Change email") }
                                    TextButton(
                                        enabled = !isOtpLoading,
                                        onClick = {
                                            scope.launch {
                                                isOtpLoading = true
                                                statusMessage = null
                                                runCatching {
                                                    WorkforceApi.create(tokenStore).requestEmailOtp(
                                                        EmailOtpRequest(email = otpEmail.trim())
                                                    )
                                                }.onSuccess {
                                                    infoMessage = "New code sent to ${otpEmail.trim()}."
                                                }.onFailure { err ->
                                                    statusMessage = extractFriendlyHttpError(err, "Resend failed")
                                                }
                                                isOtpLoading = false
                                            }
                                        }
                                    ) { Text("Resend code") }
                                }
                            }
                        }
                    }

                    infoMessage?.let {
                        Text(
                            it,
                            color = StatusLiveGreen,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    statusMessage?.let {
                        Text(
                            it,
                            color = StatusRiskRed,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            DeveloperCreditFooter()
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
    var history by remember { mutableStateOf<List<DailyVisitSummary>>(emptyList()) }
    var historyLoading by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var diagState by remember { mutableStateOf(DeviceDiagnosticsHelper.collect(context)) }
    var showRequirementsPopup by remember { mutableStateOf(false) }
    var devModeBlocked by remember { mutableStateOf(diagState.developerOptionsEnabled) }
    var mockPopupMessage by remember { mutableStateOf<String?>(null) }
    var revokedPopup by remember { mutableStateOf(false) }
    var simAlertMessage by remember { mutableStateOf<String?>(null) }
    var simAlertReported by remember { mutableStateOf(false) }
    var confirmSelfDelete by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var isStartingShift by remember { mutableStateOf(false) }
    var isEndingShift by remember { mutableStateOf(false) }

    fun evaluateSimIntegrity(bindIfEmpty: Boolean): Boolean {
        val sim = SimBindingHelper.read(context)
        if (!sim.permissionGranted) return true
        val bound = tokenStore.boundSimSignature
        if (!sim.hasActiveSim) {
            simAlertMessage = "No SIM card detected in this phone. Insert your registered SIM card to resume tracking.\n\nএই ফোনে কোনো সিম কার্ড পাওয়া যায়নি। ট্র্যাকিং চালু রাখতে আপনার নিবন্ধিত সিম কার্ডটি প্রবেশ করান।"
            if (!simAlertReported) {
                simAlertReported = true
                tokenStore.deviceId?.let { devId ->
                    scope.launch {
                        runCatching {
                            val d = DeviceDiagnosticsHelper.collect(context)
                            WorkforceApi.create(tokenStore).updateDiagnostics(
                                devId,
                                DeviceDiagnosticsRequest(
                                    gpsEnabled = d.gpsEnabled,
                                    locationPermissionGranted = d.fineLocationGranted && d.backgroundLocationGranted,
                                    backgroundPermissionGranted = d.backgroundLocationGranted,
                                    batteryOptimizationIgnored = d.batteryOptimizationIgnored,
                                    batteryPercent = d.batteryPercent,
                                    isCharging = d.isCharging,
                                    networkType = d.networkType,
                                    isRootedReported = d.isRootedIndicator,
                                    manufacturer = d.manufacturer,
                                    androidVersion = d.androidVersion,
                                    simPresent = false,
                                    simChanged = false,
                                    simSummary = sim.summary
                                )
                            )
                        }
                    }
                }
            }
            LocationTrackingService.stop(context)
            return false
        }
        if (bound.isNullOrBlank()) {
            if (bindIfEmpty && sim.signature.isNotBlank()) {
                tokenStore.boundSimSignature = sim.signature
                tokenStore.boundSimSummary = sim.summary
            }
            return true
        }
        if (sim.signature.isNotBlank() && sim.signature != bound) {
            simAlertMessage = "SIM card changed (${sim.summary}). Tracking is locked until verified by your administrator.\n\nসিম কার্ড পরিবর্তন হয়েছে (${sim.summary})। অ্যাডমিন যাচাই না করা পর্যন্ত ট্র্যাকিং বন্ধ থাকবে।"
            if (!simAlertReported) {
                simAlertReported = true
                tokenStore.deviceId?.let { devId ->
                    scope.launch {
                        runCatching {
                            val d = DeviceDiagnosticsHelper.collect(context)
                            WorkforceApi.create(tokenStore).updateDiagnostics(
                                devId,
                                DeviceDiagnosticsRequest(
                                    gpsEnabled = d.gpsEnabled,
                                    locationPermissionGranted = d.fineLocationGranted && d.backgroundLocationGranted,
                                    backgroundPermissionGranted = d.backgroundLocationGranted,
                                    batteryOptimizationIgnored = d.batteryOptimizationIgnored,
                                    batteryPercent = d.batteryPercent,
                                    isCharging = d.isCharging,
                                    networkType = d.networkType,
                                    isRootedReported = d.isRootedIndicator,
                                    manufacturer = d.manufacturer,
                                    androidVersion = d.androidVersion,
                                    simPresent = true,
                                    simChanged = true,
                                    simSummary = sim.summary
                                )
                            )
                        }
                    }
                }
            }
            LocationTrackingService.stop(context)
            return false
        }
        simAlertMessage = null
        simAlertReported = false
        return true
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val fresh = DeviceDiagnosticsHelper.collect(context)
                diagState = fresh
                devModeBlocked = fresh.developerOptionsEnabled
                val simOk = evaluateSimIntegrity(bindIfEmpty = false)
                val ok = simOk && fresh.fineLocationGranted &&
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

    // Automatically request location + phone (SIM carrier/swap check) + notification permissions on first open
    LaunchedEffect(Unit) {
        val diag = DeviceDiagnosticsHelper.collect(context)
        val sim = SimBindingHelper.read(context)
        val perms = mutableListOf<String>()
        if (!diag.fineLocationGranted) {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
            perms.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (!sim.permissionGranted) {
            perms.add(Manifest.permission.READ_PHONE_STATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !diag.fineLocationGranted) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.isNotEmpty()) {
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
            val simOk = evaluateSimIntegrity(bindIfEmpty = false)
            val ok = simOk && fresh.fineLocationGranted &&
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
                historyLoading = true
                runCatching {
                    val raw = api.getLocationHistory(uid, days = 30)
                    val fences = runCatching { api.listGeofences() }.getOrDefault(emptyList())
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        HistorySummarizer.summarize(context, raw, fences)
                    }
                }.onSuccess { history = it }
                historyLoading = false
            }
        }
    }

    val showOverlay = devModeBlocked || revokedPopup || mockPopupMessage != null || simAlertMessage != null || confirmSelfDelete || showRequirementsPopup
    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        modifier = if (showOverlay) Modifier.fillMaxSize().blur(12.dp) else Modifier.fillMaxSize(),
        containerColor = Color(0xFFF8FAFC),
        topBar = {
            Column {
                TopAppBar(
                    colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color(0xFF0F172A)
                    ),
                    title = {
                        Text(
                            when (tab) {
                                0 -> tokenStore.userName ?: "Shift"
                                1 -> "Diagnostics"
                                2 -> "History"
                                else -> "Privacy"
                            },
                            maxLines = 1,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF0F172A)
                        )
                    },
                    actions = {
                        TextButton(onClick = {
                            LocationTrackingService.stop(context)
                            tokenStore.boundSimSignature = null
                            tokenStore.boundSimSummary = null
                            onLogout()
                        }) { Text("Sign Out", color = Color(0xFF0F766E), fontWeight = FontWeight.Medium) }
                    }
                )
                HorizontalDivider(color = Color(0xFFE2E8F0))
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = Color(0xFFE2E8F0))
                NavigationBar(containerColor = Color.White) {
                    val navColors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF0F766E),
                        selectedTextColor = Color(0xFF0F766E),
                        indicatorColor = Color(0xFFECFDF5),
                        unselectedIconColor = Color(0xFF64748B),
                        unselectedTextColor = Color(0xFF64748B)
                    )
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        colors = navColors,
                        icon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                        label = { Text("Shift") }
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        colors = navColors,
                        icon = { Icon(Icons.Default.BatteryChargingFull, contentDescription = null) },
                        label = { Text("Diagnostics") }
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        colors = navColors,
                        icon = { Icon(Icons.Default.History, contentDescription = null) },
                        label = { Text("History") }
                    )
                    NavigationBarItem(
                        selected = tab == 3,
                        onClick = { tab = 3 },
                        colors = navColors,
                        icon = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
                        label = { Text("Privacy") }
                    )
                }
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
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Location Tracking",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF0F172A)
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (trackingState.isTracking) Color(0xFFECFDF5) else Color(0xFFF1F5F9),
                                border = BorderStroke(
                                    1.dp,
                                    if (trackingState.isTracking) Color(0xFFA7F3D0) else Color(0xFFE2E8F0)
                                )
                            ) {
                                Text(
                                    if (trackingState.isTracking) "ACTIVE" else "OFF SHIFT",
                                    color = if (trackingState.isTracking) Color(0xFF0F766E) else Color(0xFF475569),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        HorizontalDivider(color = Color(0xFFF1F5F9))
                        val rawSync = trackingState.lastSyncTime ?: tokenStore.lastSyncIso
                        val syncDisplay = formatIsoLocalShort(rawSync)
                        val coordsDisplay = trackingState.lastLatitude?.let { lat ->
                            "${"%.5f".format(lat)}, ${"%.5f".format(trackingState.lastLongitude ?: 0.0)}"
                        } ?: "Waiting for GPS"
                        val accDisplay = trackingState.lastAccuracyMeters?.let { "±${it.toInt()} m" } ?: "—"
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("LAST SYNC", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(syncDisplay, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("ACCURACY", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(accDisplay, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("COORDINATES", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(coordsDisplay, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("SYNC STATUS", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                val syncStatusText = when {
                                    trackingState.lastError != null -> "Delayed"
                                    trackingState.isTracking -> "Synced"
                                    else -> "Idle"
                                }
                                Text(
                                    syncStatusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (trackingState.lastError == null && trackingState.isTracking) Color(0xFF0F766E) else Color(0xFF334155)
                                )
                            }
                        }
                        trackingState.lastError?.let {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF8FAFC),
                                border = BorderStroke(1.dp, Color(0xFFCBD5E1))
                            ) {
                                Text(
                                    it,
                                    color = Color(0xFF334155),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }

                // Compact Device & Readiness Card (minimalist mono green & white)
                val shiftSim = remember(diagState, activeShiftId) { SimBindingHelper.read(context) }
                val mfg = diagState.manufacturer.trim()
                val mdl = diagState.model.trim()
                val cleanDevice = when {
                    mfg.isBlank() && mdl.isBlank() -> "Unknown"
                    mdl.startsWith(mfg, ignoreCase = true) -> mdl
                    else -> "$mfg $mdl".trim()
                }
                val setupReady = diagState.fineLocationGranted &&
                    diagState.backgroundLocationGranted &&
                    diagState.gpsEnabled &&
                    diagState.batteryOptimizationIgnored &&
                    !diagState.developerOptionsEnabled
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Device & Status",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF0F172A)
                        )
                        HorizontalDivider(color = Color(0xFFF1F5F9))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("DEVICE", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(cleanDevice, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("ANDROID", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(diagState.androidVersion, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("BATTERY", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(
                                    "${diagState.batteryPercent}%${if (diagState.isCharging == true) " (Charging)" else ""}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF0F172A)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("NETWORK", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(diagState.networkType, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color(0xFF0F172A))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("SIM", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(
                                    if (shiftSim.permissionGranted && shiftSim.summary.isNotBlank()) shiftSim.summary else "Pending",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF0F172A)
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("GPS & SETUP", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                                Text(
                                    if (setupReady) "Ready" else "Action needed",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (setupReady) Color(0xFF0F766E) else Color(0xFF475569)
                                )
                            }
                        }
                    }
                }
                statusBanner?.let {
                    Text(it, color = Color(0xFF334155), style = MaterialTheme.typography.bodySmall)
                }

                if (activeShiftId == null) {
                    Button(
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        enabled = !isStartingShift,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0F766E),
                            contentColor = Color.White
                        ),
                        onClick = {
                            if (isStartingShift) return@Button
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
                            if (!evaluateSimIntegrity(bindIfEmpty = true)) {
                                return@Button
                            }

                            scope.launch {
                                isStartingShift = true
                                runCatching {
                                    val api = WorkforceApi.create(tokenStore)
                                    api.startShift(ShiftStartRequest(deviceId = tokenStore.deviceId))
                                }.onSuccess { shift ->
                                    activeShiftId = shift.id
                                    tokenStore.activeShiftId = shift.id
                                    statusBanner = null
                                    LocationTrackingService.start(context)
                                }.onFailure { err ->
                                    statusBanner = "Could not start shift: ${friendlyApiError(err)}"
                                }
                                isStartingShift = false
                            }
                        }
                    ) {
                        if (isStartingShift) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Starting shift...")
                        } else {
                            Text(
                                if (allShiftRequirementsMet) "Start Shift" else "Complete Setup to Start",
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                } else {
                    Button(
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        enabled = !isEndingShift,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0F766E),
                            contentColor = Color.White
                        ),
                        onClick = {
                            if (isEndingShift) return@Button
                            scope.launch {
                                isEndingShift = true
                                runCatching {
                                    val api = WorkforceApi.create(tokenStore)
                                    api.endShift(ShiftEndRequest())
                                }.onSuccess {
                                    activeShiftId = null
                                    tokenStore.activeShiftId = null
                                    statusBanner = null
                                    LocationTrackingService.stop(context)
                                }.onFailure { err ->
                                    statusBanner = "Could not end shift: ${friendlyApiError(err)}"
                                }
                                isEndingShift = false
                            }
                        }
                    ) {
                        if (isEndingShift) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Ending shift...")
                        } else {
                            Text("End Shift", fontWeight = FontWeight.Medium)
                        }
                    }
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
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Device: ${diag.manufacturer} ${diag.model} (Android ${diag.androidVersion})")
                            Text("GPS / Location Services: ${if (diag.gpsEnabled) "Enabled" else "DISABLED"}")
                            Text("Fine Location Permission: ${if (diag.fineLocationGranted) "Granted" else "MISSING"}")
                            Text("Background Permission: ${if (diag.backgroundLocationGranted) "Granted" else "MISSING"}")
                            Text("Battery Optimization Ignored: ${if (diag.batteryOptimizationIgnored) "Yes" else "No (may delay updates)"}")
                            Text(
                                "Developer Options: ${if (diag.developerOptionsEnabled) "ON (must be turned OFF)" else "OFF (OK)"}",
                                color = if (diag.developerOptionsEnabled) Color(0xFF334155) else Color(0xFF0F766E)
                            )
                            Text("Battery: ${diag.batteryPercent ?: "N/A"}% ${if (diag.isCharging == true) "(Charging)" else ""}")
                            Text("Network: ${diag.networkType}")
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                    ) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Location History (Last 30 Days)", style = MaterialTheme.typography.titleLarge)
                        Text("গত ৩০ দিনের লোকেশন হিস্ট্রি", style = MaterialTheme.typography.titleLarge, color = Color(0xFF475569))
                    }
                }
                when {
                    historyLoading -> item {
                        Row(
                            modifier = Modifier.padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Loading 30-day history...")
                        }
                    }
                    history.isEmpty() -> item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("No recorded pings in the last 30 days. Location pings are stored only during active shifts.")
                            Text("গত ৩০ দিনে কোনো লোকেশন রেকর্ড নেই। শুধুমাত্র চালু শিফটের সময় লোকেশন সংরক্ষিত হয়।", color = Color(0xFF475569))
                        }
                    }
                    else -> {
                        item {
                            Text(
                                "${history.size} location stop(s) in the last 30 days",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF64748B)
                            )
                        }
                        items(history) { visit ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(visit.placeName, fontWeight = FontWeight.SemiBold)
                                        Text(visit.dayLabel, style = MaterialTheme.typography.bodySmall, color = Color(0xFF0F766E), fontWeight = FontWeight.Medium)
                                    }
                                    Text(
                                        "${visit.timeRange} • ${"%.5f".format(visit.latitude)}, ${"%.5f".format(visit.longitude)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF475569)
                                    )
                                }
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
                Text("গোপনীয়তা ও স্বচ্ছতা", style = MaterialTheme.typography.titleLarge, color = Color(0xFF475569))
                Spacer(Modifier.height(2.dp))
                Text("• Tracking operates ONLY during an authorized active work shift that you explicitly start.")
                Text("• শুধুমাত্র আপনি নিজে শিফট শুরু করার পর ডিউটি চলাকালীন লোকেশন ট্র্যাকিং চালু থাকে।", color = Color(0xFF475569))
                Text("• A persistent visible notification remains shown while location tracking is active.")
                Text("• লোকেশন ট্র্যাকিং চালু থাকাকালীন সবসময় একটি দৃশ্যমান বিজ্ঞপ্তি (নোটিফিকেশন) দেখানো হয়।", color = Color(0xFF475569))
                Text("• KarmDrishti never collects camera, microphone, contacts, SMS, call logs, or personal files.")
                Text("• KarmDrishti কখনোই আপনার ক্যামেরা, মাইক্রোফোন, কন্টাক্ট, SMS, কল লগ বা ব্যক্তিগত ফাইল সংগ্রহ করে না।", color = Color(0xFF475569))
                Text("• All location history is retained until deleted by your organization administrator.")
                Text("• আপনার প্রতিষ্ঠানের অ্যাডমিন ডিলিট না করা পর্যন্ত লোকেশন হিস্ট্রি সংরক্ষিত থাকে।", color = Color(0xFF475569))
                Text("• Integrity warnings (mock location, root indicators, teleportation) are treated as security signals, not absolute proof.")
                Text("• নিরাপত্তা সতর্কতাগুলি (মক লোকেশন ইত্যাদি) শুধুমাত্র সুরক্ষা সংকেত হিসেবে বিবেচিত হয়।", color = Color(0xFF475569))
                Spacer(Modifier.height(8.dp))
                Text("Support / সহায়তা", style = MaterialTheme.typography.titleMedium)
                Text("Contact your organization administrator for shift adjustments, device replacement, or account issues.")
                Text("শিফট পরিবর্তন, ফোন পরিবর্তন বা অ্যাকাউন্ট সমস্যার জন্য আপনার অ্যাডমিনের সাথে যোগাযোগ করুন।", color = Color(0xFF475569))
                Spacer(Modifier.height(12.dp))
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isDeletingAccount,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                    onClick = { confirmSelfDelete = true }
                ) {
                    Text(if (isDeletingAccount) "Deleting..." else "Delete Account / অ্যাকাউন্ট মুছে ফেলুন")
                }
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
                        simAlertMessage != null -> {
                            Text("SIM Verification Failed", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = StatusRiskRed)
                            Text(simAlertMessage ?: "SIM card changed or removed.")
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                                onClick = {
                                    evaluateSimIntegrity(bindIfEmpty = false)
                                }
                            ) { Text("Recheck SIM") }
                        }
                        confirmSelfDelete -> {
                            Text("Delete Account?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = StatusRiskRed)
                            Text("This permanently deletes your account, shifts, and device binding. You can create a fresh account with the same Gmail (subject to admin approval).")
                            Text("এতে আপনার অ্যাকাউন্ট, শিফট ও ডিভাইস বাইন্ডিং স্থায়ীভাবে মুছে যাবে। পরে একই Gmail দিয়ে নতুন অ্যাকাউন্ট খুলতে পারবেন (অ্যাডমিন অনুমোদন সাপেক্ষে)।", style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569))
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isDeletingAccount,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusRiskRed),
                                onClick = {
                                    isDeletingAccount = true
                                    scope.launch {
                                        runCatching {
                                            LocationTrackingService.stop(context)
                                            WorkforceApi.create(tokenStore).deleteMyAccount()
                                        }.onSuccess {
                                            tokenStore.boundSimSignature = null
                                            tokenStore.boundSimSummary = null
                                            tokenStore.deviceId = null
                                            tokenStore.clearSession()
                                            confirmSelfDelete = false
                                            onLogout()
                                        }.onFailure { err ->
                                            statusBanner = "Delete failed: ${friendlyApiError(err)}"
                                            confirmSelfDelete = false
                                        }
                                        isDeletingAccount = false
                                    }
                                }
                            ) { Text(if (isDeletingAccount) "Deleting..." else "Confirm Delete") }
                            OutlinedButton(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isDeletingAccount,
                                onClick = { confirmSelfDelete = false }
                            ) { Text("Cancel") }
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
                                "শিফট শুরুর আগে নিচের অনুমতিগুলি চালু করুন:",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF475569)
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
                                Text(
                                    "সঠিক লোকেশন অনুমতি চালু করুন (Precise Location)।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF475569)
                                )
                                if (!diagState.fineLocationGranted) {
                                    Button(
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            val perms = mutableListOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                                Manifest.permission.READ_PHONE_STATE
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
                                    Text(
                                        "অ্যাপ ইনফো → Permissions → Location → 'Allow all the time' নির্বাচন করুন এবং 'Use precise location' চালু রাখুন।",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF475569)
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
                                Text(
                                    "ফোনের GPS / Location চালু রাখুন।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF475569)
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
                                Text(
                                    "ব্যাটারি অপ্টিমাইজেশন বন্ধ রাখুন (Unrestricted) যাতে অ্যাপ ব্যাকগ্রাউন্ডে বন্ধ না হয়।",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF475569)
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


private fun formatIsoLocalShort(iso: String?): String {
    if (iso.isNullOrBlank()) return "Not yet synced"
    return runCatching {
        val instant = java.time.OffsetDateTime.parse(iso).toInstant()
        val local = instant.atZone(java.time.ZoneId.systemDefault())
        java.time.format.DateTimeFormatter.ofPattern("dd MMM, hh:mm a", java.util.Locale.ENGLISH).format(local)
    }.getOrElse {
        iso.take(19).replace("T", " ")
    }
}