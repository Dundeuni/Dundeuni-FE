package com.dundueni.app.feature.analysis

import android.graphics.Bitmap
import androidx.lifecycle.ViewModelStore
import com.dundueni.app.data.model.AnalysisResult
import com.dundueni.app.data.remote.api.PhotoCandidate
import com.dundueni.app.data.remote.api.PhotoImage
import com.dundueni.app.data.remote.api.PhotoSelectionApiService
import com.dundueni.app.data.remote.api.PhotoSelectionRequest
import com.dundueni.app.data.remote.api.PhotoUpload
import com.dundueni.app.data.remote.api.PhotoUploadResponse
import com.dundueni.app.data.repository.AnalysisResultRepository
import com.dundueni.app.data.repository.PhotoSelectionRepository
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class PhotoInspectionCancellationTest {
    private val part = MultipartBody.Part.createFormData("file", "sample.png", byteArrayOf(1).toRequestBody())

    @Test fun lateUploadIsDeletedByItsOwnFlowAndNeverChangesTheReplacement() = runTest {
        val delayed = CompletableDeferred<Unit>()
        val transport = Transport().apply {
            onUpload = { number -> if (number == 1) delayed.await() }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = ViewModelStore()
        Dispatchers.setMain(dispatcher)
        try {
            val first = model(store, "first", transport, dispatcher)
            first.uploadPrepared(false, ::prepare)
            runCurrent()
            val cleanup = first.close()
            assertSame(cleanup, first.close())
            runCurrent()

            val replacement = model(store, "replacement", transport, dispatcher)
            replacement.uploadPrepared(false, ::prepare)
            runCurrent()
            assertEquals("upload-2", (replacement.uiState.value as AnalysisUiState.Selection).upload.uploadId)
            delayed.complete(Unit)
            runCurrent()

            assertTrue(cleanup.await())
            assertEquals(listOf("upload-1"), transport.deletes)
            assertEquals(AnalysisUiState.Idle, first.uiState.value)
            assertEquals("upload-2", (replacement.uiState.value as AnalysisUiState.Selection).upload.uploadId)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun closingDuringSelectionDoesNotDeleteOrPublishAnAcceptedAnalysis() = runTest {
        val delayed = CompletableDeferred<Unit>()
        val transport = Transport().apply {
            onSelect = { withContext(NonCancellable) { delayed.await() } }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = ViewModelStore()
        Dispatchers.setMain(dispatcher)
        try {
            val vm = model(store, "selected", transport, dispatcher)
            vm.uploadPrepared(false, ::prepare)
            runCurrent()
            vm.choosePhoto("original")
            runCurrent()
            val cleanup = vm.close()
            delayed.complete(Unit)
            runCurrent()

            assertTrue(cleanup.await())
            assertEquals(1, transport.posts)
            assertTrue(transport.deletes.isEmpty())
            assertEquals(AnalysisUiState.Idle, vm.uiState.value)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun acceptedSelectionRetriesOnlyItsDetailAfterFailureAndRejectsWrongTypeAndId() = runTest {
        val transport = Transport()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = ViewModelStore()
        Dispatchers.setMain(dispatcher)
        try {
            val vm = model(store, "retry", transport, dispatcher) { id ->
                when (transport.gets.size) {
                    1 -> throw IOException("mock GET failure")
                    2 -> image(id, "TEXT")
                    3 -> image("different")
                    4 -> image(id).copy(status = "FAILED")
                    else -> image(id)
                }
            }
            vm.uploadPrepared(false, ::prepare)
            runCurrent()
            vm.choosePhoto("original")
            runCurrent()

            repeat(4) {
                assertEquals("selection-1", (vm.uiState.value as AnalysisUiState.Error).pendingAnalysisId)
                vm.refreshPending()
                runCurrent()
            }
            assertEquals(image("selection-1"), (vm.uiState.value as AnalysisUiState.Success).result)
            val cleanup = vm.close()
            runCurrent()
            assertTrue(cleanup.await())
            assertEquals(1, transport.uploads)
            assertEquals(1, transport.posts)
            assertEquals(List(5) { "selection-1" }, transport.gets)
            assertTrue(transport.deletes.isEmpty())
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun failedDeleteEndsTheFlowWithoutRetryingOrDeletingAnotherUpload() = runTest {
        val transport = Transport().apply { cancelStatus = 503 }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = ViewModelStore()
        Dispatchers.setMain(dispatcher)
        try {
            val vm = model(store, "cancel", transport, dispatcher)
            vm.uploadPrepared(false, ::prepare)
            runCurrent()
            val cleanup = vm.close()
            runCurrent()
            assertFalse(cleanup.await())
            vm.uploadPrepared(false, ::prepare)
            vm.choosePhoto("original")
            runCurrent()
            assertEquals(1, transport.uploads)
            assertEquals(0, transport.posts)
            assertEquals(listOf("upload-1"), transport.deletes)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    private fun prepare() = PreparedPhotoUpload(part, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888))

    private fun model(
        store: ViewModelStore,
        key: String,
        transport: Transport,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        get: suspend (String) -> AnalysisResult = ::imageResult,
    ): AnalysisViewModel {
        val repository = object : AnalysisResultRepository {
            override suspend fun analyzeResult(image: MultipartBody.Part): AnalysisResult = error("Unexpected POST")
            override suspend fun findResult(analysisId: String): AnalysisResult {
                transport.gets += analysisId
                return get(analysisId)
            }
        }
        return AnalysisViewModel(repository, { PhotoSelectionRepository(transport, repository, dispatcher) })
            .also { store.put(key, it) }
    }

    private fun imageResult(id: String) = image(id)
    private fun image(id: String, type: String = "IMAGE") =
        AnalysisResult(id, type, "COMPLETED", null, null, emptyList(), null, null, null, null, null)

    private class Transport : PhotoSelectionApiService {
        var uploads = 0
        var posts = 0
        var cancelStatus = 200
        val deletes = mutableListOf<String>()
        val gets = mutableListOf<String>()
        var onUpload: suspend (Int) -> Unit = {}
        var onSelect: suspend () -> Unit = {}

        override suspend fun upload(file: MultipartBody.Part): Response<PhotoUploadResponse> {
            val number = ++uploads
            onUpload(number)
            return Response.success(201, PhotoUploadResponse(true, "IMAGE_UPLOAD201", PhotoUpload(
                "upload-$number", "AWAITING_SELECTION", PhotoImage(32, 32, "NORMALIZED_IMAGE"),
                original = PhotoCandidate("original", "ORIGINAL"), elements = emptyList(),
            )))
        }

        override suspend fun select(uploadId: String, request: PhotoSelectionRequest, historyConsent: String?): Response<okhttp3.ResponseBody> {
            posts++
            onSelect()
            return Response.success(202, """{"isSuccess":true,"code":"ANALYSIS202","result":{
                "analysisId":"selection-$posts","type":"IMAGE","status":"COMPLETED"
            }}""".toResponseBody())
        }

        override suspend fun cancel(uploadId: String): Response<okhttp3.ResponseBody> {
            deletes += uploadId
            return if (cancelStatus == 200) Response.success(200,
                """{"isSuccess":true,"code":"IMAGE_UPLOAD200","result":null}""".toResponseBody())
            else Response.error(cancelStatus, "{}".toResponseBody())
        }
    }
}
