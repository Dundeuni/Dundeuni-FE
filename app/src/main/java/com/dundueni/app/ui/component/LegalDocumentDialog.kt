package com.dundueni.app.ui.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dundueni.app.R

internal enum class LegalDocument(@StringRes val title: Int, @StringRes val body: Int) {
    SERVICE(R.string.legal_service_title, R.string.legal_service_body),
    SUBSCRIPTION(R.string.legal_subscription_title, R.string.legal_subscription_body),
    COLLECTION(R.string.legal_collection_title, R.string.legal_collection_body),
    AGE(R.string.legal_age_title, R.string.legal_age_body),
    MARKETING(R.string.legal_marketing_title, R.string.legal_marketing_body),
    POLICY(R.string.legal_policy_title, R.string.legal_policy_body),
}

@Composable
internal fun LegalDocumentDialog(document: LegalDocument, onClose: () -> Unit) {
    LegalDocumentsDialog(listOf(document), onClose)
}

@Composable
internal fun TermsAndPrivacyDialog(onClose: () -> Unit) {
    LegalDocumentsDialog(listOf(LegalDocument.SERVICE, LegalDocument.POLICY), onClose)
}

@Composable
private fun LegalDocumentsDialog(documents: List<LegalDocument>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                documents.forEach { document ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(document.title),
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(stringResource(document.body))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
