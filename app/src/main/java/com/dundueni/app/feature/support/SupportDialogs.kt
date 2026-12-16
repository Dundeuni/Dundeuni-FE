package com.dundueni.app.feature.support

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dundueni.app.R
import com.dundueni.app.feature.phone.dialPhone

private enum class SupportArticle(@StringRes val title: Int, @StringRes val body: Int) {
    CAPTURE_SETTINGS(R.string.notice_capture_title, R.string.notice_capture_body),
    HISTORY_ACCOUNT(R.string.notice_history_title, R.string.notice_history_body),
    WEDDING_INVITATION(R.string.scam_invitation_title, R.string.scam_invitation_body),
    REFUND_APP(R.string.scam_refund_title, R.string.scam_refund_body),
}

@Composable
internal fun SupportArticlesDialog(onClose: () -> Unit) {
    var selectedArticle by rememberSaveable { mutableStateOf<SupportArticle?>(null) }
    val article = selectedArticle
    if (article == null) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.support_notice)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ArticleGroup(
                        R.string.support_notices_heading,
                        listOf(SupportArticle.CAPTURE_SETTINGS, SupportArticle.HISTORY_ACCOUNT),
                    ) { selectedArticle = it }
                    ArticleGroup(
                        R.string.support_scam_alerts_heading,
                        listOf(SupportArticle.WEDDING_INVITATION, SupportArticle.REFUND_APP),
                    ) { selectedArticle = it }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
        )
    } else {
        val backToList = { selectedArticle = null }
        AlertDialog(
            onDismissRequest = backToList,
            title = { Text(stringResource(article.title)) },
            text = {
                Text(
                    text = stringResource(article.body),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = backToList) { Text("목록으로") } },
        )
    }
}

@Composable
private fun ArticleGroup(
    @StringRes heading: Int,
    articles: List<SupportArticle>,
    onSelect: (SupportArticle) -> Unit,
) {
    Column {
        Text(
            text = stringResource(heading),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        articles.forEach { article ->
            ListItem(
                modifier = Modifier.clickable(role = Role.Button) { onSelect(article) },
                headlineContent = { Text(stringResource(article.title)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
            )
        }
    }
}

@Composable
internal fun SupportContactDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val phone = stringResource(R.string.support_contact_number)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.support_contact)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.support_contact_dial_hint))
                listOf(R.string.support_customer_service, R.string.support_false_positive).forEach { label ->
                    OutlinedButton(
                        onClick = { dialPhone(context, phone) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            Text(stringResource(label))
                            Text(phone)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("닫기") } },
    )
}
