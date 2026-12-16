package com.dundueni.app.data.repository

import com.dundueni.app.data.remote.api.AnalysisHttpException
import com.dundueni.app.data.remote.api.AnalysisProtocolException
import com.dundueni.app.data.remote.api.PhotoSelectionApiService
import com.dundueni.app.data.remote.api.PhotoSelectionRequest
import com.dundueni.app.data.remote.api.PhotoUploadResponse
import com.dundueni.app.data.remote.network.RetrofitClient
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import java.util.concurrent.TimeUnit
import org.junit.Test
import retrofit2.Response

class PhotoSelectionRepositoryTest {
    @Test fun cancellationRequiresHttp200AndDocumentedSuccessCode() = runBlocking {
        repository(Response.success(200, body("""{"isSuccess":true,"code":"IMAGE_UPLOAD200","result":null}""")))
            .cancel("upload-id")

        try {
            repository(Response.success(200, body("""{"isSuccess":true,"code":"WRONG200","result":null}""")))
                .cancel("upload-id")
            fail("Wrong success code was accepted")
        } catch (_: AnalysisProtocolException) { }

        for (result in listOf("", ""","result":{}""")) {
            try {
                repository(Response.success(200, body("""{"isSuccess":true,"code":"IMAGE_UPLOAD200"$result}""")))
                    .cancel("upload-id")
                fail("Missing or non-null result was accepted")
            } catch (_: AnalysisProtocolException) { }
        }

        try {
            repository(Response.error(404, body("""{"isSuccess":false,"code":"IMAGE_UPLOAD404","message":"Missing"}""")))
                .cancel("upload-id")
            fail("HTTP failure was accepted")
        } catch (error: AnalysisHttpException) {
            assertEquals(404, error.httpStatus)
            assertEquals("IMAGE_UPLOAD404", error.code)
        }
    }

    @Test fun uploadValidatesContractAndSendsOneFilePart() = runBlocking {
        MockWebServer().use { server ->
            val api = RetrofitClient(server.url("/").toString()).photoSelectionApiService
            val repository = PhotoSelectionRepository(api, AnalysisResultRepository { error("Unexpected analysis") })
            val file = MultipartBody.Part.createFormData("file", "sample.jpg", byteArrayOf(1).toRequestBody())
            val box = """"bbox":{"left":0,"top":0,"width":40,"height":32}"""
            val candidate = """{"elementId":"photo","type":"PHOTO_REGION",$box}"""
            fun response(elements: String, status: String = "AWAITING_SELECTION") =
                """{"isSuccess":true,"code":"IMAGE_UPLOAD201","result":{
                    "uploadId":"upload","status":"$status",
                    "original":{"elementId":"original","type":"ORIGINAL"},
                    "image":{"width":40,"height":32,"coordinateSpace":"NORMALIZED_IMAGE"},
                    "elements":$elements}}"""
            fun enqueue(json: String) = server.enqueue(MockResponse().setResponseCode(201).setBody(json))

            enqueue(response("[$candidate]"))
            assertEquals("photo", repository.upload(file).elements!!.single().elementId)
            val request = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals("/api/analysis/image-uploads", request.path)
            val multipart = request.body.readUtf8()
            assertEquals(1, Regex("Content-Disposition:").findAll(multipart).count())
            assertTrue(multipart.contains("name=\"file\"; filename=\"sample.jpg\""))

            enqueue(response("[]", "NO_CANDIDATES"))
            val empty = repository.upload(file)
            assertTrue(empty.elements!!.isEmpty())
            assertEquals("original", empty.original?.elementId)

            val valid = response("[$candidate]")
            val malformed = listOf(
                response("[$candidate,$candidate]"),
                response("[null]"),
                response("null"),
                valid.replace(",\n                    \"elements\":[$candidate]", ""),
                valid.replace("\"photo\"", "\"original\""),
                valid.replace("\"photo\"", "\" \""),
                valid.replace("NORMALIZED_IMAGE", "RAW_IMAGE"),
                valid.replace("ORIGINAL", "PHOTO_REGION"),
                valid.replace("PHOTO_REGION", "TEXT_REGION"),
                valid.replace(box, "\"bbox\":null"),
                valid.replace("\"left\":0", "\"left\":-1"),
                valid.replace("\"left\":0", "\"left\":2147483647"),
                valid.replace("\"width\":40,\"height\":32}", "\"width\":0,\"height\":32}"),
            )
            for (json in malformed) {
                enqueue(json)
                try {
                    repository.upload(file)
                    fail("Malformed upload choices accepted: $json")
                } catch (_: AnalysisProtocolException) { }
            }
        }
    }

    private fun repository(cancelResponse: Response<ResponseBody>): PhotoSelectionRepository {
        val api = object : PhotoSelectionApiService {
            override suspend fun upload(file: MultipartBody.Part): Response<PhotoUploadResponse> =
                error("Unexpected upload")

            override suspend fun select(uploadId: String, request: PhotoSelectionRequest, historyConsent: String?): Response<ResponseBody> =
                error("Unexpected selection")

            override suspend fun cancel(uploadId: String): Response<ResponseBody> = cancelResponse
        }
        return PhotoSelectionRepository(api, AnalysisResultRepository { error("Unexpected analysis") })
    }

    private fun body(json: String) = json.toResponseBody("application/json".toMediaType())
}
