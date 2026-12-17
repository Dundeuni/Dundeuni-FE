package com.dundueni.app.feature.mypage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthStorageException
import com.dundueni.app.data.auth.SessionFailure
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.SessionRequestResult
import com.dundueni.app.data.repository.AuthUser
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import com.dundueni.app.feature.history.HistoryRecord
import com.dundueni.app.feature.history.HistoryStore
import com.dundueni.app.feature.history.toHistoryRecord
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.feature.phone.PhoneInputValidator
import com.dundueni.app.feature.settings.readFamilyContacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private const val HISTORY_LIMIT = 100

@Composable
internal fun MyPageRoute(
    onBack: () -> Unit,
    onLogin: () -> Unit,
    onUpgrade: () -> Unit,
    onNavigationSelected: (HomeDestination) -> Unit,
    onSignedOut: () -> Unit,
    onWithdrawalConfirmed: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sessionStore = remember(context) { AuthSessionRuntime.store(context) }
    val settings = remember(context) {
        context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
    fun readSession() = sessionStore.readForRestore()?.takeIf { it.source == AuthSessionSource.BACKEND || it.isValid() }

    val unauthorizedRevision by AuthSessionRuntime.unauthorizedRevision.collectAsStateWithLifecycle()
    val sessionRevision = AuthSessionRuntime.sessionRevision.collectAsStateWithLifecycle().value
    var session by remember(sessionStore, sessionRevision, unauthorizedRevision) {
        mutableStateOf(try {
            readSession()
        } catch (_: AuthStorageException) {
            null
        })
    }
    var today by remember { mutableStateOf(startOfToday()) }
    var resumeRevision by remember { mutableIntStateOf(0) }
    var localRevision by remember { mutableIntStateOf(0) }
    var inspectionRevision by remember { mutableIntStateOf(0) }

    DisposableEffect(context, lifecycle) {
        val sources = listOf(
            settings,
            context.getSharedPreferences(HistoryStore.PREFERENCES_NAME, Context.MODE_PRIVATE),
            context.getSharedPreferences(BasicInspectionQuota.PREFERENCES_NAME, Context.MODE_PRIVATE),
        )
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, _ ->
            localRevision++
            if (source != settings) inspectionRevision++
        }
        sources.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
        val clock = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                today = startOfToday()
            }
        }
        val clockChanges = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, clock, clockChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                today = startOfToday()
                resumeRevision++
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(clock)
            sources.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        }
    }

    LaunchedEffect(resumeRevision, unauthorizedRevision, sessionRevision) {
        try {
            session = readSession()
        } catch (_: AuthStorageException) {
            // Keep the current profile while storage is temporarily unavailable.
        }
    }

    val date = today.toLocalDate()
    val firstDate = date.withDayOfMonth(1)
    val startMillis = firstDate.atStartOfDay(today.zone).toInstant().toEpochMilli()
    val endMillis = date.plusDays(1).atStartOfDay(today.zone).toInstant().toEpochMilli()
    val period = startMillis until endMillis
    val backendSession = session?.takeIf { it.source == AuthSessionSource.BACKEND }
    val userId = backendSession?.userId
    var localStats by remember(sessionRevision, userId, period) { mutableStateOf<LocalStats?>(null) }
    LaunchedEffect(sessionRevision, userId, period, resumeRevision, localRevision) {
        val requestRevision = sessionRevision
        val loaded = withContext(Dispatchers.IO) {
            val contacts = runCatching { userId?.let { AccountPreferences(context, it).readFamilyContacts() } }.getOrNull()
            LocalStats(
                familyCount = guardianCount(contacts),
                quotaUsage = userId?.takeIf(String::isNotBlank)?.let { BasicInspectionQuota(context, it).usage() },
            )
        }
        if (AuthSessionRuntime.sessionRevision.value == requestRevision) localStats = loaded
    }
    val scope = rememberCoroutineScope()
    val profileOwner = backendSession?.localId
    var user by remember(profileOwner) { mutableStateOf<AuthUser?>(null) }
    var profileLoading by remember(profileOwner) { mutableStateOf(false) }
    var profileFailure by remember(profileOwner) { mutableStateOf<SessionFailure?>(null) }
    var profileRetry by remember { mutableIntStateOf(0) }
    var loggingOut by remember { mutableStateOf(false) }
    var logoutFailure by remember(sessionRevision) { mutableStateOf<SessionFailure?>(null) }

    LaunchedEffect(profileOwner, resumeRevision, profileRetry, loggingOut, logoutFailure) {
        profileFailure = null
        if (loggingOut || logoutFailure != null) {
            profileLoading = false
            return@LaunchedEffect
        }
        profileLoading = backendSession != null
        if (backendSession == null) {
            user = null
            return@LaunchedEffect
        }
        val result = AuthSessionRuntime.me(context, backendSession)
        when (result) {
            is SessionRequestResult.Complete -> {
                if (AuthSessionRuntime.isOwner(context, backendSession.localId)) user = result.data
            }
            is SessionRequestResult.Retry -> {
                if (result.reason == SessionFailure.STORAGE ||
                    AuthSessionRuntime.isOwner(context, backendSession.localId)
                ) profileFailure = result.reason
            }
            SessionRequestResult.SignedOut -> {
                if (AuthSessionRuntime.isSignedOut(context)) {
                    user = null
                    session = null
                }
            }
        }
        profileLoading = false
    }

    val requestLogout: () -> Unit = {
        if (!loggingOut && backendSession != null) {
            loggingOut = true
            logoutFailure = null
            profileFailure = null
            scope.launch {
                try {
                    when (val result = AuthSessionRuntime.logout(context, backendSession)) {
                        is SessionRequestResult.Complete, SessionRequestResult.SignedOut -> {
                            if (AuthSessionRuntime.isSignedOut(context)) {
                                user = null
                                session = null
                                onSignedOut()
                            }
                        }
                        is SessionRequestResult.Retry -> {
                            if (result.reason == SessionFailure.STORAGE ||
                                AuthSessionRuntime.isOwner(context, backendSession.localId)
                            ) logoutFailure = result.reason
                        }
                    }
                } finally {
                    loggingOut = false
                }
            }
        }
    }

    var inspections by remember(sessionRevision, backendSession?.localId, period, resumeRevision, inspectionRevision) {
        mutableStateOf<Int?>(null)
    }
    LaunchedEffect(sessionRevision, backendSession?.localId, resumeRevision, inspectionRevision, period, loggingOut, logoutFailure) {
        if (!loggingOut && logoutFailure == null && backendSession != null && BuildConfig.ANALYSIS_API_MODE.trim().equals("REAL", ignoreCase = true)) {
            val requestRevision = sessionRevision
            val count = try {
                withContext(Dispatchers.IO) {
                    val page = AnalysisFlowDependencies.createHistoryRepository(context, backendSession.localId)
                        .list(limit = HISTORY_LIMIT)
                    monthlyCompletedCount(page.items.map { it.toHistoryRecord() }, page.hasNext, period)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (AuthSessionRuntime.sessionRevision.value == requestRevision) inspections = count
        }
    }

    MyPageScreen(
        signedIn = session != null,
        nickname = user?.nickname ?: backendSession?.nickname,
        email = user.let { if (it == null) backendSession?.email else it.email },
        firstDate = firstDate,
        today = date,
        inspections = inspections,
        familyCount = localStats?.familyCount,
        quotaUsage = localStats?.quotaUsage,
        onBack = onBack,
        onLogin = onLogin,
        onLogoutConfirmed = requestLogout,
        profileLoading = profileLoading,
        profileFailure = profileFailure?.message,
        onRetryProfile = { profileRetry++ },
        loggingOut = loggingOut,
        logoutFailure = logoutFailure?.message,
        onWithdrawalConfirmed = onWithdrawalConfirmed,
        onUpgrade = onUpgrade,
        onNavigationSelected = onNavigationSelected,
    )
}

internal fun monthlyCompletedCount(records: List<HistoryRecord>, hasNext: Boolean, period: LongRange): Int? {
    // The history API sorts by createdAt descending. An older row proves the month is covered.
    if (hasNext && (records.lastOrNull()?.savedAt?.let { it >= period.first } != false ||
            records.zipWithNext().any { (newer, older) -> newer.savedAt < older.savedAt })) return null
    if (records.distinctBy(HistoryRecord::id).size != records.size) return null
    return records.count { it.status == "COMPLETED" && it.savedAt in period }
}

internal fun guardianCount(contacts: List<Pair<String, String>>?): Int? =
    contacts?.count { (_, phone) -> PhoneInputValidator.normalize(phone) != null }?.takeIf { it > 0 }

private fun startOfToday(): ZonedDateTime = ZonedDateTime.now().truncatedTo(ChronoUnit.DAYS)

private data class LocalStats(
    val familyCount: Int?,
    val quotaUsage: BasicInspectionQuota.Usage?,
)
