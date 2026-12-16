package com.dundueni.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class AccountPreferencesTest {
    @Test fun onboardingIsRestoredForEachAccountIndependentlyOfTheDeviceFlag() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(context.getSharedPreferences("dundueni_onboarding", 0).edit()
            .putBoolean("completed", true).commit())

        val kakao = AccountPreferences(context, "kakao-user")
        val google = AccountPreferences(context, "google-user")
        assertFalse(kakao.isOnboardingCompleted())
        assertFalse(google.isOnboardingCompleted())
        assertTrue(kakao.completeOnboarding())
        assertTrue(AccountPreferences(context, "kakao-user").isOnboardingCompleted())
        assertFalse(AccountPreferences(context, "google-user").isOnboardingCompleted())

        assertTrue(google.completeOnboarding())
        assertTrue(AccountPreferences(context, "google-user").isOnboardingCompleted())
        assertFalse(AccountPreferences(context, "another-user").isOnboardingCompleted())
    }

    @Test fun accountSwitchNeverAdoptsAnotherAccountsOrLegacyData() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("dundueni_settings", 0).edit()
            .putString("family_contacts", "legacy").commit()
        val first = AccountPreferences(context, "first")
        val second = AccountPreferences(context, "second")
        assertNull(second.read("family_contacts"))
        assertTrue(first.write("family_contacts", "synthetic-a"))
        assertTrue(first.write("history", "synthetic-history-a"))
        assertNull(second.read("family_contacts"))
        assertNull(second.read("history"))
        assertTrue(second.write("family_contacts", "synthetic-b"))
        assertEquals("synthetic-a", AccountPreferences(context, "first").read("family_contacts"))
    }
}
