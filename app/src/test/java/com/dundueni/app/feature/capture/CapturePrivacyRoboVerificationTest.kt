package com.dundueni.app.feature.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.util.Base64
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionSource
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.data.auth.SessionArtifacts
import com.dundueni.app.feature.analysis.AnalysisActivity
import com.dundueni.app.feature.analysis.bindInspectionOwner
import com.dundueni.app.feature.analysisresult.AnalysisResult
import com.dundueni.app.feature.analysisresult.RiskLevel
import com.dundueni.app.feature.history.HistoryStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CapturePrivacyRoboVerificationTest {
    private val context = RuntimeEnvironment.getApplication()
    private var session: AuthSession? = null
    private val runtimeField = AuthSessionRuntime::class.java.getDeclaredField("store").apply { isAccessible = true }
    private var previous: Any? = null

    @Before fun setUp() {
        previous = runtimeField.get(null)
        runtimeField.set(null, object : AuthSessionStore {
            override fun read() = session
            override fun save(session: AuthSession) { this@CapturePrivacyRoboVerificationTest.session = session }
            override fun clear() { session = null }
        })
    }

    @After fun restore() { runtimeField.set(null, previous) }

    @Test fun noProjectionOrCaptureServiceBeforeConsentOrOnCancel() {
        val events = mutableListOf<Int>()
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                events.add(resultCode)
                @Suppress("DEPRECATION")
                resultData?.getParcelable<ResultReceiver>(MediaProjectionTestActivity.EXTRA_REPLY)?.send(Activity.RESULT_OK, null)
            }
        }
        val owner = login("one")
        val intent = Intent(context, MediaProjectionTestActivity::class.java).bindInspectionOwner(context, owner)
            .putExtra(MediaProjectionTestActivity.EXTRA_RECEIVER, receiver)
        val controller = Robolectric.buildActivity(MediaProjectionTestActivity::class.java, intent).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = checkNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertTrue(dialog.isShowing)
        val dialogShadow = shadowOf(dialog)
        assertTrue(dialogShadow.message.toString().contains("검사 대상 선택 전에 전체 화면 캡처 이미지가 분석 서버로 전송"))
        assertNull(shadowOf(controller.get()).nextStartedActivityForResult)
        assertNull(shadowOf(context).nextStartedService)
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        assertNull(shadowOf(controller.get()).nextStartedActivityForResult)
        assertNull(shadowOf(context).nextStartedService)
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(MediaProjectionTestActivity.PERMISSION_OPENED, MediaProjectionTestActivity.PERMISSION_CANCELLED), events)
    }

    @Test fun staleAccountFileCannotBeOpenedAndSameAccountOrphansArePurgedAtStartup() {
        val first = login("one")
        val firstDir = AnalysisActivity.captureDirectory(context, first)
        val old = File.createTempFile("capture_", ".png", firstDir).apply { writeText("synthetic") }
        assertEquals(old.absoluteFile, AnalysisActivity.resolveCapture(context, first, old.name))
        val second = login("two")
        assertNull(AnalysisActivity.resolveCapture(context, first, old.name))
        assertNull(AnalysisActivity.resolveCapture(context, second, "../$first/${old.name}"))
        assertNull(AnalysisActivity.resolveCapture(context, second, old.name))
        assertThrows(IllegalArgumentException::class.java) { AnalysisActivity.forCapture(context, old, second) }
        val sameAccountOrphan = File.createTempFile("capture_", ".png", AnalysisActivity.captureDirectory(context, second))
        SessionArtifacts.discardUnowned(context, second)
        assertFalse(old.exists())
        assertFalse(sameAccountOrphan.exists())
    }

    @Test fun captureCanBeOpenedWhenAndroidCachePathHasAnAlias() {
        val alias = object : android.content.ContextWrapper(context) {
            override fun getCacheDir() = File(context.cacheDir, ".")
        }
        val owner = login("one")
        val capture = File.createTempFile("capture_", ".png", AnalysisActivity.captureDirectory(alias, owner))
        assertEquals(capture, AnalysisActivity.resolveCapture(alias, owner, capture.name))
        assertEquals(capture.name, AnalysisActivity.forCapture(alias, capture, owner)
            .getStringExtra("analysis_capture_filename"))
    }

    @Test fun captureSurvivesRecreationAndIsRemovedOnFinish() {
        val owner = login("one")
        val file = File.createTempFile("capture_", ".png", AnalysisActivity.captureDirectory(context, owner))
            .apply { writeText("invalid synthetic PNG") }
        val controller = Robolectric.buildActivity(
            AnalysisActivity::class.java, AnalysisActivity.forCapture(context, file, owner),
        ).setup()
        assertTrue(file.isFile)
        controller.recreate()
        assertTrue(file.isFile)
        controller.get().finish()
        controller.pause().stop().destroy()
        assertFalse(file.exists())
    }

    @Test fun localHistoryClearsOnlyTheActiveAccountAndReportsMissingAccount() {
        login("one")
        val first = HistoryStore.forAccount(context)
        assertTrue(first.save(AnalysisResult("first", RiskLevel.SAFE, "")))
        login("two")
        val second = HistoryStore.forAccount(context)
        assertTrue(second.save(AnalysisResult("second", RiskLevel.SAFE, "")))
        assertTrue(second.clear())
        assertTrue(second.read().isEmpty())
        assertEquals("first", first.read().single().id)
        session = null
        assertFalse(HistoryStore.forAccount(context).clear())
    }

    private fun login(id: String): String {
        val payload = Base64.encodeToString("""{"exp":4102444800,"sid":"$id"}""".toByteArray(), Base64.NO_WRAP or Base64.URL_SAFE)
        val value = AuthSession("synthetic.$payload.synthetic", AuthSessionSource.BACKEND, userId = id)
        session = value
        return value.localId
    }
}
