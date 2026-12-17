package com.dundueni.app.feature.photopicker

import android.os.Bundle
import com.dundueni.app.feature.analysis.requireInspectionOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.feature.payment.showLimitIfExhausted
import java.util.UUID

// 버튼 누르면 사진 선택 화면이 뜨고, 사진 선택 후 uri를 받아오는 테스트용 Activity
/**
 * 플로팅 메뉴의 이미지 검사 요청을 받아 사진 선택 화면을 여는 Activity다.
 * 시스템 Photo Picker는 사용자가 공유할 사진을 직접 고르는 선택 화면이다.
 * EXTRA_OPEN_PICKER로 화면 진입 직후 선택기를 열지 여부를 전달받는다.
 * 내부 호출의 실행 요청과 유효한 세션이 모두 필요하다.
 * 실제 선택 결과 수신과 분석 화면 이동은 PhotoPickerTestScreen이 담당한다.
 */
class PhotoPickerActivity : ComponentActivity() {
    private val overlayOwner = "photo-picker:${UUID.randomUUID()}"

    companion object {
        const val EXTRA_OPEN_PICKER = "com.dundueni.app.extra.OPEN_PHOTO_PICKER"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!intent.getBooleanExtra(EXTRA_OPEN_PICKER, false)) { finish(); return }
        val owner = requireInspectionOwner() ?: return
        if (showLimitIfExhausted(this, owner)) { finish(); return }
        // The system picker stops this host activity; keep the button hidden until it closes.
        FloatingButtonManager.suspendForActivity(overlayOwner)

        setContent {
            PhotoPickerTestScreen(
                openPickerOnLaunch = true,
                closeOnCancel = true,
                owner = owner,
                onCancel = ::finish
            )
        }
    }

    override fun onDestroy() {
        FloatingButtonManager.resumeForActivity(overlayOwner)
        super.onDestroy()
    }
}
