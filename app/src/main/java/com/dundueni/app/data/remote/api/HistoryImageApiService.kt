package com.dundueni.app.data.remote.api

import com.dundueni.app.data.remote.network.BearerAuthInterceptor
import okhttp3.HttpUrl
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.Url

internal interface HistoryImageApiService {
    @Headers(
        "${BearerAuthInterceptor.REQUIRES_AUTH_HEADER}: true",
        "Cache-Control: no-store",
        "Accept: image/webp",
    )
    @GET
    suspend fun image(@Url url: HttpUrl): Response<ResponseBody>
}
