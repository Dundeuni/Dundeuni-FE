package com.dundueni.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.dundueni.app.feature.analysis.bindInspectionOwner
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import com.dundueni.app.feature.auth.LoginActivity
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.data.auth.AuthDependencies
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.SessionFailure
import com.dundueni.app.data.auth.SessionRestoreResult
import com.dundueni.app.feature.capture.MediaProjectionService
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.FamilyRepository
import com.dundueni.app.feature.familyshare.FamilyShareRoute
import com.dundueni.app.feature.home.HomeDestination
import com.dundueni.app.feature.home.HomeScreen
import com.dundueni.app.feature.home.NotificationsScreen
import com.dundueni.app.feature.mypage.MyPageRoute
import com.dundueni.app.feature.history.HistoryActivity
import com.dundueni.app.feature.photopicker.PhotoPickerActivity
import com.dundueni.app.feature.textinput.TextInputActivity
import com.dundueni.app.feature.phone.PhoneInputActivity
import com.dundueni.app.feature.payment.PaymentActivity
import com.dundueni.app.feature.settings.HistoryDeletionViewModel
import com.dundueni.app.feature.settings.SettingsScreen
import com.dundueni.app.feature.onboarding.OnboardingScreen
import com.dundueni.app.feature.onboarding.OnboardingStep
import com.dundueni.app.feature.payment.showLimitIfExhausted
import com.dundueni.app.ui.theme.LocalEasyMode
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.PageBackground
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_HOME = "com.dundueni.app.extra.OPEN_HOME"
        const val EXTRA_OPEN_SETTINGS = "com.dundueni.app.extra.OPEN_SETTINGS"
        const val EXTRA_OPEN_MY_PAGE = "com.dundueni.app.extra.OPEN_MY_PAGE"
        const val EXTRA_OPEN_FAMILY_SHARE = "com.dundueni.app.extra.OPEN_FAMILY_SHARE"
        private const val STATE_DESTINATION = "main_destination"
        private const val ONBOARDING_PREFERENCES = "dundueni_onboarding"
        private const val ONBOARDING_COMPLETED = "completed"
        private const val INTRO_COMPLETED = "intro_completed"
        private const val STATE_ONBOARDING_STEP = "onboarding_step"
        private const val STATE_ONBOARDING_OWNER = "onboarding_owner"
        private const val STATE_ONBOARDING_EASY_MODE = "onboarding_easy_mode"
        private const val STATE_OVERLAY_ACTION = "overlay_action"
        private const val STATE_OVERLAY_OWNER = "overlay_owner"
        private const val STATE_OVERLAY_RETURNED = "overlay_returned"
    }

    private val historyDeletion by viewModels<HistoryDeletionViewModel>()
    private var floatingButtonEnabled by mutableStateOf(false)
    private var currentDestination by mutableStateOf(HomeDestination.HOME)
    private var onboardingStep by mutableStateOf<OnboardingStep?>(null)
    private var onboardingEasyMode by mutableStateOf(false)
    private var restoredOnboardingOwner: String? = null
    private val onboardingPreferences by lazy { getSharedPreferences(ONBOARDING_PREFERENCES, MODE_PRIVATE) }
    private var pendingOverlayAction: OverlayAction? = null
    private var pendingOverlayOwner: String? = null
    private var overlaySettingsReturned = false
    private val floatingPreferences by lazy {
        getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, MODE_PRIVATE)
    }
    private val floatingPreferenceListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == FloatingButtonPreferences.KEY_ENABLED) syncFloatingButtonState()
    }
    private var lastUnauthorizedRevision = 0L
    private var redirectingToLogin by mutableStateOf(false)
    private var sessionCheck by mutableStateOf(SessionCheck.RESTORING)
    private var sessionFailure by mutableStateOf<SessionFailure?>(null)
    private var sessionInitialized = false
    private var restoredOwner: String? = null
    private val clockChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_TIME_CHANGED) {
                sessionCheck = SessionCheck.RESTORING
                retrySession.trySend(Unit)
            }
        }
    }
    private var nextSessionCheckAt: Long? = null
    private val retrySession = Channel<Unit>(Channel.CONFLATED)
    private fun familyRepository(owner: String?) =
        AuthDependencies.backendOrigin?.takeIf { owner != null }?.let { origin ->
            val appContext = applicationContext
            FamilyRepository(
                RetrofitClient(origin, AuthSessionRuntime.boundStore(appContext, owner), AuthSessionRuntime::onUnauthorized) { session, rejected ->
                    AuthSessionRuntime.inspectionSession(appContext, session, rejected)
                }.familyApiService,
            )
        }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (pendingOverlayAction != null) overlaySettingsReturned = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        ContextCompat.registerReceiver(this, clockChanges, IntentFilter(Intent.ACTION_TIME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        currentDestination = savedInstanceState?.getString(STATE_DESTINATION)?.let { name ->
            HomeDestination.entries.firstOrNull { it.name == name }
        }
            ?: requestedDestination(intent) ?: HomeDestination.HOME
        lastUnauthorizedRevision = AuthSessionRuntime.unauthorizedRevision.value
        onboardingStep = OnboardingStep.entries.firstOrNull { it.name == savedInstanceState?.getString(STATE_ONBOARDING_STEP) }
        restoredOnboardingOwner = savedInstanceState?.getString(STATE_ONBOARDING_OWNER)
        onboardingEasyMode = savedInstanceState?.getBoolean(STATE_ONBOARDING_EASY_MODE)
            ?: floatingPreferences.getBoolean(FloatingButtonPreferences.KEY_EASY_MODE, false)

        pendingOverlayAction = OverlayAction.entries.firstOrNull { it.name == savedInstanceState?.getString(STATE_OVERLAY_ACTION) }
        pendingOverlayOwner = savedInstanceState?.getString(STATE_OVERLAY_OWNER)
        overlaySettingsReturned = savedInstanceState?.getBoolean(STATE_OVERLAY_RETURNED) == true
        floatingPreferences.registerOnSharedPreferenceChangeListener(floatingPreferenceListener)

        setContent {
            DundueniFETheme {
                if (redirectingToLogin) return@DundueniFETheme
                if (sessionCheck != SessionCheck.READY) {
                    SessionRestoreContent(
                        restoring = sessionCheck == SessionCheck.RESTORING,
                        failure = sessionFailure,
                        onRetry = { retrySession.trySend(Unit) },
                        onLogin = ::redirectToLogin,
                    )
                    return@DundueniFETheme
                }
                val step = onboardingStep
                if (step != null) {
                    BackHandler(onBack = ::goBackInOnboarding)
                    OnboardingScreen(
                        step = step,
                        easyMode = onboardingEasyMode,
                        onModeSelected = { onboardingEasyMode = it },
                        onBack = ::goBackInOnboarding,
                        onPrimary = ::advanceOnboarding,
                        onSkip = when (step) {
                            OnboardingStep.SERVICE -> ::completeIntroduction
                            OnboardingStep.OVERLAY -> { { onboardingStep = OnboardingStep.CAPTURE_GUIDE } }
                            else -> null
                        },
                    )
                    return@DundueniFETheme
                }
                if (restoredOwner == null) return@DundueniFETheme

                val familyInviteRetry = remember(restoredOwner) { mutableLongStateOf(0L) }
                val easy = LocalEasyMode.current
                val navigate: (HomeDestination) -> Unit = navigate@{ destination ->
                    if (!AuthSessionRuntime.isOwner(this@MainActivity, restoredOwner)) return@navigate
                    when (destination) {
                        HomeDestination.HOME, HomeDestination.SETTINGS, HomeDestination.MY_SHELTER,
                        HomeDestination.FAMILY_SHARE ->
                            currentDestination = destination
                        HomeDestination.REPORT -> {
                            val fromFamilyShare = currentDestination == HomeDestination.FAMILY_SHARE
                            if (easy || currentDestination == HomeDestination.MY_SHELTER) {
                                currentDestination = HomeDestination.HOME
                            }
                            startActivity(Intent(this@MainActivity, HistoryActivity::class.java).bindInspectionOwner(this@MainActivity, restoredOwner).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                                putExtra(HistoryActivity.EXTRA_FROM_BOTTOM_NAVIGATION, true)
                                if (fromFamilyShare && !easy) {
                                    putExtra(HistoryActivity.EXTRA_FROM_FAMILY_SHARE, true)
                                }
                            })
                        }
                        HomeDestination.CONSULTATION -> showMessage("준비 중인 기능입니다")
                    }
                }
                if (currentDestination == HomeDestination.SETTINGS) {
                    SettingsScreen(navigate, restoredOwner, historyDeletion)
                } else if (currentDestination == HomeDestination.FAMILY_SHARE) {
                    val owner = restoredOwner
                    key(owner) {
                        FamilyShareRoute(
                            repository = remember { familyRepository(owner) },
                            viewerId = remember { AuthSessionRuntime.boundStore(applicationContext, owner).read()?.userId },
                            onBack = { navigate(HomeDestination.HOME) },
                            onViewPlans = { startActivity(PaymentActivity.createIntent(this@MainActivity)) },
                            onNavigationSelected = navigate,
                            inviteRetry = familyInviteRetry,
                        )
                    }
                } else if (currentDestination == HomeDestination.MY_SHELTER) {
                    val goHome = { navigate(HomeDestination.HOME) }
                    BackHandler(onBack = goHome)
                    MyPageRoute(
                        onBack = goHome,
                        onLogin = { startActivity(Intent(this@MainActivity, LoginActivity::class.java)) },
                        onUpgrade = { startActivity(PaymentActivity.createIntent(this@MainActivity)) },
                        onNavigationSelected = navigate,
                        onSignedOut = ::redirectToLogin,
                    )
                } else {
                    var showingNotifications by rememberSaveable(restoredOwner) { mutableStateOf(false) }
                    if (showingNotifications) {
                        val goBack = { showingNotifications = false }
                        BackHandler(onBack = goBack)
                        NotificationsScreen(onBack = goBack)
                    } else {
                        HomeScreen(
                            floatingButtonEnabled = floatingButtonEnabled,
                            onFloatingButtonChange = ::onFloatingButtonChange,
                            onScreenScan = ::requestScreenScan,
                            onImageScan = ::openPhotoPicker,
                            onTextScan = { startActivity(Intent(this@MainActivity, TextInputActivity::class.java).bindInspectionOwner(this@MainActivity, restoredOwner)) },
                            onPhoneScan = { startActivity(Intent(this@MainActivity, PhoneInputActivity::class.java).bindInspectionOwner(this@MainActivity, restoredOwner)) },
                            onNotifications = { showingNotifications = true },
                            onMembership = { startActivity(PaymentActivity.createIntent(this@MainActivity)) },
                            onRecentHistory = { id -> startActivity(HistoryActivity.createIntent(this@MainActivity, id)) },
                            onViewAllHistory = { startActivity(Intent(this@MainActivity, HistoryActivity::class.java).bindInspectionOwner(this@MainActivity, restoredOwner)) },
                            onNavigationSelected = navigate,
                        )
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                launch {
                    AuthSessionRuntime.unauthorizedRevision.collect { revision ->
                        if (revision > lastUnauthorizedRevision) {
                            lastUnauthorizedRevision = revision
                            if (restoredOwner != null && AuthSessionRuntime.isSignedOut(applicationContext)) {
                                redirectToLogin()
                            }
                        }
                    }
                }
                launch {
                    AuthSessionRuntime.sessionRevision.collect {
                        val owner = restoredOwner
                        if (owner != null && AuthSessionRuntime.hasSessionEnded(this@MainActivity, owner)) redirectToLogin()
                    }
                }
                monitorSession()
            }
        }
    }

    private suspend fun monitorSession() {
        var restoreOverlayOnResume = true
        while (!redirectingToLogin) {
            if (sessionCheck != SessionCheck.READY || nextSessionCheckAt?.let { it <= System.currentTimeMillis() } == true) {
                sessionCheck = SessionCheck.RESTORING
            }
            when (val result = AuthSessionRuntime.restore(applicationContext)) {
                is SessionRestoreResult.Ready -> {
                    val session = result.session
                    if (session == null) {
                        showSignedOutEntry()
                        return
                    }
                    restoredOwner = session.localId
                    if (!sessionInitialized) {
                        val onboardingCompleted = session.onboardingCompleted
                            ?: onboardingPreferences.getBoolean(ONBOARDING_COMPLETED, false)
                        if (onboardingCompleted) {
                            onboardingStep = null
                        } else {
                            if (restoredOnboardingOwner != session.localId || onboardingStep?.isIntro != false) {
                                onboardingStep = OnboardingStep.OVERLAY
                                onboardingEasyMode = floatingPreferences.getBoolean(FloatingButtonPreferences.KEY_EASY_MODE, false)
                            }
                            currentDestination = HomeDestination.HOME
                        }
                        sessionInitialized = true
                    }
                    sessionCheck = SessionCheck.READY
                    if (onboardingStep == null) {
                        if (restoreOverlayOnResume) {
                            restoreOverlayOnResume = false
                            if (!consumeOverlayPermission()) restoreFloatingButton()
                        } else {
                            consumeOverlayPermission()
                        }
                    }
                    val nextCheck = session.nextCheckAtEpochMillis()
                    nextSessionCheckAt = nextCheck
                    if (nextCheck == null) retrySession.receive()
                    else withTimeoutOrNull((nextCheck - System.currentTimeMillis()).coerceIn(1L, 60_000L)) {
                        retrySession.receive()
                    }
                }
                is SessionRestoreResult.Retry -> {
                    sessionFailure = result.reason
                    sessionCheck = SessionCheck.RETRY
                    val expiresAt = result.expiresAtEpochMillis
                    if (expiresAt == null) {
                        retrySession.receive()
                    } else {
                        withTimeoutOrNull((expiresAt - System.currentTimeMillis()).coerceAtLeast(1L)) {
                            retrySession.receive()
                        }
                    }
                }
                SessionRestoreResult.SignInRequired -> {
                    showSignedOutEntry()
                    return
                }
            }
        }
    }

    private fun restoreFloatingButton() {
        if (pendingOverlayAction == null) {
            syncFloatingButtonState()
            if (floatingButtonEnabled) FloatingButtonManager.restoreIfEnabled(this)
            android.util.Log.d("FloatingButtonService", "MainActivity.onResume toggle=$floatingButtonEnabled ${com.dundueni.app.feature.floatingbutton.FloatingButtonService.debugState(this)}")
        }
    }

    private val onboardingOverlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        // The result can arrive before session restoration after Activity recreation.
        if (onboardingStep == OnboardingStep.OVERLAY) onboardingStep = OnboardingStep.CAPTURE_GUIDE
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = requestedDestination(intent)
        if (requested != null || currentDestination == HomeDestination.MY_SHELTER ||
            currentDestination == HomeDestination.FAMILY_SHARE
        ) {
            currentDestination = requested ?: HomeDestination.HOME
        }
    }

    private fun requestedDestination(intent: Intent): HomeDestination? = when {
        intent.getBooleanExtra(EXTRA_OPEN_HOME, false) -> HomeDestination.HOME
        intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false) -> HomeDestination.SETTINGS
        intent.getBooleanExtra(EXTRA_OPEN_MY_PAGE, false) -> HomeDestination.MY_SHELTER
        intent.getBooleanExtra(EXTRA_OPEN_FAMILY_SHARE, false) -> HomeDestination.FAMILY_SHARE
        else -> null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_DESTINATION, currentDestination.name)
        outState.putString(STATE_ONBOARDING_STEP, onboardingStep?.name)
        outState.putString(STATE_ONBOARDING_OWNER, restoredOwner ?: restoredOnboardingOwner)
        outState.putBoolean(STATE_ONBOARDING_EASY_MODE, onboardingEasyMode)
        outState.putString(STATE_OVERLAY_ACTION, pendingOverlayAction?.name)
        outState.putString(STATE_OVERLAY_OWNER, pendingOverlayOwner)
        outState.putBoolean(STATE_OVERLAY_RETURNED, overlaySettingsReturned)
        super.onSaveInstanceState(outState)
    }

    private fun showSignedOutEntry() {
        if (restoredOwner != null || restoredOnboardingOwner != null ||
            onboardingPreferences.getBoolean(INTRO_COMPLETED, false) ||
            onboardingPreferences.getBoolean(ONBOARDING_COMPLETED, false)
        ) {
            redirectToLogin()
            return
        }
        if (onboardingStep?.isIntro != true) onboardingStep = OnboardingStep.SERVICE
        sessionCheck = SessionCheck.READY
    }

    private fun goBackInOnboarding() {
        when (onboardingStep) {
            OnboardingStep.INSPECTION_GUIDE -> onboardingStep = OnboardingStep.SERVICE
            OnboardingStep.CAPTURE_GUIDE -> onboardingStep = OnboardingStep.OVERLAY
            OnboardingStep.DISPLAY_MODE -> onboardingStep = OnboardingStep.CAPTURE_GUIDE
            OnboardingStep.SERVICE, OnboardingStep.OVERLAY -> finish()
            null -> Unit
        }
    }

    private fun advanceOnboarding() {
        when (onboardingStep) {
            OnboardingStep.SERVICE -> onboardingStep = OnboardingStep.INSPECTION_GUIDE
            OnboardingStep.INSPECTION_GUIDE -> completeIntroduction()
            OnboardingStep.OVERLAY -> {
                if (!AuthSessionRuntime.isOwner(this, restoredOwner)) return
                if (FloatingButtonManager.hasOverlayPermission(this)) {
                    onboardingStep = OnboardingStep.CAPTURE_GUIDE
                } else {
                    try {
                        onboardingOverlayPermissionLauncher.launch(
                            FloatingButtonManager.createOverlayPermissionIntent(this),
                        )
                    } catch (_: android.content.ActivityNotFoundException) {
                        showMessage("오버레이 권한 설정을 열지 못했습니다.")
                    }
                }
            }
            OnboardingStep.CAPTURE_GUIDE -> onboardingStep = OnboardingStep.DISPLAY_MODE
            OnboardingStep.DISPLAY_MODE -> completeOnboarding()
            null -> Unit
        }
    }

    private fun completeIntroduction() {
        onboardingPreferences.edit().putBoolean(INTRO_COMPLETED, true).apply()
        redirectToLogin()
    }

    private fun completeOnboarding() {
        val owner = restoredOwner ?: return
        val authStore = AuthSessionRuntime.store(applicationContext)
        synchronized(authStore) {
            val session = authStore.read()?.takeIf { it.localId == owner && it.isValid() }
            if (session == null) {
                sessionCheck = SessionCheck.RESTORING
                retrySession.trySend(Unit)
                return
            }
            runCatching {
                session.userId?.takeIf(String::isNotBlank)?.let { userId ->
                    check(AccountPreferences(applicationContext, userId).completeOnboarding())
                }
                authStore.save(session.copy(onboardingCompleted = true))
            }.onFailure {
                showMessage("설정을 저장하지 못했습니다. 다시 시도해 주세요.")
                return
            }
        }
        floatingPreferences.edit().putBoolean(FloatingButtonPreferences.KEY_EASY_MODE, onboardingEasyMode).apply()
        onboardingPreferences.edit().putBoolean(ONBOARDING_COMPLETED, true).apply()
        currentDestination = HomeDestination.HOME
        onboardingStep = null
        restoreFloatingButton()
    }

    override fun onDestroy() {
        floatingPreferences.unregisterOnSharedPreferenceChangeListener(floatingPreferenceListener)
        unregisterReceiver(clockChanges)
        super.onDestroy()
    }

    private fun redirectToLogin() {
        if (redirectingToLogin || isFinishing) return
        redirectingToLogin = true
        clearOverlayRequest()
        FloatingButtonManager.stop(this)
        stopService(Intent(this, MediaProjectionService::class.java))
        floatingButtonEnabled = false
        startActivity(Intent(this, LoginActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
        ))
    }

    private fun onFloatingButtonChange(enabled: Boolean) {
        if (pendingOverlayAction != null) return
        if (!enabled) {
            FloatingButtonManager.disableButton(this)
            floatingButtonEnabled = false
            return
        }

        if (FloatingButtonManager.hasOverlayPermission(this)) {
            startFloatingButton()
        } else {
            requestOverlayPermission(OverlayAction.ENABLE)
        }
    }

    private fun requestScreenScan() {
        if (pendingOverlayAction != null || showLimitIfExhausted(this)) return
        if (FloatingButtonManager.hasOverlayPermission(this)) {
            startScreenScan()
        } else {
            requestOverlayPermission(OverlayAction.SCREEN_SCAN)
        }
    }

    private fun requestOverlayPermission(action: OverlayAction) {
        val owner = restoredOwner ?: return
        if (pendingOverlayAction != null || !AuthSessionRuntime.isOwner(this, owner)) return
        pendingOverlayAction = action
        pendingOverlayOwner = owner
        try {
            overlayPermissionLauncher.launch(FloatingButtonManager.createOverlayPermissionIntent(this))
        } catch (_: Exception) {
            clearOverlayRequest()
            syncFloatingButtonState()
            showMessage("오버레이 권한 설정을 열지 못했습니다.")
        }
    }

    private fun consumeOverlayPermission(): Boolean {
        val action = pendingOverlayAction ?: return false
        if (!overlaySettingsReturned) return false
        val owner = pendingOverlayOwner
        clearOverlayRequest()
        syncFloatingButtonState()
        if (owner != restoredOwner || !AuthSessionRuntime.isOwner(this, owner)) return true
        if (!FloatingButtonManager.hasOverlayPermission(this)) {
            if (action == OverlayAction.SCREEN_SCAN) showMessage("화면 검사를 사용하려면 오버레이 권한이 필요합니다.")
            return true
        }
        when (action) {
            OverlayAction.ENABLE -> startFloatingButton()
            OverlayAction.SCREEN_SCAN -> startScreenScan()
        }
        return true
    }

    private fun clearOverlayRequest() {
        pendingOverlayAction = null
        pendingOverlayOwner = null
        overlaySettingsReturned = false
    }

    private fun startFloatingButton() {
        try {
            FloatingButtonManager.start(this)
        } catch (_: Exception) {
            syncFloatingButtonState()
            showMessage("안심 버튼을 시작하지 못했습니다.")
        }
    }

    private fun startScreenScan() {
        if (showLimitIfExhausted(this)) return
        try {
            FloatingButtonManager.startScreenScan(this)
        } catch (_: Exception) {
            syncFloatingButtonState()
            showMessage("화면 검사를 시작하지 못했습니다.")
        }
    }

    private fun syncFloatingButtonState() {
        floatingButtonEnabled = FloatingButtonManager.hasOverlayPermission(this) && FloatingButtonManager.isUserEnabled(this)
    }

    private fun openPhotoPicker() {
        if (showLimitIfExhausted(this)) return
        try {
            startActivity(Intent(this, PhotoPickerActivity::class.java).bindInspectionOwner(this, restoredOwner).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(PhotoPickerActivity.EXTRA_OPEN_PICKER, true)
            })
        } catch (_: Exception) {
            showMessage("이미지 선택 화면을 열지 못했습니다.")
        }
    }

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private enum class OverlayAction { ENABLE, SCREEN_SCAN }
    private enum class SessionCheck { RESTORING, READY, RETRY }
}

@Composable
private fun SessionRestoreContent(
    restoring: Boolean,
    failure: SessionFailure?,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(PageBackground).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (restoring) {
                CircularProgressIndicator()
                Text("로그인 세션을 확인하고 있어요.")
            } else {
                Text("로그인 세션을 확인하지 못했어요.")
                failure?.let { Text(it.message) }
                Button(onClick = onRetry) { Text("다시 시도") }
                androidx.compose.material3.TextButton(onClick = onLogin) { Text("로그인 화면으로") }
            }
        }
    }
}
