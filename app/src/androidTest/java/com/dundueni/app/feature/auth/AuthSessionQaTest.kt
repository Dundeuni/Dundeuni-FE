package com.dundueni.app.feature.auth

import android.app.Activity
import android.os.SystemClock
import android.util.Base64
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.lifecycle.Lifecycle
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.*
import org.junit.*
import org.junit.Assert.*

/** 실제 Keystore 저장소와 Activity 연결을 사용하는 세션 QA. */
class AuthSessionQaTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val store get() = AuthSessionRuntime.store(context)
    private var previous: AuthSession? = null
    private lateinit var onboarding: AuthQaOnboardingState

    @Before fun prepare() {
        onboarding = AuthQaOnboardingState(context).also { it.skip() }
        previous = store.read(); store.clear()
    }
    @After fun cleanUp() {
        instrumentation.runOnMainSync {
            Stage.entries.filter { it != Stage.DESTROYED }.flatMap {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it).toList()
            }.distinct().forEach(Activity::finish)
        }
        store.clear()
        previous?.takeIf { it.isValid() }?.let(store::save)
        onboarding.restore()
    }

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        runCatching { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
    }

    private fun session(lifetime: Long = 600): AuthSession {
        fun encode(value: String) = Base64.encodeToString(value.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val expiry = System.currentTimeMillis() / 1000 + lifetime
        return AuthSession("${encode("{}")}.${encode("""{"exp":$expiry,"sub":"qa-local"}""")}.qa", AuthSessionSource.BACKEND)
    }

    @Test fun encryptedSessionRestoresAcrossStoreInstancesAndActivityRecreation() {
        val sample = session()
        store.save(sample)
        assertEquals(sample, AndroidEncryptedAuthSessionStore(context).read())
        val encrypted = context.getSharedPreferences("auth_session", 0).getString("encrypted_session", "")!!
        assertFalse(encrypted.contains(sample.accessToken))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor("빠른 검사")
            scenario.recreate()
            waitFor("빠른 검사")
            assertEquals(sample, store.read())
        }
    }

    @Test fun encryptedStoreRejectsMockSession() {
        val mock = session().copy(source = AuthSessionSource.MOCK)
        assertThrows(IllegalArgumentException::class.java) { store.save(mock) }
        assertNull(store.read())
    }

    @Test fun expiryOnResumeClearsSessionAndShowsLogin() {
        store.save(session(lifetime = 3))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor("빠른 검사")
            scenario.moveToState(Lifecycle.State.CREATED)
            SystemClock.sleep(3_200)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor("회원가입")
            assertNull(store.read())
            compose.onAllNodesWithText("빠른 검사").assertCountEquals(0)
        }
    }

    @Test fun unauthorizedOnBackgroundResumeClearsBackendSession() {
        val sample = session()
        store.save(sample)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor("빠른 검사")
            scenario.moveToState(Lifecycle.State.CREATED)
            AuthSessionRuntime.onUnauthorized(sample.accessToken)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitFor("회원가입")
            assertNull(store.read())
        }
    }
}
