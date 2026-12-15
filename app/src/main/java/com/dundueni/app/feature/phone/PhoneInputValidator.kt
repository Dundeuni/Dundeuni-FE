package com.dundueni.app.feature.phone

object PhoneInputValidator {
    // Match the whitespace accepted by the BE's JavaScript normalizePhone().
    private val separators = Regex("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF-]")
    private val domesticNumber = Regex(
        "010[0-9]{8}|01[16789][0-9]{7,8}|02[0-9]{7,8}|" +
            "0(?:3[1-3]|4[1-4]|5[1-5]|6[1-4])[0-9]{7,8}|070[0-9]{8}",
    )

    // Matches the PB-04 phone API's domestic number formats.
    fun normalize(phone: String): String? =
        phone.takeIf { it.length <= 64 }
            ?.replace(separators, "")
            ?.takeIf(domesticNumber::matches)

    fun phoneError(phone: String): String? =
        "올바른 국내 전화번호를 입력해 주세요.".takeIf { phone.isNotBlank() && normalize(phone) == null }
}
