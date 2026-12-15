package com.dundueni.app.feature.phone

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneDialerTest {
    @Test fun normalizationMatchesTheDomesticApiContract() {
        assertEquals("021234567", PhoneInputValidator.normalize(" 02 - 123 4567 "))
        assertEquals("01012345678", PhoneInputValidator.normalize("010\u00A01234\u30005678"))
        for (input in listOf("", " ", "1234567", "02123456", "010123456789", "0101234567890",
            "+82 10-1234-5678", "821012345678", "010x12345678", "010-****-5678")) {
            assertNull(input, PhoneInputValidator.normalize(input))
        }
    }

    @Test fun sendsOnlyValidatedNumbersToActionDial() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val receiver = shadowOf(activity)
            val targets = mapOf(" 02 - 123 4567 " to "021234567", "112" to "112", "118" to "118")
            for ((input, number) in targets) {
                dialPhone(activity, input, official = input.length == 3)
                val intent = requireNotNull(receiver.nextStartedActivity)
                assertEquals(Intent.ACTION_DIAL, intent.action)
                assertEquals("tel:$number", intent.dataString)
            }
            for (number in listOf("112", "0101", "010-*1234-5678", "010-a1234-5678")) {
                var explained = false
                dialPhone(activity, number) { explained = true }
                assertTrue(explained)
                assertNull(receiver.nextStartedActivity)
            }
        }
    }

    @Test fun missingDialerShowsAnExplanation() {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startActivity(intent: Intent) {
                throw ActivityNotFoundException()
            }
        }
        dialPhone(context, "118", official = true)
        assertEquals("전화 앱을 찾을 수 없어요.", ShadowToast.getTextOfLatestToast())
    }
}
