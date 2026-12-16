package com.dundueni.app.feature.analysis

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.auth.HistoryMaterialConsent

@Composable
internal fun rememberHistoryConsentGate(owner: String): (HistoryMaterialConsent, () -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember(owner) { mutableStateOf<Pair<HistoryMaterialConsent, () -> Unit>?>(null) }
    pending?.let { (kind, proceed) ->
        HistoryMaterialConsentDialog(kind, owner, onClose = { pending = null }, allowUnsavedDecline = true) {
            pending = null
            proceed()
        }
    }
    return { kind, proceed ->
        if (BuildConfig.HISTORY_MATERIAL_ENABLED && kind.choice(context, owner) == null) {
            pending = kind to proceed
        } else {
            proceed()
        }
    }
}

@Composable
internal fun HistoryMaterialConsentDialog(
    kind: HistoryMaterialConsent,
    owner: String,
    onClose: () -> Unit,
    allowUnsavedDecline: Boolean = false,
    onChoice: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var failed by remember(kind, owner) { mutableStateOf(false) }
    fun choose(allowed: Boolean) {
        if (kind.choose(context, owner, allowed) || (!allowed && allowUnsavedDecline)) {
            onChoice(allowed)
        } else {
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${kind.label} 검사 자료를 보관할까요?") },
        text = {
            val notice = kind.disclosure +
                "\n\n검사 기록과 같은 기간 동안 보관하며, 해당 기록을 삭제하면 자료도 함께 지워져요." +
                "\n\n본인의 검사 기록에서만 볼 수 있어요. 가족 공유 동의와 별개이며, 보관하지 않아도 검사할 수 있어요."
            Text(
                if (failed) "$notice\n\n선택을 저장하지 못했어요. 다시 시도해 주세요." else notice,
                modifier = Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        confirmButton = { TextButton(onClick = { choose(true) }) { Text("보관하기") } },
        dismissButton = { TextButton(onClick = { choose(false) }) { Text("보관하지 않기") } },
    )
}
