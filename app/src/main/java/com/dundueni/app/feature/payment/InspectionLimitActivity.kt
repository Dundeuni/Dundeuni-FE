package com.dundueni.app.feature.payment

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import com.dundueni.app.ui.component.InspectionLimitDialog
import com.dundueni.app.ui.theme.DundueniFETheme
import java.util.UUID

/** Transparent host for the same Compose popup from Activities and the floating service. */
class InspectionLimitActivity : ComponentActivity() {
    private val overlayOwner = "inspection-limit:${UUID.randomUUID()}"

    override fun onStart() {
        super.onStart()
        if (!isFinishing) FloatingButtonManager.suspendForActivity(overlayOwner)
    }

    override fun onStop() {
        FloatingButtonManager.resumeForActivity(overlayOwner)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (activePopup != null) {
            finish()
            return
        }
        activePopup = this
        setContent {
            DundueniFETheme {
                InspectionLimitDialog(
                    onUpgrade = {
                        if (!isFinishing) {
                            startActivity(PaymentActivity.createIntent(this@InspectionLimitActivity))
                            finish()
                        }
                    },
                    onLater = ::finish,
                )
            }
        }
    }

    override fun onDestroy() {
        if (activePopup === this) activePopup = null
        super.onDestroy()
    }

    companion object {
        private var activePopup: InspectionLimitActivity? = null

        internal fun show(context: Context) {
            if (activePopup != null) return
            context.startActivity(Intent(context, InspectionLimitActivity::class.java).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }
}
