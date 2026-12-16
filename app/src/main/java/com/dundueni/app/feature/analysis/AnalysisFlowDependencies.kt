package com.dundueni.app.feature.analysis

import android.content.Context
import com.dundueni.app.data.auth.AuthSession
import com.dundueni.app.data.auth.AuthSessionRuntime
import com.dundueni.app.data.auth.AuthSessionStore
import com.dundueni.app.BuildConfig
import com.dundueni.app.data.remote.api.AnalysisApiService
import com.dundueni.app.data.remote.api.TextAnalysisApiService
import com.dundueni.app.data.remote.api.PhoneAnalysisApiService
import com.dundueni.app.data.repository.HistoryApiRepository
import com.dundueni.app.data.repository.HistoryImageRepository
import com.dundueni.app.data.repository.ServerHistoryRepository
import com.dundueni.app.data.remote.network.RetrofitClient
import com.dundueni.app.data.repository.AnalysisRepository
import com.dundueni.app.data.repository.AnalysisResultRepository
import com.dundueni.app.data.repository.PhotoSelectionRepository
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response

/** One API mode shared by the same Repository, Domain, and ViewModel pipeline. */
object AnalysisFlowDependencies {
    /** Uses the current REAL BuildConfig settings. */
    fun createRepository(): AnalysisResultRepository =
        createRepository(BuildConfig.ANALYSIS_API_MODE, BuildConfig.ANALYSIS_API_BASE_URL)

    fun createRepository(context: Context, owner: String? = AuthSessionRuntime.owner(context)): AnalysisResultRepository = createRepository(
        BuildConfig.ANALYSIS_API_MODE,
        BuildConfig.ANALYSIS_API_BASE_URL,
        AuthSessionRuntime.boundStore(context, owner),
        AuthSessionRuntime::onUnauthorized,
        inspectionSessionResolver(context),
    )

    private fun inspectionSessionResolver(context: Context): (AuthSession?, Boolean) -> AuthSession {
        val application = context.applicationContext
        return { session, rejected -> AuthSessionRuntime.inspectionSession(application, session, rejected) }
    }

    private fun inspectionClient(context: Context, owner: String?) = RetrofitClient(
        validateBaseUrl(BuildConfig.ANALYSIS_API_BASE_URL),
        AuthSessionRuntime.boundStore(context, owner),
        AuthSessionRuntime::onUnauthorized,
        inspectionSessionResolver(context),
    )

    fun createTextApiService(context: Context, owner: String? = AuthSessionRuntime.owner(context)): TextAnalysisApiService = inspectionClient(context, owner).textAnalysisApiService

    fun createHistoryRepository(context: Context, owner: String? = AuthSessionRuntime.owner(context)): HistoryApiRepository =
        HistoryApiRepository(inspectionClient(context, owner).historyApiService)

    internal fun createHistoryImageRepository(context: Context, owner: String): HistoryImageRepository =
        HistoryImageRepository(
            validateBaseUrl(BuildConfig.ANALYSIS_API_BASE_URL).toHttpUrl(),
            inspectionClient(context, owner).historyImageApiService,
        )

    internal fun createDemoPhoneResultRepository(context: Context, owner: String? = AuthSessionRuntime.owner(context)): ServerHistoryRepository =
        ServerHistoryRepository(inspectionClient(context, owner).demoPhoneResultApiService)

    fun createPhoneApiService(context: Context, owner: String? = AuthSessionRuntime.owner(context)): PhoneAnalysisApiService = inspectionClient(context, owner).phoneAnalysisApiService

    fun createPhotoSelectionRepository(context: Context, results: AnalysisResultRepository,
                                       owner: String? = AuthSessionRuntime.owner(context)): PhotoSelectionRepository =
        PhotoSelectionRepository(inspectionClient(context, owner).photoSelectionApiService, results)

    /** Exposed for deterministic tests and explicit local composition. */
    fun createRepository(
        mode: String,
        baseUrl: String? = null,
        sessionStore: AuthSessionStore? = null,
        onUnauthorized: (String) -> Unit = {},
        resolveInspectionSession: ((AuthSession?, Boolean) -> AuthSession)? = null,
    ): AnalysisResultRepository {
        return try {
            when (mode.trim().uppercase()) {
                REAL_MODE -> RetrofitClient(
                    validateBaseUrl(baseUrl), sessionStore, onUnauthorized, resolveInspectionSession,
                ).let { client ->
                    AnalysisRepository(client.analysisApiService, client.analysisQueryApiService)
                }
                else -> throw AnalysisApiConfigurationException(
                    "Unknown analysis.api.mode '$mode'. Set it to REAL in local.properties."
                )
            }
        } catch (error: AnalysisApiConfigurationException) {
            AnalysisRepository(ConfigurationErrorApiService(error))
        } catch (error: IllegalArgumentException) {
            AnalysisRepository(ConfigurationErrorApiService(
                AnalysisApiConfigurationException(
                    "Invalid analysis.api.baseUrl. Use a valid HTTP(S) base URL ending with '/'.",
                    error
                )
            ))
        }
    }

    private fun validateBaseUrl(baseUrl: String?): String {
        if (baseUrl.isNullOrBlank()) {
            throw AnalysisApiConfigurationException(
                "Real API mode requires analysis.api.baseUrl in local.properties."
            )
        }
        if (!baseUrl.trim().endsWith("/")) {
            throw AnalysisApiConfigurationException(
                "Invalid analysis.api.baseUrl. The HTTP(S) base URL must end with '/'."
            )
        }
        val parsed = baseUrl.trim().toHttpUrlOrNullCompat()
            ?: throw AnalysisApiConfigurationException(
                "Invalid analysis.api.baseUrl. Use a valid HTTP(S) base URL ending with '/'."
            )
        if (parsed.scheme !in SUPPORTED_SCHEMES || parsed.host.isBlank() ||
            !parsed.encodedPath.endsWith("/") || parsed.encodedUsername.isNotEmpty() ||
            parsed.encodedPassword.isNotEmpty() || parsed.encodedQuery != null || parsed.encodedFragment != null
        ) {
            throw AnalysisApiConfigurationException(
                "Invalid analysis.api.baseUrl. Use a valid HTTP(S) base URL ending with '/' and no credentials, query, or fragment."
            )
        }
        return parsed.toString()
    }

    private fun String.toHttpUrlOrNullCompat(): HttpUrl? =
        runCatching { toHttpUrl() }.getOrNull()

    private const val REAL_MODE = "REAL"
    private val SUPPORTED_SCHEMES = setOf("http", "https")
}

/** Configuration errors travel through the normal request path and become the existing UI Error state. */
class AnalysisApiConfigurationException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

private class ConfigurationErrorApiService(
    private val configurationError: AnalysisApiConfigurationException
) : AnalysisApiService {
    override suspend fun analyzeImage(
        image: MultipartBody.Part,
        type: RequestBody,
        historyConsent: String?,
        idempotencyKey: String?,
    ): Response<ResponseBody> = throw configurationError
}
