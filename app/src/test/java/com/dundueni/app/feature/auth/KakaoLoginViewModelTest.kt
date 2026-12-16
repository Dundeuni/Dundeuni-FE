package com.dundueni.app.feature.auth

import androidx.lifecycle.ViewModelStore
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KakaoLoginViewModelTest {
    private val models = ViewModelStore()
    @Before fun setUp() { Dispatchers.setMain(StandardTestDispatcher()) }
    @After fun tearDown() { models.clear(); Dispatchers.resetMain() }
    private fun success() = LoginOutcome.Success(AuthSession("service-access", AuthSessionSource.BACKEND, email = null))

    @Test fun commitsSocialSessionOnlyOnceWhenNavigationIsConsumed() = runTest {
        var saves = 0
        val vm = LoginViewModel(LoginSubmitter { _, _ -> error("No password login") }, beginSessionCommit = { { saves++ } }).also { models.put("login", it) }
        vm.loginSocial { success() }
        runCurrent()
        assertTrue(vm.uiState.value.navigationPending)
        assertEquals(0, saves)
        assertTrue(vm.consumeNavigation())
        assertEquals(1, saves)
        assertFalse(vm.consumeNavigation())
    }
    @Test fun sdkCancellationReleasesBusyStateAndDoesNotSaveOrNavigate() = runTest {
        var calls = 0
        var saves = 0
        val response = CompletableDeferred<LoginOutcome?>()
        val vm = LoginViewModel(LoginSubmitter { _, _ -> error("No password login") }, saveSession = { saves++ }).also { models.put("login", it) }
        vm.loginSocial { calls++; response.await() }
        vm.loginSocial { calls++; success() }
        runCurrent()
        assertEquals(1, calls)
        response.complete(null)
        runCurrent()
        assertFalse(vm.uiState.value.submitting)
        assertFalse(vm.uiState.value.navigationPending)
        assertEquals(0, saves)
    }
    @Test fun abandoningLoginPreventsLateSocialResultsFromSavingASession() = runTest {
        val response = CompletableDeferred<LoginOutcome?>()
        var saves = 0
        val vm = LoginViewModel(LoginSubmitter { _, _ -> error("No password login") }, saveSession = { saves++ }).also { models.put("login", it) }
        vm.loginSocial { response.await() }
        runCurrent()
        vm.abandon()
        response.complete(success())
        runCurrent()
        assertFalse(vm.uiState.value.navigationPending)
        assertEquals(0, saves)
    }
    @Test fun reportsAccountConflictAndAllowsExplicitRetry() = runTest {
        val vm = LoginViewModel(LoginSubmitter { _, _ -> error("No password login") }).also { models.put("login", it) }
        vm.loginSocial { LoginOutcome.Rejected(AuthFailure.SOCIAL_ACCOUNT_CONFLICT) }
        runCurrent()
        assertEquals(AuthFailure.SOCIAL_ACCOUNT_CONFLICT.message, vm.uiState.value.message)
        assertFalse(vm.uiState.value.credentialsRejected)
        vm.loginSocial { success() }
        runCurrent()
        assertTrue(vm.uiState.value.navigationPending)
    }
}
