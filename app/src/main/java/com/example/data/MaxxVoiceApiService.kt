package com.example.data

import com.example.BuildConfig
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

/**
 * Client boundary for the MaxxVoice presentation-voice service.
 * Only approved/display-safe text should cross this boundary; clinical
 * reasoning and patient-data selection remain inside the Careflux AI boundary.
 */
@JsonClass(generateAdapter = true)
data class MaxxVoiceCarefluxVoiceRequest(
    @Json(name = "text") val text: String,
    @Json(name = "language") val language: String? = null,
    @Json(name = "voice") val voice: String? = null,
    @Json(name = "direction") val direction: String? = null,
    @Json(name = "reference_audio") val referenceAudio: String? = null,
    @Json(name = "synthesis_options") val synthesisOptions: Map<String, Any> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class MaxxVoiceJobResponse(
    @Json(name = "id") val id: String,
    @Json(name = "workflow") val workflow: String,
    @Json(name = "status") val status: String,
    @Json(name = "error") val error: String? = null,
    @Json(name = "progress") val progress: MaxxVoiceProgress? = null,
    @Json(name = "result") val result: Map<String, Any>? = null
)

@JsonClass(generateAdapter = true)
data class MaxxVoiceProgress(
    @Json(name = "completed") val completed: Int = 0,
    @Json(name = "total") val total: Int = 0,
    @Json(name = "percent") val percent: Double = 0.0,
    @Json(name = "current_step") val currentStep: String? = null
)

interface MaxxVoiceApiService {
    @POST("maxxvoice/workflows/careflux-voice")
    suspend fun renderCarefluxVoice(
        @Header("Authorization") authHeader: String? = null,
        @Header("Idempotency-Key") idempotencyKey: String? = null,
        @Body request: MaxxVoiceCarefluxVoiceRequest
    ): MaxxVoiceJobResponse

    @GET("maxxvoice/jobs/{jobId}")
    suspend fun getJob(
        @Path("jobId") jobId: String,
        @Header("Authorization") authHeader: String? = null
    ): MaxxVoiceJobResponse
}

object MaxxVoiceRetrofitClient {
    val BASE_URL: String
        get() = runCatching { BuildConfig.MAXXVOICE_BASE_URL }.getOrNull()
            ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
            ?: "http://10.0.2.2:3900/"

    private val okHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val service: MaxxVoiceApiService by lazy {
        Retrofit.Builder()
            .baseUrl(if (BASE_URL.endsWith("/")) BASE_URL else "$BASE_URL/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(MaxxVoiceApiService::class.java)
    }
}
