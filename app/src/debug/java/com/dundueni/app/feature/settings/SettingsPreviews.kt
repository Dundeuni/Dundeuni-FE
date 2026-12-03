package com.dundueni.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.tooling.preview.Preview
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.LocalEasyMode

@Preview(name = "설정 · 일반 모드", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun NormalSettingsPreview() = SettingsModePreview(easy = false)

@Preview(name = "설정 · 쉬운 모드", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun EasySettingsPreview() = SettingsModePreview(easy = true)

@Composable
private fun SettingsModePreview(easy: Boolean) = DundueniFETheme {
    CompositionLocalProvider(LocalEasyMode provides easy) {
        SettingsScreen(onNavigationSelected = {})
    }
}

@Preview(name = "보호자 등록 · 일반 모드", widthDp = 390, heightDp = 600, showBackground = true)
@Composable
private fun NormalGuardianRegistrationPreview() = GuardianContactPreview(easy = false, editing = false)

@Preview(name = "보호자 등록 · 쉬운 모드", widthDp = 390, heightDp = 600, showBackground = true)
@Composable
private fun EasyGuardianRegistrationPreview() = GuardianContactPreview(easy = true, editing = false)

@Preview(name = "보호자 수정 · 일반 모드", widthDp = 390, heightDp = 600, showBackground = true)
@Composable
private fun NormalGuardianEditPreview() = GuardianContactPreview(easy = false, editing = true)

@Preview(name = "보호자 수정 · 쉬운 모드", widthDp = 390, heightDp = 600, showBackground = true)
@Composable
private fun EasyGuardianEditPreview() = GuardianContactPreview(easy = true, editing = true)

@Composable
private fun GuardianContactPreview(easy: Boolean, editing: Boolean) = DundueniFETheme {
    CompositionLocalProvider(LocalEasyMode provides easy) {
        GuardianContactDialog(
            name = if (editing) "김든든 (보호자)" else "",
            phone = if (editing) "010-1234-5678" else "",
            onNameChange = {},
            onPhoneChange = {},
            onDismissRequest = {},
            onConfirm = {},
            onDelete = if (editing) ({}) else null,
        )
    }
}
