package com.dundueni.app.feature.analysis

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.feature.auth.LoginActivity
import com.dundueni.app.feature.capture.MediaProjectionService
import com.dundueni.app.feature.floatingbutton.FloatingButtonManager
import kotlinx.coroutines.launch

internal fun ComponentActivity.redirectOnInvalidInspectionSession() {
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            AuthSessionRuntime.unauthorizedRevision.collect { revision ->
                if (revision == 0L || isFinishing || AuthSessionRuntime.store(applicationContext).read() != null) {
                    return@collect
                }
                FloatingButtonManager.stop(this@redirectOnInvalidInspectionSession)
                stopService(Intent(this@redirectOnInvalidInspectionSession, MediaProjectionService::class.java))
                startActivity(Intent(this@redirectOnInvalidInspectionSession, LoginActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                ))
                finishAffinity()
            }
        }
    }
}
