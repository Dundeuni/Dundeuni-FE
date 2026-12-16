package com.dundueni.app.data.auth

import android.content.Context
import com.dundueni.app.BuildConfig

internal enum class HistoryMaterialConsent(val label: String, val disclosure: String) {
    IMAGE("이미지", "분석에 사용한 전체 이미지 또는 선택 영역의 축소본과 썸네일을 보관해요. 얼굴과 글자는 자동으로 가리지 않아요."),
    TEXT("문자", "입력한 문자 또는 선택한 화면 영역에서 추출한 문자를 보관해요. 일부 개인정보를 가리지만 이름, 주소, 비표준 번호 등은 남을 수 있어요.");

    private val preferenceKey get() = "history_material_v1_" + name

    private fun preferences(context: Context, owner: String?): AccountPreferences? {
        if (!BuildConfig.HISTORY_MATERIAL_ENABLED) return null
        val session = AuthSessionRuntime.boundStore(context, owner).read()
        return session?.userId?.takeIf(String::isNotBlank)?.let { AccountPreferences(context, it) }
    }

    fun choice(context: Context, owner: String?): Boolean? =
        preferences(context, owner)?.read(preferenceKey)?.toBooleanStrictOrNull()

    fun choose(context: Context, owner: String?, allowed: Boolean): Boolean =
        preferences(context, owner)?.write(preferenceKey, allowed.toString()) == true

    fun header(context: Context, owner: String?): String? =
        VERSION.takeIf { choice(context, owner) == true }

    companion object {
        const val HEADER = "X-History-Consent"
        const val VERSION = "history-v1"
    }
}
