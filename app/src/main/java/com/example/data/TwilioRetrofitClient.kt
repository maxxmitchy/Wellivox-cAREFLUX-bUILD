package com.example.data

import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Client-facing messaging constants.
 * Notice: Privileged Twilio provider credentials (AUTH_TOKEN, API_KEY_SECRET)
 * are NEVER exposed or retained in the Android client. They reside exclusively
 * on the trusted server-side execution environment (TwilioServerConfig).
 */
object TwilioConstants {

    // Non-sensitive template identifiers
    const val TEMPLATE_REFILL_SID: String = "HXfe5ab5f00277942d4d4200328b4d403c"
    const val TEMPLATE_NOTIF_SID: String = "HXfe5ab5f00277942d4d4200328b4d403d"

    val CAREFLUX_MESSAGING_BACKEND_URL: String
        get() = runCatching { BuildConfig.CAREFLUX_MESSAGING_BACKEND_URL }.getOrNull()
            ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_") }
            ?: "https://messaging.careflux.internal"

    fun resetConfig() {
        // No client-side privileged secrets to reset
    }
}

object TwilioRetrofitClient {
    private const val BASE_URL = "https://api.twilio.com/"

    // In production/release builds, BODY logging is strictly prohibited to prevent leakage of PHI, recipient numbers, and tokens.
    // In DEBUG builds, we only use BASIC level (request line + response status), never BODY.
    val loggingLevel: HttpLoggingInterceptor.Level
        get() = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BASIC
        } else {
            HttpLoggingInterceptor.Level.NONE
        }

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = loggingLevel
        })
        .build()

    val service: TwilioApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create())
            .build()
            .create(TwilioApiService::class.java)
    }
}
