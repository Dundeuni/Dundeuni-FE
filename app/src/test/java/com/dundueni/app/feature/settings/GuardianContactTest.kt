package com.dundueni.app.feature.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dundueni.app.data.auth.AccountPreferences
import com.dundueni.app.ui.theme.DundueniFETheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GuardianContactTest {
    @get:Rule val compose = createComposeRule()

    @Test fun invalidContactCannotBeConfirmedAndEditCanBeCancelled() {
        val name = mutableStateOf("보호자")
        val phone = mutableStateOf("")
        var confirmed = 0
        var cancelled = 0
        compose.setContent {
            DundueniFETheme {
                GuardianContactDialog(name.value, phone.value, {}, {}, { cancelled++ }, { confirmed++ }, {})
            }
        }
        val confirm = compose.onNodeWithText("완료")
        for (invalid in listOf("", "010-****-1234", "010-a123-4567", "010-12")) {
            compose.runOnIdle { phone.value = invalid }
            confirm.assertIsNotEnabled()
        }
        compose.runOnIdle { phone.value = "010 - 1234 5678"; name.value = " " }
        confirm.assertIsNotEnabled()
        compose.runOnIdle { name.value = "보호자" }
        confirm.assertIsEnabled()
        compose.onNodeWithText("취소").performClick()
        compose.runOnIdle { assertEquals(1, cancelled); assertEquals(0, confirmed) }
        confirm.performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun accountReadsOnlyValidStringRowsAndHandlesCorruption() {
        val context = RuntimeEnvironment.getApplication()
        val account = AccountPreferences(context, "qa09-a")
        assertTrue(account.write(FAMILY_CONTACTS_KEY, """[
            {"name":" 첫째 ","phone":"010 - 1234 5678"},
            {"name":"둘째","phone":"02-123-4567"},
            {"name":"예시","phone":"010-****-5678"},
            {"name":"invalid","phone":"010x12345678"},
            {"name":" ","phone":"01012345678"},
            {"name":10,"phone":"01012345678"},
            "broken"
        ]"""))
        assertEquals(listOf("첫째" to "010 - 1234 5678", "둘째" to "02-123-4567"),
            AccountPreferences(context, "qa09-a").readFamilyContacts())
        assertNull(AccountPreferences(context, "qa09-b").readFamilyContacts())
        assertTrue(account.write(FAMILY_CONTACTS_KEY, "[{"))
        assertNull(account.readFamilyContacts())
    }
}
