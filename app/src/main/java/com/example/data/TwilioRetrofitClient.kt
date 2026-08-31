package com.example.data

import android.util.Base64
import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object TwilioConstants {

    // Test overrides for local/unit tests without bundling secrets into APK
    @Volatile private var testAccountSid: String? = null
    @Volatile private var testAuthToken: String? = null
    @Volatile private var testApiKeySid: String? = null
    @Volatile private var testApiKeySecret: String? = null
    @Volatile private var testSmsNumber: String? = null
    @Volatile private var testWhatsappSender: String? = null
    @Volatile private var testTemplateRefillSid: String? = null
    @Volatile private var testTemplateNotifSid: String? = null

    val ACCOUNT_SID: String
        get() = testAccountSid
            ?: runCatching { BuildConfig.TWILIO_ACCOUNT_SID }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val AUTH_TOKEN: String
        get() = testAuthToken
            ?: runCatching { BuildConfig.TWILIO_AUTH_TOKEN }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val API_KEY_SID: String
        get() = testApiKeySid
            ?: runCatching { BuildConfig.TWILIO_API_KEY_SID }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val API_KEY_SECRET: String
        get() = testApiKeySecret
            ?: runCatching { BuildConfig.TWILIO_API_KEY_SECRET }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val SMS_NUMBER: String
        get() = testSmsNumber
            ?: runCatching { BuildConfig.TWILIO_SMS_NUMBER }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val WHATSAPP_SENDER: String
        get() = testWhatsappSender
            ?: runCatching { BuildConfig.TWILIO_WHATSAPP_SENDER }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val TEMPLATE_REFILL_SID: String
        get() = testTemplateRefillSid
            ?: runCatching { BuildConfig.TWILIO_TEMPLATE_REFILL_SID }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    val TEMPLATE_NOTIF_SID: String
        get() = testTemplateNotifSid
            ?: runCatching { BuildConfig.TWILIO_TEMPLATE_NOTIF_SID }.getOrNull()
                ?.takeIf { it.isNotBlank() && !it.startsWith("YOUR_TWILIO") }
            ?: ""

    fun setTestCredentials(
        accountSid: String? = null,
        authToken: String? = null,
        apiKeySid: String? = null,
        apiKeySecret: String? = null,
        smsNumber: String? = null,
        whatsappSender: String? = null,
        templateRefillSid: String? = null,
        templateNotifSid: String? = null
    ) {
        testAccountSid = accountSid
        testAuthToken = authToken
        testApiKeySid = apiKeySid
        testApiKeySecret = apiKeySecret
        testSmsNumber = smsNumber
        testWhatsappSender = whatsappSender
        testTemplateRefillSid = templateRefillSid
        testTemplateNotifSid = templateNotifSid
    }

    fun resetConfig() {
        testAccountSid = null
        testAuthToken = null
        testApiKeySid = null
        testApiKeySecret = null
        testSmsNumber = null
        testWhatsappSender = null
        testTemplateRefillSid = null
        testTemplateNotifSid = null
    }

    fun getBasicAuthHeader(): String {
        val userPass = "$ACCOUNT_SID:$AUTH_TOKEN"
        val encoded = Base64.encodeToString(userPass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "Basic $encoded"
    }
}

object TwilioRetrofitClient {
    private const val BASE_URL = "https://api.twilio.com/"

    // In production/release builds, BODY logging is strictly prohibited to prevent leakage of PHI, recipient numbers, and secrets.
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
