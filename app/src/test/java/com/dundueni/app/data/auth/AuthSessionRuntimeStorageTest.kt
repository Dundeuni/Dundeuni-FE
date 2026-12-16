package com.dundueni.app.data.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AuthSessionRuntimeStorageTest {
    @Test fun unreadableSessionDoesNotTriggerSignedOutOrArtifactCleanup() {
        val context = RuntimeEnvironment.getApplication()
        val owner = UUID.randomUUID().toString()
        val delivery = SessionArtifacts.directory(context, "analysis-result-delivery", owner)
        assertTrue(delivery.mkdirs())
        val prefs = context.getSharedPreferences("auth_session", 0)
        assertTrue(prefs.edit().putString("encrypted_session", "unreadable").commit())

        val sessions = AuthSessionRuntime.store(context)
        assertNull(sessions.read())
        assertFalse(AuthSessionRuntime.isSignedOut(context))
        assertFalse(AuthSessionRuntime.hasSessionEnded(context, owner))
        assertTrue(prefs.contains("encrypted_session"))
        assertTrue(delivery.exists())

        sessions.clear()
        assertTrue(AuthSessionRuntime.isSignedOut(context))
        assertTrue(AuthSessionRuntime.hasSessionEnded(context, owner))
        assertFalse(delivery.exists())
    }
}
