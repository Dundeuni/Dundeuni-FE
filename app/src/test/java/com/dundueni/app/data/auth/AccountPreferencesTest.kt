package com.dundueni.app.data.auth

import org.junit.Assert.assertEquals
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
