package com.dundueni.app.feature.history

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.repository.HistoryImageRepository
import java.time.Instant
import kotlinx.coroutines.delay
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.remote.api.AnalysisHttpException
import com.dundueni.app.data.remote.api.AnalysisSessionException
import com.dundueni.app.data.remote.api.AnalysisSessionFailure
import com.dundueni.app.data.repository.ImageSummaryResult
import com.dundueni.app.data.repository.PreparedApiHttpException
import com.dundueni.app.feature.analysis.AnalysisFlowDependencies
import com.dundueni.app.feature.home.HomeDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HistoryRoute(
    onHome: () -> Unit,
    initialRecordId: String? = null,
    onNavigationSelected: ((HomeDestination) -> Unit)? = null,
    owner: String? = null,
) {
    val context = LocalContext.current
    val revision by AuthSessionRuntime.sessionRevision.collectAsState()
    val activeOwner = remember(context, revision) { AuthSessionRuntime.owner(context) }
    if (owner != null && activeOwner != owner) return
    key(activeOwner, revision) {
        AccountHistoryRoute(activeOwner, onHome, initialRecordId, onNavigationSelected)
    }
}

@Composable
private fun AccountHistoryRoute(
    owner: String?,
    onHome: () -> Unit,
    initialRecordId: String?,
    onNavigationSelected: ((HomeDestination) -> Unit)?,
) {
    val context = LocalContext.current
    val store = remember(context) { HistoryStore.forAccount(context) }
    val real = BuildConfig.ANALYSIS_API_MODE.trim().equals("REAL", ignoreCase = true)
    val remote = remember(context, real) {
        if (real && owner != null) runCatching {
            AnalysisFlowDependencies.createHistoryRepository(context, owner)
        }.getOrNull() else null
    }
    val images = remember(context, owner, real) {
        if (real && owner != null) runCatching {
            AnalysisFlowDependencies.createHistoryImageRepository(context, owner)
        }.getOrNull() else null
    }
    val analyses = remember(context, owner, real) {
        if (real && owner != null) AnalysisFlowDependencies.createRepository(context, owner) else null
    }
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf<List<HistoryRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var requestedPage by remember { mutableIntStateOf(1) }
    var pageAttempt by remember { mutableIntStateOf(0) }
    var nextPage by remember { mutableStateOf<Int?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deletedRecordId by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        requestedPage = 1
        revision++
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(revision, requestedPage, pageAttempt) {
        val page = requestedPage
        loading = page == 1
        loadingMore = page > 1
        loadMoreError = null
        if (page == 1) nextPage = null
        try {
            val (items, hasNext) = withContext(Dispatchers.IO) {
                if (real) {
                    val result = checkNotNull(remote).list(page = page)
                    result.items.map { it.toHistoryRecord() } to result.hasNext
                } else {
                    store.read() to false
                }
            }
            records = if (page == 1) items else (records + items).distinctBy(HistoryRecord::id)
            nextPage = if (hasNext) page + 1 else null
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.historyMessage("기록을 불러오지 못했어요. 다시 시도해주세요.")
            if (page == 1 || failure.requiresHistorySignIn()) {
                records = emptyList()
                nextPage = null
                error = message
            } else {
                loadMoreError = message
            }
        } finally {
            loading = false
            loadingMore = false
        }
    }

    HistoryScreen(
        initialRecordId = initialRecordId, onCloseDetail = if (initialRecordId != null) onHome else null,
        onNavigationSelected = onNavigationSelected,
        records = records, loading = loading, error = error, onHome = onHome,
        onRetry = ::refresh,
        onDelete = { pendingDelete = it },
        onClear = { pendingDelete = "*" },
        serverBacked = real,
        deletedRecordId = deletedRecordId,
        loadingMore = loadingMore,
        loadMoreError = loadMoreError,
        onLoadMore = nextPage?.let { next ->
            { if (!loadingMore && !deleting) { requestedPage = next; pageAttempt++ } }
        },
        loadThumbnail = if (images != null && remote != null && owner != null) {
            { record ->
                val expiry = record.expiresAt ?: remote.detail(record.id).expiresAt?.let(Instant::parse)
                if (expiry == null || historyMaterialExpired(expiry)) null
                else images.load(record.id, checkNotNull(record.thumbnailPath), thumbnail = true)
                    ?.takeIf { AuthSessionRuntime.isOwner(context, owner) }?.let { it to expiry }
            }
        } else null,
        detailContent = if (real) {
            { id ->
                key(id) {
                    ServerHistoryDetail(revision, images, owner, onDelete = { pendingDelete = id }) {
                        val saved = checkNotNull(remote).detail(id).toRecordDetail()
                        if (saved.result == null || analyses == null ||
                            saved.record.type !in setOf(HistoryType.IMAGE, HistoryType.TEXT)
                        ) saved else try {
                            saved.withAnalysisDetail(analyses.findResult(id))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: AnalysisHttpException) {
                            if (error.httpStatus == 404 || error.httpStatus == 401) throw error
                            saved
                        } catch (error: AnalysisSessionException) {
                            if (error.reason == AnalysisSessionFailure.SIGN_IN_REQUIRED) throw error
                            saved
                        } catch (_: Exception) {
                            saved
                        }
                    }
                }
            }
        } else null,
    )

    pendingDelete?.let { target ->
        fun dismiss() {
            pendingDelete = null
            deleteError = null
        }
        AlertDialog(
            onDismissRequest = { if (!deleting) dismiss() },
            title = { Text(if (target == "*") "전체 기록을 지울까요?" else "이 검사 기록을 지울까요?") },
            text = { Text(deleteError ?: "삭제한 기록은 복구할 수 없어요.") },
            confirmButton = {
                TextButton(enabled = !deleting, onClick = {
                    deleting = true
                    deleteError = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                if (real) {
                                    val repository = checkNotNull(remote)
                                    if (target == "*") repository.deleteAll() else repository.deleteOne(target)
                                } else {
                                    check(if (target == "*") store.clear() else store.delete(target))
                                }
                            }
                            records = if (target == "*") emptyList() else records.filterNot { it.id == target }
                            if (target != "*") deletedRecordId = target
                            dismiss()
                            refresh()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            deleteError = failure.historyMessage("기록을 삭제하지 못했어요. 다시 시도해주세요.")
                            if (failure.requiresHistorySignIn()) refresh()
                        } finally {
                            deleting = false
                        }
                    }
                }) { Text(if (deleting) "삭제 중…" else "삭제") }
            },
            dismissButton = { TextButton(enabled = !deleting, onClick = ::dismiss) { Text("취소") } },
        )
    }
}

@Composable
private fun ServerHistoryDetail(
    revision: Int,
    images: HistoryImageRepository?,
    owner: String?,
    onDelete: () -> Unit,
    load: suspend () -> HistoryRecordDetail,
) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var response by remember(revision, attempt) { mutableStateOf<Result<HistoryRecordDetail>?>(null) }
    var pendingSnapshot by remember(revision) { mutableStateOf<HistoryRecordDetail?>(null) }
    LaunchedEffect(revision, attempt) {
        response = try {
            Result.success(withContext(Dispatchers.IO) { load() })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val refreshing = response == null && pendingSnapshot != null
    val detail = response?.getOrNull() ?: pendingSnapshot.takeIf { refreshing }
    val expiresAt = detail?.expiresAt
    var expired by remember(expiresAt) { mutableStateOf(historyMaterialExpired(expiresAt)) }
    LaunchedEffect(expiresAt) {
        if (expiresAt != null) {
            delay((expiresAt.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0))
            expired = true
        }
    }
    val imagePath = detail?.result?.imagePath?.takeIf(String::isNotBlank)
    val image = rememberHistoryMaterialImage(
        path = imagePath.takeUnless { expired },
        expiresAt = expiresAt,
        load = if (images != null && imagePath != null) {
            { images.load(detail.record.id, imagePath, thumbnail = false) }
        } else null,
    )
    HistoryResultDetail(
        detail = detail.takeUnless { expired },
        error = if (expired) "검사 기록의 보관 기간이 끝났어요."
            else response?.exceptionOrNull()?.historyMessage("기록 상세를 불러오지 못했어요."),
        inspectedImage = image.bitmap,
        loadingImage = image.loading,
        canPublish = { AuthSessionRuntime.isOwner(context, owner) && !historyMaterialExpired(expiresAt) },
        onRetry = {
            pendingSnapshot = response?.getOrNull()?.takeIf { it.imageSummaryStatus == ImageSummaryResult.Pending }
            attempt++
        },
        onDelete = onDelete,
        refreshingImageSummary = refreshing,
    )
}

private fun Throwable.requiresHistorySignIn(): Boolean = when (this) {
    is AnalysisSessionException -> reason == AnalysisSessionFailure.SIGN_IN_REQUIRED
    is PreparedApiHttpException -> httpStatus == 401 || apiCode == "AUTH401"
    is AnalysisHttpException -> httpStatus == 401
    else -> false
}

private fun Throwable.historyMessage(fallback: String): String {
    if (requiresHistorySignIn()) return "검사 기록을 확인하려면 다시 로그인해주세요."
    if (this is AnalysisSessionException) {
        return if (reason == AnalysisSessionFailure.RESUBMIT_REQUIRED) {
            "로그인 상태를 갱신했어요. 삭제를 다시 시도해 주세요."
        } else reason.userMessage
    }
    if (this is AnalysisHttpException && httpStatus == 404) return "검사 기록이 없거나 더 이상 볼 수 없어요."
    val error = this as? PreparedApiHttpException ?: return fallback
    return when {
        error.httpStatus == 400 && error.apiCode == "COMMON400" -> "검사 기록 요청이 올바르지 않아요."
        error.httpStatus == 404 && error.apiCode == "COMMON404" -> "검사 기록이 없거나 더 이상 볼 수 없어요."
        error.httpStatus == 500 && error.apiCode == "COMMON500" -> "검사 기록 서버에 오류가 발생했어요. 다시 시도해주세요."
        else -> fallback
    }
}
