package com.dundueni.app.feature.analysis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.content.Intent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.dundueni.app.data.auth.AuthSessionRuntime
import kotlinx.coroutines.launch

internal const val EXTRA_INSPECTION_OWNER = "com.dundueni.app.extra.INSPECTION_OWNER"

internal fun Intent.bindInspectionOwner(context: Context, owner: String? = AuthSessionRuntime.owner(context)): Intent =
    putExtra(EXTRA_INSPECTION_OWNER, owner)

internal fun ComponentActivity.requireInspectionOwner(): String? {
    val owner = intent.getStringExtra(EXTRA_INSPECTION_OWNER)
    if (owner == null || !canDisplayInspection(owner)) {
        finish()
        return null
    }
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!canDisplayInspection(owner)) finish()
        }
    }
    ContextCompat.registerReceiver(this, clock, IntentFilter(Intent.ACTION_TIME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(ownerLifecycle: LifecycleOwner) {
            if (!canDisplayInspection(owner)) finish()
        }

        override fun onDestroy(ownerLifecycle: LifecycleOwner) {
            unregisterReceiver(clock)
        }
    })
    lifecycleScope.launch {
        AuthSessionRuntime.sessionRevision.collect {
            if (!AuthSessionRuntime.isOwner(this@requireInspectionOwner, owner) && !isFinishing) finish()
        }
    }
    return owner
}

private fun ComponentActivity.canDisplayInspection(owner: String): Boolean {
    val session = AuthSessionRuntime.store(this).read() ?: return false
    return session.localId == owner && session.isValid() &&
        (session.refreshExpiresAtEpochMillis == null || session.canRefresh())
}
