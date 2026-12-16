package com.dundueni.app.feature.auth

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dundueni.app.ui.component.LegalDocument
import com.dundueni.app.ui.component.LegalDocumentDialog
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.dundueni.app.ui.theme.DundueniFETheme

class SignUpTermsActivity : ComponentActivity() {
    private var openingVerification = false

    override fun onResume() {
        super.onResume()
        openingVerification = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DundueniFETheme {
                var state by rememberSaveable(stateSaver = termsStateSaver) { mutableStateOf(TermsUiState()) }
                var detail by rememberSaveable { mutableStateOf<SignUpTerm?>(null) }
                SignUpTermsScreen(
                    state = state,
                    onTermChange = { term, selected -> state = state.setSelected(term, selected) },
                    onAllChange = { state = state.setAll(it) },
                    onShowTerm = { detail = it },
                    onBack = ::finish,
                    onNext = next@{
                        if (openingVerification) return@next
                        val flowId = SignUpFlowMemory.create(state) ?: return@next
                        openingVerification = true
                        startActivity(Intent(this, EmailVerificationActivity::class.java).apply {
                            putExtra(SignUpFlowMemory.EXTRA_FLOW_ID, flowId)
                        })
                    },
                )
                detail?.let { term ->
                    val document = when (term) {
                        SignUpTerm.SERVICE -> LegalDocument.SERVICE
                        SignUpTerm.PRIVACY -> LegalDocument.COLLECTION
                        SignUpTerm.AGE -> LegalDocument.AGE
                        SignUpTerm.MARKETING -> LegalDocument.MARKETING
                    }
                    LegalDocumentDialog(document) { detail = null }
                }
            }
        }
    }
}

private val termsStateSaver = listSaver<TermsUiState, Boolean>(
    save = { listOf(it.service, it.privacy, it.age, it.marketing) },
    restore = { TermsUiState(it[0], it[1], it[2], it[3]) },
)
