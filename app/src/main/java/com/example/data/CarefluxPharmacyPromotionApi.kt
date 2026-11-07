package com.example.data

import android.content.Context
import android.net.Uri
import com.example.BuildConfig
import com.example.data.auth.AuthRepository
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Separate client for the Careflux consumer API. It never reuses the messaging gateway. */
class CarefluxPharmacyPromotionApi(
    private val context: Context,
    private val authRepository: AuthRepository = AuthRepository(),
    private val storage: FirebaseStorage = FirebaseStorage.getInstance(),
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val baseUrl: String = BuildConfig.CAREFLUX_CONSUMER_API_URL.trim().trimEnd('/')

    data class PharmacyContext(
        val pharmacyId: String,
        val pharmacyName: String,
        val branchId: String,
        val branchName: String,
        val dailyLimit: Int,
        val occupied: Int,
        val remaining: Int,
        val localDate: String,
        val timeZone: String,
        val canSubmit: Boolean,
    )

    data class PromotionSubmission(
        val canonicalProductId: String,
        val type: String,
        val headline: String,
        val title: String,
        val description: String,
        val badgeLabel: String,
        val ctaLabel: String,
        val destination: String,
        val theme: String,
        val startsAt: String,
        val endsAt: String,
        val imagePath: String,
        val priority: Int = 0,
        val neighbourhoods: List<String> = emptyList(),
    )

    data class PromotionRecord(
        val id: String,
        val branchId: String,
        val canonicalProductId: String,
        val title: String,
        val headline: String,
        val status: String,
        val submittedAt: String?,
        val startsAt: String?,
        val endsAt: String?,
        val reviewReason: String?,
    )

    data class ReviewPromotion(
        val id: String,
        val pharmacyId: String,
        val branchId: String,
        val canonicalProductId: String,
        val title: String,
        val headline: String,
        val description: String,
        val imageUrl: String,
        val status: String,
        val submittedAt: String?,
        val startsAt: String?,
        val endsAt: String?,
        val submittingUid: String,
    )

    private fun requireConfigured() {
        if (baseUrl.isBlank()) throw IllegalStateException(
            "Careflux consumer API is not configured. Set CAREFLUX_CONSUMER_API_URL in the Android build environment."
        )
        val uri = Uri.parse(baseUrl)
        require(uri.scheme == "https" || (BuildConfig.DEBUG && uri.scheme == "http")) {
            "Careflux consumer API must use HTTPS."
        }
        require(!uri.host.isNullOrBlank()) { "Careflux consumer API URL is invalid." }
    }

    private suspend fun request(
        method: String,
        path: String,
        branchId: String? = null,
        body: JSONObject? = null,
        idempotencyKey: String? = null,
    ): JSONObject {
        requireConfigured()
        val token = authRepository.getIdToken(forceRefresh = true)
            ?: throw IllegalStateException("Sign in again to continue.")
        val builder = Request.Builder()
            .url("$baseUrl/api/pharmacy/v1$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
        branchId?.let { builder.header("X-Branch-Id", it) }
        idempotencyKey?.let { builder.header("Idempotency-Key", it) }
        if (body != null) builder.header("Content-Type", "application/json")
        val requestBody = body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
        builder.method(method, when (method) {
            "GET" -> null
            "POST" -> requestBody ?: ByteArray(0).toRequestBody(null)
            else -> throw IllegalArgumentException("Unsupported promotion API method.")
        })
        http.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (!response.isSuccessful) {
                val error = payload.optJSONObject("error")
                val message = error?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "The promotion request could not be completed."
                throw CarefluxPromotionApiException(response.code, error?.optString("code").orEmpty(), message)
            }
            return payload
        }
    }

    suspend fun getContext(branchId: String): PharmacyContext {
        require(branchId.isNotBlank())
        val payload = request("GET", "/context", branchId)
        val pharmacy = payload.optJSONObject("pharmacy") ?: JSONObject()
        val branch = payload.optJSONObject("branch") ?: JSONObject()
        val quota = payload.optJSONObject("promotionQuota") ?: JSONObject()
        val permissions = payload.optJSONObject("permissions") ?: JSONObject()
        return PharmacyContext(
            pharmacyId = pharmacy.optString("id"),
            pharmacyName = pharmacy.optString("name"),
            branchId = branch.optString("id"),
            branchName = branch.optString("name"),
            dailyLimit = quota.optInt("dailyLimit", 3),
            occupied = quota.optInt("occupied"),
            remaining = quota.optInt("remaining"),
            localDate = quota.optString("localDate"),
            timeZone = pharmacy.optString("timeZone"),
            canSubmit = permissions.optBoolean("canSubmitPromotions"),
        )
    }

    suspend fun uploadBanner(branchId: String, uri: Uri, fileName: String, contentType: String): String {
        require(branchId.isNotBlank())
        require(fileName.matches(Regex("[A-Za-z0-9_-]{1,80}\\.(jpg|jpeg|png|webp)", RegexOption.IGNORE_CASE)))
        require(contentType in setOf("image/jpeg", "image/png", "image/webp"))
        val info = request(
            method = "POST",
            path = "/promotions/upload-target",
            branchId = branchId,
            body = JSONObject().put("fileName", fileName).put("contentType", contentType),
        )
        val path = info.optString("path")
        require(path.startsWith("promotion-banners/") && path.contains("/$branchId/")) {
            "The server returned an invalid banner upload path."
        }
        val metadata = StorageMetadata.Builder()
            .setContentType(contentType)
            .setCustomMetadata("uploadedByUid", authRepository.getCurrentUser()?.uid.orEmpty())
            .build()
        val reference = storage.reference.child(path)
        reference.putFile(uri, metadata).await()
        return path
    }

    suspend fun submit(branchId: String, submission: PromotionSubmission, idempotencyKey: String = UUID.randomUUID().toString()): String {
        val body = JSONObject()
            .put("canonicalProductId", submission.canonicalProductId)
            .put("type", submission.type)
            .put("headline", submission.headline)
            .put("title", submission.title)
            .put("description", submission.description)
            .put("badgeLabel", submission.badgeLabel)
            .put("ctaLabel", submission.ctaLabel)
            .put("destination", submission.destination)
            .put("imagePath", submission.imagePath)
            .put("theme", submission.theme)
            .put("startsAt", submission.startsAt)
            .put("endsAt", submission.endsAt)
            .put("priority", submission.priority)
            .put("neighbourhoods", JSONArray(submission.neighbourhoods))
        val response = request("POST", "/promotions", branchId, body, idempotencyKey)
        return response.optJSONObject("promotion")?.optString("id")
            ?.takeIf { it.isNotBlank() } ?: throw IOException("The server did not confirm the promotion submission.")
    }

    suspend fun listOwnPromotions(branchId: String): List<PromotionRecord> {
        val response = request("GET", "/promotions", branchId)
        val items = response.optJSONArray("promotions") ?: JSONArray()
        return buildList {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                add(PromotionRecord(
                    id = item.optString("id"), branchId = item.optString("branchId"),
                    canonicalProductId = item.optString("canonicalProductId"), title = item.optString("title"),
                    headline = item.optString("headline"), status = item.optString("status"),
                    submittedAt = item.optString("submittedAt").takeIf(String::isNotBlank),
                    startsAt = item.optString("startsAt").takeIf(String::isNotBlank),
                    endsAt = item.optString("endsAt").takeIf(String::isNotBlank),
                    reviewReason = item.optString("reviewReason").takeIf(String::isNotBlank),
                ))
            }
        }
    }

    suspend fun listReviewQueue(status: String = "pending_review"): List<ReviewPromotion> {
        require(status in setOf("pending_review", "approved", "rejected", "paused"))
        val response = request("GET", "/admin/promotions?status=$status")
        val items = response.optJSONArray("promotions") ?: JSONArray()
        return buildList {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                add(ReviewPromotion(
                    id = item.optString("id"), pharmacyId = item.optString("pharmacyId"),
                    branchId = item.optString("branchId"), canonicalProductId = item.optString("canonicalProductId"),
                    title = item.optString("title"), headline = item.optString("headline"),
                    description = item.optString("description"), imageUrl = item.optString("imageUrl"),
                    status = item.optString("status"), submittedAt = item.optString("submittedAt").takeIf(String::isNotBlank),
                    startsAt = item.optString("startsAt").takeIf(String::isNotBlank),
                    endsAt = item.optString("endsAt").takeIf(String::isNotBlank),
                    submittingUid = item.optString("submittingUid"),
                ))
            }
        }
    }

    suspend fun review(promotionId: String, action: String, reason: String = "") {
        require(action in setOf("approve", "reject", "pause"))
        val body = JSONObject().put("action", action)
        if (reason.isNotBlank()) body.put("reason", reason)
        request("POST", "/admin/promotions/$promotionId/review", body = body)
    }
}

class CarefluxPromotionApiException(
    val statusCode: Int,
    val errorCode: String,
    message: String,
) : IOException(message)
