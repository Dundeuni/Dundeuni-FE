package com.dundueni.app.feature.floatingbutton.view

import android.content.Context
import android.view.HapticFeedbackConstants
import android.widget.ImageButton
import android.widget.ImageView
import com.dundueni.app.R

/**
 * 화면 위에 표시할 캐릭터 ImageButton을 만드는 객체다.
 * Context와 클릭 시 실행할 동작을 받아 버튼 View를 반환한다.
 * 버튼의 이미지와 접근성 설명을 구성하고 클릭을 서비스에 전달한다.
 * 실제 화면 표시와 메뉴 열기·닫기는 FloatingButtonService가 담당한다.
 * 메뉴 상태에 따라 캐릭터와 닫기 아이콘을 바꾸며, 서비스를 종료하지는 않는다.
 */
object FloatingButtonView {

    fun create(
        context: Context,
        hapticsEnabled: () -> Boolean = { true },
        onClick: () -> Unit,
    ): ImageButton {

        return ImageButton(context).apply {
            applyIdleAppearance()
            contentDescription = "메뉴 열기"

            // 클릭 동작
            setOnClickListener {
                if (hapticsEnabled()) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
    }

    internal fun createPreview(context: Context): ImageView = ImageView(context).apply {
        applyIdleAppearance()
    }

    private fun ImageView.applyIdleAppearance() {
        setImageResource(R.drawable.dundeuni_mascot_default)
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(0, 0, 0, 0)
    }

    fun setMenuOpen(button: ImageButton, isOpen: Boolean) {
        button.setImageResource(
            if (isOpen) R.drawable.ic_floating_menu_close else R.drawable.dundeuni_mascot_default
        )
        button.contentDescription = if (isOpen) "메뉴 닫기" else "메뉴 열기"
    }
}
