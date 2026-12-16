package com.dundueni.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.dundueni.app.R

internal val DundueniFont = FontFamily(Font(R.font.pretendard_medium))

private val DefaultTypography = Typography()

val Typography = Typography(
    displayLarge = DefaultTypography.displayLarge.copy(fontFamily = DundueniFont),
    displayMedium = DefaultTypography.displayMedium.copy(fontFamily = DundueniFont),
    displaySmall = DefaultTypography.displaySmall.copy(fontFamily = DundueniFont),
    headlineLarge = DefaultTypography.headlineLarge.copy(fontFamily = DundueniFont),
    headlineMedium = DefaultTypography.headlineMedium.copy(fontFamily = DundueniFont),
    headlineSmall = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp),
    titleSmall = DefaultTypography.titleSmall.copy(fontFamily = DundueniFont),
    bodyLarge = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontFamily = DundueniFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
)
