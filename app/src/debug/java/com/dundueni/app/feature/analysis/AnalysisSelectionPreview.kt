package com.dundueni.app.feature.analysis

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import com.dundueni.app.data.remote.api.PhotoBox
import com.dundueni.app.data.remote.api.PhotoCandidate
import com.dundueni.app.data.remote.api.PhotoImage
import com.dundueni.app.data.remote.api.PhotoUpload
import com.dundueni.app.feature.history.HistoryType
import com.dundueni.app.ui.theme.DundueniFETheme
import com.dundueni.app.ui.theme.LocalEasyMode

private const val PREVIEW_ORIGINAL_ID = "whole-image"
private const val PREVIEW_FIRST_PHOTO_ID = "photo-1"

@Preview(name = "검사 대상 선택 · 사진 후보 2개", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun PhotoCandidatesPreview() = SelectionPreview(withCandidates = true)

@Preview(name = "검사 대상 선택 · 사진 후보 없음", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun WholeImagePreview() = SelectionPreview(withCandidates = false)

@Preview(name = "AI 화면 검사 · 전체 이미지 선택", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun WholeScreenSelectionPreview() = SelectionPreview(
    withCandidates = true,
    historyType = HistoryType.SCREEN,
    initialSelectionElementId = PREVIEW_ORIGINAL_ID,
)

@Preview(name = "AI 화면 검사 · 사진 부분 선택", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun ScreenPhotoRegionSelectionPreview() = SelectionPreview(
    withCandidates = true,
    historyType = HistoryType.SCREEN,
    initialSelectionElementId = PREVIEW_FIRST_PHOTO_ID,
)

@Preview(name = "AI 화면 검사 · 쉬운 모드 · 전체 이미지 선택", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyWholeScreenSelectionPreview() = SelectionPreview(
    withCandidates = true,
    historyType = HistoryType.SCREEN,
    initialSelectionElementId = PREVIEW_ORIGINAL_ID,
    easyMode = true,
)

@Preview(name = "AI 화면 검사 · 쉬운 모드 · 사진 부분 선택", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyScreenPhotoRegionSelectionPreview() = SelectionPreview(
    withCandidates = true,
    historyType = HistoryType.SCREEN,
    initialSelectionElementId = PREVIEW_FIRST_PHOTO_ID,
    easyMode = true,
)

@Preview(name = "AI 화면 검사 · 쉬운 모드 · 사진 후보 없음", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyScreenNoPhotoCandidatesPreview() = SelectionPreview(
    withCandidates = false,
    historyType = HistoryType.SCREEN,
    easyMode = true,
)

@Preview(name = "이미지 검사 · 쉬운 모드 · 전체 이미지 선택", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyWholeImageSelectionPreview() = SelectionPreview(
    withCandidates = true,
    initialSelectionElementId = PREVIEW_ORIGINAL_ID,
    easyMode = true,
)

@Preview(name = "이미지 검사 · 쉬운 모드 · 사진 부분 선택", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyPhotoRegionSelectionPreview() = SelectionPreview(
    withCandidates = true,
    initialSelectionElementId = PREVIEW_FIRST_PHOTO_ID,
    easyMode = true,
)

@Preview(name = "이미지 검사 · 쉬운 모드 · 사진 후보 없음", widthDp = 390, heightDp = 1200, showBackground = true)
@Composable
private fun EasyPhotoNoCandidatesPreview() = SelectionPreview(withCandidates = false, easyMode = true)

@Composable
private fun SelectionPreview(
    withCandidates: Boolean,
    historyType: HistoryType = HistoryType.IMAGE,
    initialSelectionElementId: String? = null,
    easyMode: Boolean = false,
) {
    val preview = remember { samplePreviewBitmap() }
    val upload = remember(withCandidates) {
        PhotoUpload(
            uploadId = "preview-upload",
            image = PhotoImage(width = preview.width, height = preview.height),
            original = PhotoCandidate(elementId = PREVIEW_ORIGINAL_ID),
            elements = if (withCandidates) listOf(
                PhotoCandidate(elementId = PREVIEW_FIRST_PHOTO_ID, bbox = PhotoBox(24, 76, 144, 132)),
                PhotoCandidate(elementId = "photo-2", bbox = PhotoBox(192, 76, 144, 132)),
            ) else emptyList(),
        )
    }
    var result by remember { mutableStateOf<AnalysisUiState.ScreenSuccess?>(null) }
    DundueniFETheme {
        CompositionLocalProvider(LocalEasyMode provides easyMode) {
            AnalysisFlowScreen(
                state = result ?: AnalysisUiState.Selection(upload, preview),
                onRetry = {},
                onClose = { result = null },
                onHome = { result = null },
                historyType = historyType,
                initialSelectionElementId = initialSelectionElementId,
                onChoosePhoto = { _, resultType ->
                    result = when (resultType) {
                        ScreenResultType.IMAGE -> screenState(text = null, resultType = resultType)
                        ScreenResultType.TEXT -> screenState(image = null, resultType = resultType)
                        null -> null
                    }
                },
            )
        }
    }
}

private fun samplePreviewBitmap(): Bitmap {
    val bitmap = Bitmap.createBitmap(360, 248, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(Color.WHITE)
    paint.color = Color.rgb(17, 27, 43)
    canvas.drawRect(0f, 0f, 360f, 56f, paint)
    paint.color = Color.rgb(233, 238, 251)
    canvas.drawRect(24f, 76f, 168f, 208f, paint)
    canvas.drawRect(192f, 76f, 336f, 208f, paint)
    paint.color = Color.rgb(2, 102, 255)
    canvas.drawCircle(96f, 125f, 24f, paint)
    canvas.drawCircle(264f, 125f, 24f, paint)
    paint.color = Color.rgb(100, 105, 121)
    canvas.drawRect(51f, 175f, 141f, 183f, paint)
    canvas.drawRect(219f, 175f, 309f, 183f, paint)
    return bitmap
}
