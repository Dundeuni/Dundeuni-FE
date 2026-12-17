package com.dundueni.app.feature.capture

import android.app.Activity
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.ResultReceiver
import android.util.Base64
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowMetrics
import android.widget.ImageButton
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.data.model.ImageInput
import com.dundueni.app.feature.analysis.AnalysisActivity
import com.dundueni.app.feature.analysis.AnalysisInputProcessor
import com.dundueni.app.feature.analysis.bindInspectionOwner
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.feature.floatingbutton.FloatingButtonPreferences
import com.dundueni.app.feature.floatingbutton.FloatingButtonService
import com.dundueni.app.feature.payment.BasicInspectionQuota
import com.dundueni.app.feature.photopicker.PhotoPickerActivity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [CaptureSafetyRoboTest.QaProjectionManager::class, CaptureSafetyRoboTest.QaProjection::class, CaptureSafetyRoboTest.QaWindowMetrics::class])
class CaptureSafetyRoboTest {
    private val context = RuntimeEnvironment.getApplication()
    private var session: AuthSession? = null
    private val runtimeField = AuthSessionRuntime::class.java.getDeclaredField("store").apply { isAccessible = true }
    private var previous: Any? = null

    @Before fun setUp() {
        previous = runtimeField.get(null)
        runtimeField.set(null, object : AuthSessionStore {
            override fun read() = session
            override fun save(session: AuthSession) { this@CaptureSafetyRoboTest.session = session }
            override fun clear() { session = null }
        })
    }

    @After fun restore() { runtimeField.set(null, previous) }

    @Test fun overlaySettingsLaunchFailureClearsTheIntentAndAllowsRetry() {
        val owner = login("one")
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val launcher = object : ActivityResultLauncher<Intent>() {
            override val contract = ActivityResultContracts.StartActivityForResult()
            var attempts = 0
            override fun launch(input: Intent, options: ActivityOptionsCompat?) {
                attempts++
                throw ActivityNotFoundException()
            }
            override fun unregister() = Unit
        }
        activity.setField("restoredOwner", owner)
        activity.setField("overlayPermissionLauncher", launcher)
        repeat(2) {
            activity.call("onFloatingButtonChange", true)
            assertEquals(null, activity.field<Any?>("pendingOverlayAction"))
            assertFalse(FloatingButtonManager.isUserEnabled(context))
            assertNull(shadowOf(context).nextStartedService)
        }
        assertEquals(2, launcher.attempts)
        activity.finish()
    }

    @Test fun nestedOverlayOwnersKeepOneButtonAndRevocationStopsTheService() = withFloatingService { service, owner ->
        service.enableButton(owner)
        val original = service.field<ImageButton>("floatingButton")
        service.enableButton(owner)
        assertTrue(original === service.field<ImageButton>("floatingButton"))

        FloatingButtonManager.suspendForActivity("first")
        FloatingButtonManager.suspendForActivity("second")
        try {
            assertFalse(FloatingButtonService.isFloatingButtonVisible)
            val request = service.scan(owner)
            request.receiver().send(MediaProjectionTestActivity.PERMISSION_OPENED, null)
            request.receiver().send(MediaProjectionTestActivity.PERMISSION_CANCELLED, null)
            idle()
            assertFalse(shadowOf(service).isStoppedBySelf)
            FloatingButtonManager.resumeForActivity("first")
            assertFalse(FloatingButtonService.isFloatingButtonVisible)
        } finally {
            FloatingButtonManager.resumeForActivity("first")
            FloatingButtonManager.resumeForActivity("second")
        }
        assertTrue(FloatingButtonService.isFloatingButtonVisible)
        ShadowSettings.setCanDrawOverlays(false)
        val appOps = context.getSystemService(AppOpsManager::class.java)
        shadowOf(appOps).setMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), context.packageName, AppOpsManager.MODE_IGNORED)
        idle()
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(FloatingButtonManager.isUserEnabled(context))
    }

    @Test fun menuDispatchesEveryDestinationOnlyOnceAndCloses() = withFloatingService { service, owner ->
        service.enableButton(owner)
        for ((label, expected) in listOf(
            "AI 화면 검사" to "MediaProjectionTestActivity",
            "이미지 검사" to "PhotoPickerActivity",
            "텍스트 검사" to "TextInputActivity",
            "전화번호 검사" to "PhoneInputActivity",
        )) {
            service.field<ImageButton>("floatingButton").performClick()
            val menu = service.field<ViewGroup>("floatingMenu")
            val item = checkNotNull(menu.findViewsWithText(label))
            item.performClick()
            item.performClick()
            val target = checkNotNull(shadowOf(context).nextStartedActivity)
            assertTrue(target.component!!.className.endsWith(expected))
            assertNull(shadowOf(context).nextStartedActivity)
            assertFalse(service.field<Boolean>("isMenuOpen"))
            if (expected == "MediaProjectionTestActivity") {
                target.receiver().send(MediaProjectionTestActivity.PERMISSION_CANCELLED, null)
                idle()
            }
            idle(500)
        }
    }

    @Test fun dragIsClampedAndSnapsOnlyWhenUnlockedAndCancelDoesNotOpenMenu() = withFloatingService { service, owner ->
        service.enableButton(owner)
        val button = service.field<ImageButton>("floatingButton")
        val params = button.layoutParams as WindowManager.LayoutParams
        val leftEdge = service.resources.displayMetrics.widthPixels - params.width
        val verticalLimit = (service.resources.displayMetrics.heightPixels - params.height) / 2
        val initial = params.x
        button.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        button.touch(MotionEvent.ACTION_MOVE, -5000f, 5000f)
        button.touch(MotionEvent.ACTION_UP, -5000f, 5000f)
        assertEquals(initial, params.x)
        assertFalse(service.field<Boolean>("isMenuOpen"))
        context.getSharedPreferences(FloatingButtonPreferences.PREFERENCES_NAME, 0)
            .edit().putBoolean("edge_snap", false).apply()
        button.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        val beyondCenter = 100f - leftEdge * .85f
        button.touch(MotionEvent.ACTION_MOVE, beyondCenter, 5000f)
        assertTrue(params.x in 1 until leftEdge)
        assertEquals(verticalLimit, params.y)
        button.touch(MotionEvent.ACTION_UP, beyondCenter, 5000f)
        idle(500)
        assertEquals(leftEdge, params.x)
        button.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        button.touch(MotionEvent.ACTION_MOVE, 5000f, -5000f)
        assertEquals(0, params.x)
        assertEquals(-verticalLimit, params.y)
        button.touch(MotionEvent.ACTION_CANCEL, 5000f, -5000f)
        assertFalse(service.field<Boolean>("isMenuOpen"))
        button.touch(MotionEvent.ACTION_DOWN, 100f, 100f)
        button.touch(MotionEvent.ACTION_UP, 102f, 101f)
        assertTrue(service.field<Boolean>("isMenuOpen"))
    }

    @Test fun staleApprovalAndDuplicateApprovalCannotStartOrBindCaptureTwice() = withFloatingService { service, owner ->
        service.enableButton(owner)
        val old = service.scan(owner)
        old.receiver().send(MediaProjectionTestActivity.PERMISSION_CANCELLED, null)
        idle()
        val current = service.scan(owner)
        assertNotEquals(old.token(), current.token())
        assertFalse(FloatingButtonService.claimCaptureApproval(old.token()))
        assertFalse(FloatingButtonService.hasClaimedCaptureApproval(current.token()))
        old.receiver().send(MediaProjectionTestActivity.PERMISSION_APPROVED, null)
        idle()
        assertTrue(FloatingButtonService.claimCaptureApproval(current.token()))
        assertFalse(FloatingButtonService.claimCaptureApproval(current.token()))
        val application = shadowOf(context)
        application.setThrowInBindService(SecurityException("synthetic bind denial"))
        try {
            repeat(2) { current.receiver().send(MediaProjectionTestActivity.PERMISSION_APPROVED, null) }
            idle()
            assertFalse(FloatingButtonService.hasClaimedCaptureApproval(current.token()))
            assertFalse(service.field<Boolean>("scanInProgress"))
            assertTrue(FloatingButtonService.isFloatingButtonVisible)
            assertNull(application.nextStartedService)
            assertEquals(BasicInspectionQuota.LIMIT, checkNotNull(BasicInspectionQuota.current(context)).remaining())
        } finally {
            application.setThrowInBindService(null)
        }
        assertNotEquals(current.token(), service.scan(owner).token())
    }

    @Test fun approvedRequestTimesOutEvenIfPermissionActivityNeverReportsItsDestruction() = withFloatingService { service, owner ->
        service.enableButton(owner)
        val request = service.scan(owner)
        request.receiver().send(MediaProjectionTestActivity.PERMISSION_OPENED, null)
        idle(20_000)
        assertTrue(service.field<Boolean>("scanInProgress"))
        assertTrue(FloatingButtonService.claimCaptureApproval(request.token()))
        idle(9999)
        assertTrue(service.field<Boolean>("scanInProgress"))
        idle(1)
        assertFalse(service.field<Boolean>("scanInProgress"))
        assertTrue(FloatingButtonService.isFloatingButtonVisible)
        request.receiver().send(MediaProjectionTestActivity.PERMISSION_APPROVED, null)
        idle()
        assertNotEquals(request.token(), service.scan(owner).token())
    }


    @Test fun resizedFrameDeadlineAndStopReleaseResourcesAndRejectLateResults() = withFloatingService { floating, owner ->
        val request = floating.scan(owner)
        val controller = Robolectric.buildService(MediaProjectionService::class.java).create()
        val service = controller.get()
        try {
            service.startApprovedCapture(request, owner)
            val platform = Shadow.extract<QaProjection>(service.field<MediaProjection>("mediaProjection"))
            val displayId = service.field<VirtualDisplay>("virtualDisplay").display.displayId
            val initialReader = service.field<ImageReader>("imageReader")
            checkNotNull(platform.listener).onCapturedContentResize(48, 40)
            val resized = service.field<ImageReader>("imageReader")
            assertNotEquals(initialReader, resized)
            assertEquals(48, resized.width)
            assertEquals(40, resized.height)
            assertThrows(IllegalStateException::class.java) { initialReader.acquireLatestImage() }

            val results = mutableListOf<Result<ImageInput.ScreenCapture>>()
            service.requestCapture { results.add(it); service.stopSession() }
            val activeReader = service.field<ImageReader>("imageReader")
            assertEquals(48, activeReader.width)
            assertEquals(40, activeReader.height)
            idle(4999)
            assertTrue(results.isEmpty())
            idle(1)
            assertEquals(1, results.size)
            assertTrue(results.single().isFailure)
            service.stopSession()
            assertNull(platform.listener)
            assertEquals(1, platform.stopCount)
            assertNull(service.field<Any?>("imageReader"))
            assertNull(service.field<Any?>("virtualDisplay"))
            assertThrows(IllegalStateException::class.java) { activeReader.acquireLatestImage() }
            assertNull(context.getSystemService(DisplayManager::class.java).getDisplay(displayId))
            val late = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
            service.call("completeCapture", ImageInput.ScreenCapture(late))
            assertTrue(late.isRecycled)
            assertEquals(1, results.size)
            assertTrue(shadowOf(service).isForegroundStopped)
        } finally {
            controller.destroy()
        }
    }

    @Test fun disconnectedCaptureStopsAtFifteenSeconds() = withFloatingService { floating, owner ->
        val request = floating.scan(owner)
        val controller = Robolectric.buildService(MediaProjectionService::class.java).create()
        val service = controller.get()
        try {
            service.startApprovedCapture(request, owner)
            // Drop the client watchdog; the independently controlled projection receives no bind.
            request.receiver().send(MediaProjectionTestActivity.PERMISSION_CANCELLED, null)
            idle()
            idle(14_999)
            assertFalse(shadowOf(service).isStoppedBySelf)
            idle(1)
            assertTrue(shadowOf(service).isStoppedBySelf)
            assertTrue(shadowOf(service).getNotificationShouldRemoved())
        } finally {
            controller.destroy()
        }
    }

    private fun MediaProjectionService.startApprovedCapture(request: Intent, owner: String) {
        val start = Intent(context, javaClass).bindInspectionOwner(context, owner)
            .putExtra(MediaProjectionService.EXTRA_REQUEST_TOKEN, request.token())
            .putExtra(MediaProjectionService.EXTRA_RESULT_CODE, Activity.RESULT_OK)
            .putExtra(MediaProjectionService.EXTRA_DATA, Intent())
        assertTrue(FloatingButtonService.claimCaptureApproval(request.token()))
        onStartCommand(start, 0, 1)
        assertEquals(ShadowLog.getLogsForTag("MediaProjectionService").mapNotNull { it.throwable?.stackTraceToString() }.joinToString(),
            MediaProjectionService.SessionState.ACTIVE, sessionState)
    }

    @Test fun notificationIdsAndTypesAreDistinctAndSignedOutEntryCannotBypassSession() = withFloatingService { floating, owner ->
        val request = floating.scan(owner)
        val controller = Robolectric.buildService(MediaProjectionService::class.java).create()
        val projection = controller.get()
        try {
            projection.startApprovedCapture(request, owner)
            val floatingShadow = shadowOf(floating)
            val projectionShadow = shadowOf(projection)
            assertEquals(1001, floatingShadow.lastForegroundNotificationId)
            assertEquals(1002, projectionShadow.lastForegroundNotificationId)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, floating.foregroundServiceType)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, projection.foregroundServiceType)
            val first = floatingShadow.lastForegroundNotification.contentIntent
            val second = projectionShadow.lastForegroundNotification.contentIntent
            assertNotEquals(first, second)
            shadowOf(context).clearNextStartedActivities()
            session = null
            context.getSharedPreferences("dundueni_onboarding", 0).edit().putBoolean("completed", true).apply()
            for (tap in listOf(first, second)) {
                tap.send()
                val intent = checkNotNull(shadowOf(context).nextStartedActivity)
                assertEquals(MainActivity::class.java.name, intent.component!!.className)
                val main = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
                idle()
                assertTrue(shadowOf(main.get()).nextStartedActivity.component!!.className.endsWith("LoginActivity"))
                main.pause().stop().destroy()
            }
        } finally {
            controller.destroy()
        }
    }


    @Test fun pickerResultGrantsReadOnExactlyOneUriAndIsConsumedOnce() {
        val owner = login("one")
        val pickerIntent = Intent(context, PhotoPickerActivity::class.java).bindInspectionOwner(context, owner)
            .putExtra(PhotoPickerActivity.EXTRA_OPEN_PICKER, true)
        val controller = Robolectric.buildActivity(PhotoPickerActivity::class.java, pickerIntent).setup()
        val picker = controller.get()
        try {
            val shadowPicker = shadowOf(picker)
            awaitMainWork { shadowPicker.peekNextStartedActivityForResult() != null }
            val launch = checkNotNull(shadowPicker.nextStartedActivityForResult)
            val uri = android.net.Uri.parse("content://qa.provider/one.png")
            val result = Intent().setData(uri)
            repeat(2) {
                picker.activityResultRegistry.dispatchResult(launch.requestCode, Activity.RESULT_OK, result)
                idle()
            }
            val starts = generateSequence { shadowOf(picker).nextStartedActivity }.toList()
            val target = starts.single { it.component?.className == AnalysisActivity::class.java.name }
            assertEquals(AnalysisActivity::class.java.name, target.component!!.className)
            assertEquals(uri, target.data)
            assertEquals(1, target.clipData!!.itemCount)
            assertEquals(uri, target.clipData!!.getItemAt(0).uri)
            assertTrue(target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertTrue(picker.isFinishing)
            val relaunched = generateSequence { shadowOf(picker).nextStartedActivityForResult }
                .any { it.requestCode >= 0 }
            assertFalse(relaunched)
            assertEquals(BasicInspectionQuota.LIMIT, checkNotNull(BasicInspectionQuota.current(context)).remaining())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun cancelledHandoffCannotDeliverImageOrFinishTheNextScan() = withFloatingService { service, owner ->
        service.enableButton(owner)
        val first = service.scan(owner)
        assertTrue(FloatingButtonService.claimCaptureApproval(first.token()))
        val bitmap = Bitmap.createBitmap(48, 40, Bitmap.Config.ARGB_8888)
        val captureReady = FloatingButtonService::class.java.declaredMethods.single { it.name == "onScreenCaptureReady" }
            .apply { isAccessible = true }
        val finish = FloatingButtonService::class.java.declaredMethods.single { it.name == "finishScreenScan" }
            .apply { isAccessible = true }
        captureReady.invoke(service, ImageInput.ScreenCapture(bitmap), service.field<Int>("scanGeneration"))
        finish.invoke(service, null, false)
        val next = service.scan(owner)
        awaitMainWork { bitmap.isRecycled }
        assertTrue(service.field<Boolean>("scanInProgress"))
        assertEquals(next.token(), service.field<String>("scanToken"))
        assertNull(shadowOf(context).nextStartedActivity)
        assertTrue(AnalysisActivity.captureDirectory(context, owner).listFiles().orEmpty().isEmpty())
    }

    @Test fun missingPhotoUriFailsLocallyAndAReplacementIsReadable() = runBlocking {
        val resolver = context.contentResolver
        val processor = AnalysisInputProcessor(resolver, context.cacheDir)
        val missing = android.net.Uri.parse("content://qa.invalid/expired.jpg")
        assertTrue(runCatching { processor.preparePhotoUpload(ImageInput.PhotoPicker(missing)) }.isFailure)
        val replacement = android.net.Uri.parse("content://qa.invalid/replacement.png")
        val bytes = ByteArrayOutputStream()
        Bitmap.createBitmap(48, 40, Bitmap.Config.ARGB_8888).let {
            it.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            it.recycle()
        }
        shadowOf(resolver).registerInputStreamSupplier(replacement) { ByteArrayInputStream(bytes.toByteArray()) }
        assertNotNull(processor.preparePhotoUpload(ImageInput.PhotoPicker(replacement)))
        assertEquals(BasicInspectionQuota.LIMIT, checkNotNull(BasicInspectionQuota.current(context)).remaining())
    }

    private inline fun withFloatingService(block: (FloatingButtonService, String) -> Unit) {
        val owner = login("one")
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(FloatingButtonService::class.java).create()
        try {
            block(controller.get(), owner)
        } finally {
            controller.destroy()
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    private fun FloatingButtonService.enableButton(owner: String) {
        onStartCommand(Intent(context, javaClass).bindInspectionOwner(context, owner)
            .setAction(FloatingButtonService.ACTION_ENABLE), 0, 1)
    }

    private fun FloatingButtonService.scan(owner: String): Intent {
        onStartCommand(Intent(context, javaClass).bindInspectionOwner(context, owner)
            .setAction(FloatingButtonService.ACTION_SCREEN_SCAN), 0, 2)
        return checkNotNull(shadowOf(context).nextStartedActivity)
    }

    private fun Intent.token() = getStringExtra(MediaProjectionService.EXTRA_REQUEST_TOKEN)

    @Suppress("DEPRECATION")
    private fun Intent.receiver() =
        checkNotNull(getParcelableExtra<ResultReceiver>(MediaProjectionTestActivity.EXTRA_RECEIVER))

    private fun ViewGroup.findViewsWithText(text: String): View? {
        val matches = arrayListOf<View>()
        findViewsWithText(matches, text, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return matches.firstOrNull()?.parent as? View
    }

    private fun View.touch(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0, 0, action, x, y, 0)
        try { dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun awaitMainWork(done: () -> Boolean) {
        repeat(100) {
            if (done()) return
            Thread.sleep(10)
            idle(16)
        }
        assertTrue(done())
    }

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

    private fun Any.setField(name: String, value: Any?) =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)

    private fun Any.call(name: String, value: Any?) =
        javaClass.declaredMethods.single { it.name == name || it.name.startsWith("$name-") }.apply { isAccessible = true }.invoke(this, value)


    @Implements(WindowMetrics::class)
    class QaWindowMetrics {
        @Implementation fun getBounds(): Rect = Rect(0, 0, 1080, 2400)
    }

    @Implements(MediaProjectionManager::class)
    class QaProjectionManager {
        @Implementation fun getMediaProjection(resultCode: Int, data: Intent): MediaProjection =
            Shadow.newInstanceOf(MediaProjection::class.java)
    }

    @Implements(MediaProjection::class)
    class QaProjection {
        var listener: MediaProjection.Callback? = null
            private set
        var stopCount = 0
            private set

        @Implementation fun registerCallback(callback: MediaProjection.Callback, handler: Handler) {
            listener = callback
        }

        @Implementation fun unregisterCallback(callback: MediaProjection.Callback) {
            check(listener === callback)
            listener = null
        }

        @Implementation fun createVirtualDisplay(
            name: String, width: Int, height: Int, densityDpi: Int, flags: Int, surface: Surface,
            callback: VirtualDisplay.Callback?, handler: Handler?,
        ): VirtualDisplay = RuntimeEnvironment.getApplication().getSystemService(DisplayManager::class.java)
            .createVirtualDisplay(name, width, height, densityDpi, surface, 0)

        @Implementation fun stop() {
            stopCount++
        }
    }

    private fun login(id: String): String {
        val payload = Base64.encodeToString("""{"exp":4102444800,"sid":"$id"}""".toByteArray(), Base64.NO_WRAP or Base64.URL_SAFE)
        val value = AuthSession("synthetic.$payload.synthetic", AuthSessionSource.BACKEND, userId = id)
        session = value
        return value.localId
    }
}
