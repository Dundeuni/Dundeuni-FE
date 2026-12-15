package com.dundueni.app.feature.phone

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

internal fun dialPhone(
    context: Context,
    phone: String,
    official: Boolean = false,
    onInvalid: () -> Unit = {
        Toast.makeText(context, "전화번호를 확인해 주세요.", Toast.LENGTH_SHORT).show()
    },
) {
    val number = if (official && (phone == "112" || phone == "118")) phone
        else PhoneInputValidator.normalize(phone)
    if (number == null) {
        onInvalid()
        return
    }

    try {
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "전화 앱을 찾을 수 없어요.", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, "전화 앱을 열 수 없어요.", Toast.LENGTH_SHORT).show()
    }
}
