package com.dundueni.app.feature.floatingbutton

import android.animation.Animator
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.dundueni.app.ui.component.InspectionCompletedContent
import com.dundueni.app.ui.component.InspectionCompletedDimAmount
import com.dundueni.app.ui.component.InspectionCompletedMaxWidth
import com.dundueni.app.ui.component.InspectionCompletedWindowMargin
import com.dundueni.app.ui.theme.DundueniFETheme
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.feature.analysis.EXTRA_INSPECTION_OWNER
import com.dundueni.app.feature.analysis.bindInspectionOwner
import android.content.SharedPreferences
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ResultReceiver
import android.provider.Settings
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import com.dundueni.app.MainActivity
import com.dundueni.app.R
import com.dundueni.app.data.model.ImageInput
import com.dundueni.app.feature.analysis.AnalysisActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.dundueni.app.feature.capture.MediaProjectionService
import com.dundueni.app.feature.capture.MediaProjectionTestActivity
import com.dundueni.app.feature.floatingbutton.view.FloatingButtonView
import com.dundueni.app.feature.floatingbutton.view.FloatingMenuView
import com.dundueni.app.feature.photopicker.PhotoPickerActivity
import com.dundueni.app.feature.phone.PhoneInputActivity
import com.dundueni.app.feature.textinput.TextInputActivity
import com.dundueni.app.feature.payment.showLimitIfExhausted
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Activity 화면과 별개로 플로팅 버튼과 검사 메뉴의 표시 수명을 관리한다.
 * Foreground Service는 실행 상태를 알림으로 알리며 동작하는 서비스다.
 * 시작 시 알림과 Overlay 권한을 준비한 뒤 WindowManager로 버튼을 표시한다.
 * WindowManager는 View를 화면의 창으로 등록하고 제거하는 Android 기능이다.
 * FloatingButtonView와 FloatingMenuView는 모양과 클릭 전달을 담당한다.
 * 이 서비스는 메뉴 선택을 화면·이미지·텍스트·전화번호 검사 흐름에 연결한다.
 * 화면 캡처 제어도 함께 들어 있지만, 버튼·메뉴 표시와는 별도 책임이다.
 */
class FloatingButtonService : Service() {

    private val completionWindows = mutableMapOf<String, Pair<ComposeView, CompletionWindowOwner>>()
    private lateinit var windowManager: WindowManager
    private var floatingButton: ImageButton? = null
    private var floatingButtonX = 30
    private var floatingButtonY = 0
    private var edgeSnapAnimator: ValueAnimator? = null
    private var floatingMenu: View? = null
    private var menuTouchBlocker: View? = null
    private var closingFloatingMenu: View? = null
    private var errorMessageView: TextView? = null
    private var isMenuOpen = false
    private val overlaySuspensions = mutableSetOf<String>()
    private val captureHandler = Handler(Looper.getMainLooper())
    private var scanInProgress = false
    private var scanToken: String? = null
    private var approvalClaimed = false
    private var captureConnectionRequested = false
    private var scanGeneration = 0
    private var captureService: MediaProjectionService? = null
    private var captureConnection: ServiceConnection? = null
    private var captureFrameCallback: Choreographer.FrameCallback? = null
    private var destroyed = false
    private var sessionOwner: String? = null
    private val analysisHandoffScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val overlayPermissionChanged = Runnable {
        if (!destroyed && !Settings.canDrawOverlays(this)) {
            finishScreenScan()
            stopSelf()
        }
    }
    private val overlayPermissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        captureHandler.post(overlayPermissionChanged)
    }
    private var watchingOverlayPermission = false
    private val stopWhenIdle = Runnable { stopIfIdle() }
    private val errorMessageTimeout = Runnable { dismissErrorMessage() }
    private val scanTimeout = Runnable { finishScreenScan("화면 검사를 시작하지 못했습니다.") }
    private val settingsPreferences by lazy {
        getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, MODE_PRIVATE)
    }
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key in setOf(
                FloatingButtonPreferences.KEY_SIZE,
                FloatingButtonPreferences.KEY_OPACITY,
                FloatingButtonPreferences.KEY_HAPTICS,
            )
        ) {
            captureHandler.post { applyFloatingButtonPreferences() }
        }
    }
    private var settingsListenerRegistered = false

    companion object {
        private const val ACTION_PREPARE_COMPLETION = "com.dundueni.app.action.PREPARE_COMPLETION"

        /** Called only while an inspection Activity is visible; never requests permission. */
        fun prepareCompletionOverlay(context: Context, requester: String) {
            if (!Settings.canDrawOverlays(context) || AuthSessionRuntime.owner(context) == null) return
            completionRequesters.add(requester)
            if (activeInstance != null) return
            try {
                ContextCompat.startForegroundService(context,
                    Intent(context, FloatingButtonService::class.java).bindInspectionOwner(context).setAction(ACTION_PREPARE_COMPLETION))
            } catch (error: RuntimeException) {
                completionRequesters.remove(requester)
                Log.w("FloatingButtonService", "완료 오버레이 서비스 준비 실패", error)
            }
        }

        fun releaseCompletionOverlay(requester: String) {
            if (completionRequesters.remove(requester)) activeInstance?.stopIfIdle()
        }

        internal fun claimCaptureApproval(token: String?): Boolean {
            val service = activeInstance ?: return false
            if (!isCaptureApprovalCurrent(token) || service.approvalClaimed) return false
            service.approvalClaimed = true
            service.captureHandler.postDelayed(service.scanTimeout, 10_000L)
            return true
        }

        internal fun hasClaimedCaptureApproval(token: String?): Boolean =
            activeInstance?.approvalClaimed == true && isCaptureApprovalCurrent(token)

        private fun isCaptureApprovalCurrent(token: String?): Boolean {
            val service = activeInstance ?: return false
            return token != null && token == service.scanToken && service.scanInProgress && !service.destroyed &&
                Settings.canDrawOverlays(service) && AuthSessionRuntime.store(service).read()?.let {
                    it.localId == service.sessionOwner && it.source == AuthSessionSource.BACKEND && it.isValid()
                } == true
        }

        fun showInspectionCompleted(
            id: String,
            resultIntent: Intent,
            onDismissed: () -> Unit = {},
            onHandled: () -> Unit = {},
        ): Boolean = activeInstance?.showCompletionWindow(id, resultIntent, onDismissed, onHandled) == true

        fun dismissInspectionCompleted(id: String) {
            activeInstance?.dismissCompletionWindow(id)
        }

        private const val CHANNEL_ID = "floating_button_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_ENABLE = "com.dundueni.app.action.ENABLE_FLOATING_BUTTON"
        private val completionRequesters = mutableSetOf<String>()
        const val ACTION_SCREEN_SCAN = "com.dundueni.app.action.SCREEN_SCAN"
        private var activeInstance: FloatingButtonService? = null
        private val pendingOverlaySuspensions = mutableSetOf<String>()
        val isServiceActive: Boolean get() = activeInstance?.let { Settings.canDrawOverlays(it) } == true
        fun debugState(context: Context): String {
            val instance = activeInstance
            val enabled = context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getBoolean(FloatingButtonPreferences.KEY_ENABLED, false)
            return "enabled=$enabled active=${instance != null} view=${instance?.floatingButton != null} " +
                "attached=${instance?.floatingButton?.isAttachedToWindow == true} visible=$isFloatingButtonVisible " +
                "suspended=${instance?.overlaySuspensions} pending=$pendingOverlaySuspensions"
        }
        fun restoreIfEnabled(context: Context) {
            if (!context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, Context.MODE_PRIVATE)
                    .getBoolean(FloatingButtonPreferences.KEY_ENABLED, false) || !Settings.canDrawOverlays(context)) return
            val instance = activeInstance
            if (instance != null) {
                instance.restoreButton()
            } else {
                try {
                    ContextCompat.startForegroundService(context, Intent(context, FloatingButtonService::class.java).bindInspectionOwner(context))
                } catch (error: RuntimeException) {
                    Log.w("FloatingButtonService", "플로팅 버튼 서비스 복원 요청 실패", error)
                }
            }
        }
        fun disableButton(context: Context) {
            context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, MODE_PRIVATE)
                .edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, false).apply()
            val instance = activeInstance
            if (instance == null) context.stopService(Intent(context, FloatingButtonService::class.java))
            else instance.removePersistentButton()
        }

        fun suspendForActivity(owner: String) {
            pendingOverlaySuspensions.add(owner)
            activeInstance?.suspendOverlay(owner)
            Log.d("FloatingButtonService", "suspend($owner) active=${activeInstance != null} pending=$pendingOverlaySuspensions")
        }
        fun resumeForActivity(owner: String) {
            pendingOverlaySuspensions.remove(owner)
            activeInstance?.resumeOverlay(owner)
            Log.d("FloatingButtonService", "resume($owner) active=${activeInstance != null} pending=$pendingOverlaySuspensions")
        }
        @Volatile
        var isFloatingButtonVisible: Boolean = false
            private set
    }

    private class CompletionWindowOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
        init {
            savedState.performAttach()
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }
        fun destroy() { registry.currentState = Lifecycle.State.DESTROYED }
    }

    private fun dismissCompletionWindow(id: String) {
        val (view, owner) = completionWindows.remove(id) ?: return
        try {
            removeOverlay(view)
        } catch (error: RuntimeException) {
            Log.w("FloatingButtonService", "완료 오버레이 제거 제한", error)
        }
        view.disposeComposition()
        owner.destroy()
        stopIfIdle()
    }

    private fun showCompletionWindow(
        id: String,
        resultIntent: Intent,
        onDismissed: () -> Unit,
        onHandled: () -> Unit,
    ): Boolean {
        val resultOwner = resultIntent.getStringExtra(EXTRA_INSPECTION_OWNER)
        if (resultOwner != sessionOwner || !AuthSessionRuntime.isOwner(this, resultOwner)) return false
        if (completionWindows.containsKey(id)) return true
        if (destroyed || !::windowManager.isInitialized || !Settings.canDrawOverlays(this)) return false
        val owner = CompletionWindowOwner()
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                DundueniFETheme {
                    InspectionCompletedContent(
                        onViewResult = viewResult@{
                            if (!AuthSessionRuntime.isOwner(this@FloatingButtonService, resultOwner)) {
                                dismissCompletionWindow(id)
                                return@viewResult
                            }
                            // The explicit user tap is the only background Activity launch here.
                            try {
                                // Keep the inspected app's task beneath the result; RETURN then finishes this task.
                                startActivity(Intent(resultIntent).addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
                                dismissCompletionWindow(id)
                                onHandled()
                            } catch (error: RuntimeException) {
                                Log.w("FloatingButtonService", "완료 결과 화면 실행 실패", error)
                                Toast.makeText(this@FloatingButtonService,
                                    "결과 화면을 열지 못했어요. 앱에서 다시 확인해 주세요.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onClose = {
                            dismissCompletionWindow(id)
                            onDismissed()
                            onHandled()
                        },
                    )
                }
            }
        }
        val metrics = resources.displayMetrics
        val sideMargin = (InspectionCompletedWindowMargin.value * metrics.density).roundToInt()
        val maxWidth = (InspectionCompletedMaxWidth.value * metrics.density).roundToInt()
        val width = minOf(maxWidth, metrics.widthPixels - 2 * sideMargin).coerceAtLeast(1)
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = InspectionCompletedDimAmount
        }
        completionWindows[id] = view to owner
        return try {
            windowManager.addView(view, params)
            true
        } catch (error: RuntimeException) {
            Log.w("FloatingButtonService", "완료 오버레이 표시 제한", error)
            dismissCompletionWindow(id)
            false
        }
    }

    override fun onCreate() {
        super.onCreate()
        sessionOwner = AuthSessionRuntime.owner(this)
        analysisHandoffScope.launch {
            AuthSessionRuntime.sessionRevision.collect {
                if (!AuthSessionRuntime.isOwner(this@FloatingButtonService, sessionOwner)) stopSelf()
            }
        }

        // 1. Foreground Service용 알림 채널 생성
        createNotificationChannel()

        // 2. Service를 Foreground Service로 전환
        try {
            startAsForegroundService()
        } catch (error: RuntimeException) {
            Log.w("FloatingButtonService", "안심 버튼 서비스 시작 실패", error)
            stopSelf()
            return
        }

        // 3. Overlay 권한이 없으면 버튼을 띄울 수 없으므로 Service 종료
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        // 4. WindowManager 가져오기
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlaySuspensions.addAll(pendingOverlaySuspensions)
        activeInstance = this
        Log.d("FloatingButtonService", "onCreate ${debugState(this)}")
        settingsPreferences.registerOnSharedPreferenceChangeListener(settingsListener)
        settingsListenerRegistered = true
        getSystemService(AppOpsManager::class.java).startWatchingMode(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayPermissionListener,
        )
        watchingOverlayPermission = true
        overlayPermissionChanged.run()
    }

    // 실제 Floating Button 생성 + 화면에 추가
    private fun isButtonEnabled(): Boolean = settingsPreferences.getBoolean(FloatingButtonPreferences.KEY_ENABLED, false)

    private fun stopIfIdle() {
        if (!destroyed && !isButtonEnabled() && !scanInProgress &&
            completionRequesters.isEmpty() && completionWindows.isEmpty()) stopSelf()
    }

    private fun restoreButton(enableRequested: Boolean = false) {
        if (destroyed || (!enableRequested && !isButtonEnabled())) return
        if (!::windowManager.isInitialized || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        try {
            showFloatingButton()
            if (enableRequested) settingsPreferences.edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, true).apply()
        } catch (error: RuntimeException) {
            settingsPreferences.edit().putBoolean(FloatingButtonPreferences.KEY_ENABLED, false).apply()
            Log.w("FloatingButtonService", "플로팅 버튼 Overlay 생성 실패", error)
            Toast.makeText(this, "안심 버튼을 표시하지 못했습니다.", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun showFloatingButton() {
        if (floatingButton != null || scanInProgress || overlaySuspensions.isNotEmpty()) return
        // View는 클릭만 전달하고, 메뉴 전환과 검사 중 입력 제한은 서비스가 결정한다.
        val button = FloatingButtonView.create(
            context = this,
            hapticsEnabled = { FloatingButtonPreferences.read(this).hapticsEnabled },
        ) {
            if (!scanInProgress) {
                if (isMenuOpen) hideFloatingMenu() else showFloatingMenu()
            }
        }

        val preferences = FloatingButtonPreferences.read(this)
        val buttonSize = (preferences.sizeDp * resources.displayMetrics.density).toInt()
        button.alpha = preferences.opacity

        // 앱 밖에 표시할 창으로 설정하고, 키보드 입력 포커스는 가져오지 않는다.
        val params = WindowManager.LayoutParams(
            buttonSize,
            buttonSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {

            // 화면 오른쪽 중앙
            gravity = Gravity.END or Gravity.CENTER_VERTICAL

            // 오른쪽에서 약간 떨어뜨림
            val maxX = (resources.displayMetrics.widthPixels - buttonSize).coerceAtLeast(0)
            val maxY = ((resources.displayMetrics.heightPixels - buttonSize) / 2).coerceAtLeast(0)
            x = floatingButtonX.coerceIn(0, maxX)
            y = floatingButtonY.coerceIn(-maxY, maxY)
        }

        installDragHandling(button, params, buttonSize)

        // 생성한 버튼을 창에 등록해야 다른 앱 위에서도 실제로 보인다.
        windowManager.addView(button, params)
        floatingButton = button
        isFloatingButtonVisible = true
    }

    private fun applyFloatingButtonPreferences() {
        if (destroyed || !::windowManager.isInitialized) return
        val button = floatingButton ?: return
        val params = button.layoutParams as? WindowManager.LayoutParams ?: return
        val preferences = FloatingButtonPreferences.read(this)
        button.alpha = preferences.opacity

        val size = (preferences.sizeDp * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        if (params.width == size && params.height == size) return

        val maxX = (resources.displayMetrics.widthPixels - size).coerceAtLeast(0)
        val maxY = ((resources.displayMetrics.heightPixels - size) / 2).coerceAtLeast(0)
        floatingButtonX = params.x.coerceIn(0, maxX)
        floatingButtonY = params.y.coerceIn(-maxY, maxY)
        params.width = size
        params.height = size
        params.x = floatingButtonX
        params.y = floatingButtonY
        try {
            windowManager.updateViewLayout(button, params)
            installDragHandling(button, params, size)
        } catch (error: Exception) {
            Log.w("FloatingButtonService", "플로팅 버튼 설정 반영 실패", error)
        }
    }

    private fun installDragHandling(button: ImageButton, params: WindowManager.LayoutParams, buttonSize: Int) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = params.x
        var startY = params.y
        var dragging = false
        var positionLocked = false

        button.setOnTouchListener { view, event ->
            val maxX = (resources.displayMetrics.widthPixels - buttonSize).coerceAtLeast(0)
            val maxY = ((resources.displayMetrics.heightPixels - buttonSize) / 2).coerceAtLeast(0)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    edgeSnapAnimator?.cancel()
                    edgeSnapAnimator = null
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    positionLocked = settingsPreferences.getBoolean("edge_snap", true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = event.rawX - downX
                    val deltaY = event.rawY - downY
                    if (!dragging && (abs(deltaX) > touchSlop || abs(deltaY) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging && !isMenuOpen && !positionLocked) {
                        // END gravity reverses the horizontal window offset direction.
                        params.x = (startX - deltaX.toInt()).coerceIn(0, maxX)
                        params.y = (startY + deltaY.toInt()).coerceIn(-maxY, maxY)
                        try {
                            windowManager.updateViewLayout(view, params)
                            floatingButtonX = params.x
                            floatingButtonY = params.y
                        } catch (error: WindowManager.BadTokenException) {
                            Log.w("FloatingButtonService", "플로팅 버튼 이동 실패", error)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    dragging = dragging || abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop
                    if (isMenuOpen) {
                        if (!dragging) view.performClick()
                    } else if (dragging) {
                        if (!positionLocked) {
                            val screenWidth = resources.displayMetrics.widthPixels
                            val screenCenterX = screenWidth - params.x - buttonSize / 2f
                            val centerLine = screenWidth / 2f
                            val crossingThreshold = buttonSize / 2f
                            val startWasLeft = startX > maxX / 2
                            val snapToLeft = when {
                                screenCenterX < centerLine - crossingThreshold -> true
                                screenCenterX > centerLine + crossingThreshold -> false
                                else -> startWasLeft
                            }
                            animateButtonToEdge(view, params, if (snapToLeft) maxX else 0)
                        }
                    } else {
                        view.performClick()
                    }
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            true
        }
    }

    private fun animateButtonToEdge(button: View, params: WindowManager.LayoutParams, targetX: Int) {
        edgeSnapAnimator?.cancel()
        val animator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 450L
            interpolator = DecelerateInterpolator(2.5f)
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                try {
                    windowManager.updateViewLayout(button, params)
                    floatingButtonX = params.x
                    floatingButtonY = params.y
                } catch (error: WindowManager.BadTokenException) {
                    Log.w("FloatingButtonService", "플로팅 버튼 가장자리 부착 실패", error)
                    cancel()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (edgeSnapAnimator === animation) edgeSnapAnimator = null
                }
            })
        }
        edgeSnapAnimator = animator
        animator.start()
    }

    private fun suspendOverlay(owner: String) {
        if (!overlaySuspensions.add(owner)) return
        detachButton()
    }

    private fun removePersistentButton() {
        detachButton()
        stopIfIdle()
    }

    private fun detachButton() {
        hideFloatingMenu()
        closingFloatingMenu?.animate()?.cancel()
        removeOverlay(closingFloatingMenu)
        closingFloatingMenu = null
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        removeOverlay(floatingButton)
        floatingButton = null
    }

    private fun resumeOverlay(owner: String) {
        if (!overlaySuspensions.remove(owner)) return
        if (overlaySuspensions.isEmpty()) restoreButton()
    }

    private fun showFloatingMenu() {
        // 메뉴 중복 표시와 검사 중 재진입을 막고, 이어서 권한 취소 여부도 확인한다.
        if (isMenuOpen || closingFloatingMenu != null || scanInProgress) return
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        // 닫아 둔 메뉴 View는 재사용하고, 처음 열 때만 선택 동작을 연결한다.
        val density = resources.displayMetrics.density
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val preferences = FloatingButtonPreferences.read(this)
        val buttonSize = (preferences.sizeDp * density).toInt()
        val menuWidth = minOf((300 * density).toInt(), screenWidth).coerceAtLeast(1)
        val menuHeight = minOf((280 * density).toInt(), screenHeight).coerceAtLeast(1)
        val gap = (8 * density).toInt()
        val buttonOnLeft = floatingButtonX > (screenWidth - buttonSize).coerceAtLeast(0) / 2
        val maxMenuOffset = ((screenHeight - menuHeight) / 2).coerceAtLeast(0)

        val menu = FloatingMenuView.create(
            context = this,
            opensTowardLeft = !buttonOnLeft,
            // 화면 검사 선택은 별도의 캡처 흐름으로 넘긴다.
            onScreenScanClick = { if (isMenuOpen) startScreenScan() },
            // 이미지 검사 선택은 메뉴를 닫고 사진 선택 화면으로 넘긴다.
            onImageScanClick = {
                if (showLimitIfExhausted(this, sessionOwner)) { hideFloatingMenu(); return@create }
                if (isMenuOpen) {
                    hideFloatingMenu()
                    try {
                        startActivity(
                        Intent(this, PhotoPickerActivity::class.java).bindInspectionOwner(this, sessionOwner).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            // 다음 화면이 열리자마자 시스템 사진 선택기를 띄우도록 요청한다.
                            putExtra(PhotoPickerActivity.EXTRA_OPEN_PICKER, true)
                        }
                        )
                    } catch (error: Exception) {
                        Log.e("FloatingButtonService", "Photo Picker 화면 실행 실패", error)
                        showErrorMessage("사진 선택 화면을 열지 못했습니다. 다시 시도해 주세요.")
                    }
                }
            },
            onTextScanClick = {
                if (isMenuOpen) {
                    hideFloatingMenu()
                    startActivity(
                        Intent(this, TextInputActivity::class.java).bindInspectionOwner(this, sessionOwner).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        }
                    )
                }
            },
            onPhoneScanClick = {
                if (isMenuOpen) {
                    hideFloatingMenu()
                    startActivity(
                        Intent(this, PhoneInputActivity::class.java).bindInspectionOwner(this, sessionOwner).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        }
                    )
                }
            },
            fontScale = preferences.menuTextScale,
            hapticsEnabled = preferences.hapticsEnabled,
        ).also { floatingMenu = it }

        val params = WindowManager.LayoutParams(
            menuWidth,
            menuHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            // 버튼 창과 겹치지 않게 왼쪽에 배치한다.
            gravity = (if (buttonOnLeft) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL
            x = if (buttonOnLeft) {
                (screenWidth - floatingButtonX + gap).coerceIn(0, screenWidth - menuWidth)
            } else {
                (floatingButtonX + buttonSize + gap).coerceIn(0, screenWidth - menuWidth)
            }
            y = floatingButtonY.coerceIn(-maxMenuOffset, maxMenuOffset)
        }

        try {
            // 메뉴는 버튼과 별도 창으로 표시하고, 버튼 모양도 닫기 상태로 맞춘다.
            // Block touches to the app while leaving the X and menu above this window.
            val blocker = View(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnTouchListener { _, _ -> true }
            }
            val blockerParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            windowManager.addView(blocker, blockerParams)
            menuTouchBlocker = blocker

            // Overlay windows are stacked by add order.
            floatingButton?.let { button ->
                val buttonParams = button.layoutParams as WindowManager.LayoutParams
                windowManager.removeViewImmediate(button)
                windowManager.addView(button, buttonParams)
            }
            menu.alpha = 0f
            menu.scaleX = 0.92f
            menu.scaleY = 0.92f
            windowManager.addView(menu, params)
            isMenuOpen = true
            floatingButton?.let { FloatingButtonView.setMenuOpen(it, true) }
            menu.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        } catch (error: WindowManager.BadTokenException) {
            Log.w("FloatingButtonService", "메뉴 오버레이를 표시할 수 없습니다.", error)
            stopSelf()
        } catch (error: SecurityException) {
            Log.w("FloatingButtonService", "오버레이 권한이 취소되었습니다.", error)
            stopSelf()
        }
    }

    // 서비스와 버튼은 유지하고 메뉴 창만 떼어 낸 뒤 버튼 모양을 되돌린다.
    private fun hideFloatingMenu() {
        if (!isMenuOpen) return
        removeOverlay(menuTouchBlocker)
        menuTouchBlocker = null
        val menu = floatingMenu
        floatingMenu = null
        isMenuOpen = false
        floatingButton?.let { FloatingButtonView.setMenuOpen(it, false) }
        if (menu == null) return

        closingFloatingMenu = menu
        menu.animate().cancel()
        menu.animate()
            .alpha(0f)
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(150L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                removeOverlay(menu)
                if (closingFloatingMenu === menu) closingFloatingMenu = null
            }
            .start()
    }

    // 메뉴의 화면 검사 요청부터 승인·캡처·정리까지 이 서비스가 진행 순서를 관리한다.
    private fun startScreenScan() {
        if (!AuthSessionRuntime.isOwner(this, sessionOwner)) { stopSelf(); return }
        if (scanInProgress || destroyed) return
        if (showLimitIfExhausted(this, sessionOwner)) { hideFloatingMenu(); stopIfIdle(); return }
        scanInProgress = true
        val token = java.util.UUID.randomUUID().toString()
        scanToken = token
        approvalClaimed = false
        captureConnectionRequested = false
        // 이전 요청의 늦은 응답을 새 검사에 섞지 않도록 요청 번호를 구분한다.
        val generation = ++scanGeneration
        hideFloatingMenu()
        floatingButton?.isEnabled = false
        // 승인 Activity의 상태를 받아 요청 유효성을 답하고 캡처 서비스 연결 시점을 정한다.
        val receiver = object : ResultReceiver(captureHandler) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                @Suppress("DEPRECATION")
                val reply = resultData?.getParcelable<ResultReceiver>(MediaProjectionTestActivity.EXTRA_REPLY)
                if (!isCaptureApprovalCurrent(token)) {
                    reply?.send(Activity.RESULT_CANCELED, null)
                    if (scanToken == token) finishScreenScan()
                    return
                }
                when (resultCode) {
                    MediaProjectionTestActivity.PERMISSION_OPENED -> {
                        // User may take as long as needed to decide. No permission idle timeout.
                        // 승인 창이 열린 뒤에는 사용자의 결정을 기다리므로 시작 대기 제한을 해제한다.
                        if (!approvalClaimed) captureHandler.removeCallbacks(scanTimeout)
                        // 검사할 화면에 우리 버튼이 함께 찍히지 않도록 Overlay를 잠시 제거한다.
                        removeOverlay(floatingButton)
                        floatingButton = null
                        reply?.send(Activity.RESULT_OK, null)
                    }
                    MediaProjectionTestActivity.CHECK_REQUEST -> reply?.send(Activity.RESULT_OK, null)
                    MediaProjectionTestActivity.PERMISSION_APPROVED -> {
                        if (!approvalClaimed || captureConnectionRequested) return
                        captureConnectionRequested = true
                        connectCaptureService(generation)
                    }
                    MediaProjectionTestActivity.PERMISSION_CANCELLED -> finishScreenScan()
                    MediaProjectionTestActivity.PERMISSION_LAUNCH_FAILED ->
                        finishScreenScan("화면 공유 승인을 시작하지 못했습니다.")
                    MediaProjectionTestActivity.CAPTURE_SERVICE_START_FAILED ->
                        finishScreenScan("화면 캡처 세션을 시작하지 못했습니다.")
                }
            }
        }
        captureHandler.postDelayed(scanTimeout, 10_000L)
        try {
            startActivity(Intent(this, MediaProjectionTestActivity::class.java).bindInspectionOwner(this, sessionOwner).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                putExtra(MediaProjectionTestActivity.EXTRA_RECEIVER, receiver)
                putExtra(MediaProjectionService.EXTRA_REQUEST_TOKEN, token)
            })
        } catch (error: Exception) {
            Log.e("FloatingButtonService", "화면 공유 승인 Activity 실행 실패", error)
            finishScreenScan("화면 공유 승인을 시작하지 못했습니다.")
        }
    }

    private fun connectCaptureService(generation: Int) {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (!scanInProgress || generation != scanGeneration) return
                // Binder로 캡처 서비스에 접근하고, 세션 준비가 끝났는지 확인한다.
                val service = (binder as? MediaProjectionService.LocalBinder)?.service
                captureService = service
                if (service?.sessionState != MediaProjectionService.SessionState.ACTIVE) {
                    finishScreenScan("화면 캡처 세션을 시작하지 못했습니다.")
                    return
                }
                // Permission Activity has been destroyed and overlays are detached.
                // Allow window removal to pass display frame boundaries, without sleeping.
                waitForCaptureFrame(generation, 2) {
                    captureHandler.removeCallbacks(scanTimeout)
                    service.requestCapture { result ->
                        if (!scanInProgress || generation != scanGeneration) {
                            result.getOrNull()?.bitmap?.recycle()
                            return@requestCapture
                        }
                        // MVP policy belongs here, NOT inside requestCapture().
                        // 현재 흐름은 한 장만 사용하므로 파일 저장에 앞서 화면 공유를 끝낸다.
                        service.stopSession()
                        result.fold(
                            onSuccess = { input ->
                                onScreenCaptureReady(input, generation)
                            },
                            onFailure = { error ->
                                Log.w("FloatingButtonService", "화면 캡처 실패", error)
                                finishScreenScan("화면 캡처에 실패했습니다. 다시 시도해 주세요.")
                            }
                        )
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (captureConnection !== this || generation != scanGeneration) return
                captureService = null
                finishScreenScan("화면 공유가 종료되었습니다.")
            }

            override fun onNullBinding(name: ComponentName?) {
                if (captureConnection === this && generation == scanGeneration) finishScreenScan("캡처 서비스에 연결하지 못했습니다.")
            }

            override fun onBindingDied(name: ComponentName?) {
                if (captureConnection === this && generation == scanGeneration) finishScreenScan("캡처 서비스 연결이 종료되었습니다.")
            }
        }
        try {
            // 승인 Activity가 시작한 서비스에 연결해 캡처 요청과 결과를 주고받는다.
            if (bindService(Intent(this, MediaProjectionService::class.java), connection, BIND_AUTO_CREATE)) {
                captureConnection = connection
            } else {
                finishScreenScan("캡처 서비스에 연결하지 못했습니다.")
            }
        } catch (error: Exception) {
            Log.e("FloatingButtonService", "캡처 서비스 연결 실패", error)
            finishScreenScan("캡처 서비스에 연결하지 못했습니다.")
        }
    }

    // 화면 갱신 시점을 기다려 승인 창과 Overlay가 사라진 뒤 캡처를 요청한다.
    private fun waitForCaptureFrame(generation: Int, remaining: Int, ready: () -> Unit) {
        val callback = Choreographer.FrameCallback {
            captureFrameCallback = null
            if (scanInProgress && generation == scanGeneration && !destroyed) {
                if (remaining > 1) waitForCaptureFrame(generation, remaining - 1, ready)
                else ready()
            }
        }
        captureFrameCallback = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }

    private fun onScreenCaptureReady(input: ImageInput.ScreenCapture, generation: Int) {
        // Bitmap을 Binder에 싣지 않고 앱 내부 PNG 캐시를 전달합니다. 기존 PNG 인코딩은 한 번만 수행합니다.
        // 큰 Bitmap의 Intent 전달 용량 제한을 피하고, 파일 쓰기는 화면을 막지 않게 처리한다.
        val owner = sessionOwner
        val token = scanToken
        if (owner == null || !isCaptureApprovalCurrent(token)) {
            input.bitmap.recycle()
            finishScreenScan()
            return
        }
        analysisHandoffScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var file: File? = null
            var handedOff = false
            var failure: String? = null
            try {
                withContext(Dispatchers.IO) {
                    val target = File.createTempFile("capture_", ".png", AnalysisActivity.captureDirectory(this@FloatingButtonService, owner))
                    file = target
                    target.outputStream().use { output ->
                        if (!input.bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                            throw IOException("Failed to encode screen capture as PNG")
                        }
                    }
                }
                // PNG 저장이 끝나면 파일 정보를 넘기고, 이후 파일 정리는 분석 화면에 맡긴다.
                if (!isCaptureApprovalCurrent(token)) return@launch
                startActivity(AnalysisActivity.forCapture(this@FloatingButtonService, checkNotNull(file), owner))
                handedOff = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("FloatingButtonService", "분석 화면으로 캡처 전달 실패", error)
                failure = "검사를 시작하지 못했습니다. 다시 시도해 주세요."
            } finally {
                // Bitmap은 여기서 해제하고, 전달하지 못한 임시 파일도 삭제한다.
                input.bitmap.recycle()
                if (!handedOff) file?.delete()
                if (generation == scanGeneration) finishScreenScan(failure, handedOff)
            }
        }
    }

    private fun releaseCaptureService() {
        captureHandler.removeCallbacks(scanTimeout)
        // 예약된 프레임 대기를 취소한 뒤 캡처 세션을 끝내고 서비스 연결을 해제한다.
        captureFrameCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
        captureFrameCallback = null
        captureService?.stopSession()
        captureService = null
        captureConnection?.let {
            try {
                unbindService(it)
            } catch (error: IllegalArgumentException) {
                Log.w("FloatingButtonService", "이미 해제된 캡처 서비스 연결", error)
            }
        }
        captureConnection = null
        // Also covers initialization/binding failure before a binder became available.
        stopService(Intent(this, MediaProjectionService::class.java))
    }

    // 성공·취소·실패가 같은 정리 경로를 거쳐 다음 검사를 받을 수 있게 한다.
    private fun finishScreenScan(message: String? = null, handedOff: Boolean = false) {
        if (!scanInProgress) return
        scanInProgress = false
        scanToken = null
        releaseCaptureService()
        val persistent = isButtonEnabled() && Settings.canDrawOverlays(this)
        if (!destroyed && persistent) {
            restoreButton()
            floatingButton?.isEnabled = true
        }
        if (message != null && !destroyed) {
            if (persistent) showErrorMessage(message)
            else Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
        if (!Settings.canDrawOverlays(this)) stopSelf()
        else if (handedOff && !persistent) captureHandler.postDelayed(stopWhenIdle, 2_000L)
        else stopIfIdle()
    }

    // Reuse the already-authorized overlay window so errors remain visible above other apps.
    private fun showErrorMessage(message: String) {
        if (destroyed || !Settings.canDrawOverlays(this)) return
        captureHandler.removeCallbacks(errorMessageTimeout)
        dismissErrorMessage()

        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = message
            typeface = ResourcesCompat.getFont(context, R.font.pretendard_medium)
            setTextColor(Color.WHITE)
            textSize = 14f * FloatingButtonPreferences.read(this@FloatingButtonService).menuTextScale
            gravity = Gravity.CENTER
            setPadding((20 * density).toInt(), (14 * density).toInt(), (20 * density).toInt(), (14 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.rgb(45, 45, 45))
                cornerRadius = 12 * density
            }
            elevation = 8 * density
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (72 * density).toInt()
        }

        try {
            windowManager.addView(view, params)
            errorMessageView = view
            captureHandler.postDelayed(errorMessageTimeout, 4_000L)
        } catch (error: Exception) {
            Log.w("FloatingButtonService", "오류 안내 오버레이 표시 실패", error)
        }
    }

    private fun dismissErrorMessage() {
        captureHandler.removeCallbacks(errorMessageTimeout)
        errorMessageView?.let(::removeOverlay)
        errorMessageView = null
    }

    private fun removeOverlay(view: View?) {
        if (view == null || !::windowManager.isInitialized) return
        try {
            // 즉시 분리하여 빠른 재클릭 시에도 같은 View를 안전하게 재사용한다.
            windowManager.removeViewImmediate(view)
        } catch (error: IllegalArgumentException) {
            // 이미 분리된 View여도 다른 오버레이의 정리는 계속한다.
            Log.w("FloatingButtonService", "이미 제거된 오버레이입니다.", error)
        }
        if (view === floatingButton) isFloatingButtonVisible = false
    }

    // Foreground Service 시작
    private fun startAsForegroundService() {

        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        // 알림을 누르면 Android가 앱 진입 화면을 열 수 있도록 실행 정보를 전달한다.
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // 앱 화면 밖에서도 기능이 실행 중임을 사용자가 알 수 있게 알림을 만든다.
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("든든이 실행 중")
            .setContentText("안심 버튼을 사용할 수 있습니다.")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        // 알림을 서비스에 연결하며, Android 14부터는 등록된 specialUse 유형도 전달한다.
        // Android 14 이상
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {

            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )

        } else {

            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    // 알림 채널 생성
    private fun createNotificationChannel() {

        // 실행 상태 알림을 묶는 채널로, 사용자가 시스템 설정에서 알림을 관리할 수 있다.
        val channel = NotificationChannel(
            CHANNEL_ID,
            "든든이 Floating Button",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "든든이 안심 버튼 실행 상태 알림"
        }

        val notificationManager =
            getSystemService(NotificationManager::class.java)

        notificationManager.createNotificationChannel(channel)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (!AuthSessionRuntime.isOwner(this, sessionOwner) ||
            (intent != null && intent.getStringExtra(EXTRA_INSPECTION_OWNER) != sessionOwner)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!::windowManager.isInitialized || !Settings.canDrawOverlays(this)) {
            if (intent?.action != ACTION_PREPARE_COMPLETION) {
                Toast.makeText(this, "안심 버튼 서비스를 시작하지 못했습니다.", Toast.LENGTH_SHORT).show()
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PREPARE_COMPLETION -> stopIfIdle()
            ACTION_SCREEN_SCAN -> startScreenScan()
            ACTION_ENABLE -> restoreButton(enableRequested = true)
            else -> if (isButtonEnabled()) restoreButton() else stopIfIdle()
        }
        return if (isButtonEnabled()) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {

        destroyed = true
        if (watchingOverlayPermission) {
            getSystemService(AppOpsManager::class.java).stopWatchingMode(overlayPermissionListener)
        }
        captureHandler.removeCallbacks(overlayPermissionChanged)
        captureHandler.removeCallbacks(stopWhenIdle)
        stopForeground(STOP_FOREGROUND_REMOVE)
        completionWindows.keys.toList().forEach(::dismissCompletionWindow)
        if (settingsListenerRegistered) {
            settingsPreferences.unregisterOnSharedPreferenceChangeListener(settingsListener)
            settingsListenerRegistered = false
        }
        if (activeInstance === this) activeInstance = null
        isFloatingButtonVisible = false
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        dismissErrorMessage()
        analysisHandoffScope.cancel()
        finishScreenScan()

        // 서비스 종료 후 화면에 버튼이나 메뉴가 남지 않도록 창과 참조를 정리한다.
        floatingMenu?.animate()?.cancel()
        closingFloatingMenu?.animate()?.cancel()
        removeOverlay(floatingMenu)
        removeOverlay(closingFloatingMenu)
        removeOverlay(menuTouchBlocker)
        removeOverlay(floatingButton)
        isMenuOpen = false
        floatingMenu = null
        closingFloatingMenu = null
        menuTouchBlocker = null
        floatingButton?.setOnClickListener(null)
        floatingButton = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
