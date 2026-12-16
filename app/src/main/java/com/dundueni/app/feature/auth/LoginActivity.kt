package com.dundueni.app.feature.auth

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.dundueni.app.MainActivity
import com.dundueni.app.data.auth.AuthDependencies
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.ui.theme.DundueniFETheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async

class LoginActivity : ComponentActivity() {
    private lateinit var loginModel: LoginViewModel
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val submitter = AuthDependencies.loginSubmitter()
        val viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == LoginViewModel::class.java)
                @Suppress("UNCHECKED_CAST")
                return LoginViewModel(submitter, beginSessionCommit = {
                    AuthSessionRuntime.beginAuthentication(applicationContext)::save
                }) as T
            }
        })[LoginViewModel::class.java]
        loginModel = viewModel
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            DundueniFETheme {
                LoginRoute(
                    viewModel = viewModel,
                    onBack = { viewModel.abandon(); finish() },
                    canCommitNavigation = { !isFinishing && !isDestroyed },
                    onLoginSuccess = {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
                        ))
                    },
                    onSignUp = {
                        startActivity(Intent(this, SignUpTermsActivity::class.java))
                    },
                    onResetPassword = { startActivity(Intent(this, PasswordResetActivity::class.java)) },
                    onKakaoLogin = { loginWithProvider(SocialLoginProvider.KAKAO) },
                    onGoogleLogin = { loginWithProvider(SocialLoginProvider.GOOGLE) },
                )
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing && ::loginModel.isInitialized) loginModel.abandon()
        super.onDestroy()
    }

    private fun loginWithProvider(provider: SocialLoginProvider) {
        loginModel.loginWithProvider authenticate@{
            if (!provider.isConfigured || !AuthDependencies.socialBackendAvailable) {
                return@authenticate LoginOutcome.Rejected(AuthFailure.SOCIAL_UNAVAILABLE)
            }
            // The provider UI belongs to this Activity. The backend exchange uses the ViewModel scope.
            val credential = lifecycleScope.async { provider.requestToken(this@LoginActivity) }
            val token = try {
                credential.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@authenticate LoginOutcome.Rejected(AuthFailure.SOCIAL_AUTH_FAILED)
            } finally {
                credential.cancel()
            }
            if (token == null) LoginOutcome.Cancelled
            else AuthDependencies.loginWithProvider(applicationContext, provider, token)
        }
    }
}
