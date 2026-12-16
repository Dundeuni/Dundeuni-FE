package com.dundueni.app.feature.textinput

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.dundueni.app.ui.theme.DundueniFETheme

@Preview(name = "문자 검사 · 기본 입력", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun TextInspectionInputPreview() = TextInspectionPreview("")

@Preview(name = "문자 검사 · 검사 가능", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun TextInspectionValidInputPreview() = TextInspectionPreview("배송지 확인이 필요합니다.")

@Composable
private fun TextInspectionPreview(textInput: String) {
    DundueniFETheme {
        TextInputScreen(textInput = textInput, onTextChange = {}, onInspect = {}, onClose = {})
    }
}
