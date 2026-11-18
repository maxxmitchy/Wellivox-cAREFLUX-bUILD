package com.example.data

import android.net.Uri
import com.example.BuildConfig
import com.example.data.auth.AuthRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Trusted Consumer API client for branch-scoped prescription review. */
class CarefluxPharmacyPrescriptionApi(
    private val authRepository: AuthRepository = AuthRepository(),
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val baseUrl = BuildConfig.CAREFLUX_CONSUMER_API_URL.trim().trimEnd('/')

    data class Product(
        val offerId: String,
        val productId: String,
        val productName: String,
        val quantity: Int,
    )

    data class Review(
        val id: String,
        val branchId: String,
        val customerDisplayName: String,
        val customerPhone: String,
        val status: String,
        val submittedAt: String?,
        val products: List<Product>,
    )

    data class Document(
        val url: String,
        val contentType: String,
        val fileName: String,
        val expiresInSeconds: Int,
    )

    data class Decision(
        val reviewId: String,
        val status: String,
        val customerDisplayName: String,
        val customerPhone: String,
        val verificationCode: String?,
        val expiresAt: String?,
    )

    private suspend fun request(method: String, path: String, branchId: String, body: JSONObject? = null): JSONObject {
        require(baseUrl.isNotBlank()) { "Careflux consumer API is not configured." }
        val uri = Uri.parse(baseUrl)
        require(uri.scheme == "https" || (BuildConfig.DEBUG && uri.scheme == "http")) {
            "Careflux consumer API must use HTTPS."
        }
        require(!uri.host.isNullOrBlank()) { "Careflux consumer API URL is invalid." }
        require(branchId.isNotBlank()) { "Select an authorised branch." }
        val token = authRepository.getIdToken(forceRefresh = true)
            ?: throw IllegalStateException("Sign in again to continue.")
        val builder = Request.Builder()
            .url("$baseUrl/api/pharmacy/v1/prescriptions/reviews$path")
            .header("Authorization", "Bearer $token")
            .header("X-Branch-Id", branchId)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
        val requestBody = body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
        if (body != null) builder.header("Content-Type", "application/json")
        builder.method(method, if (method == "GET") null else requestBody ?: ByteArray(0).toRequestBody(null))
        http.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (!response.isSuccessful) {
                val error = payload.optJSONObject("error")
                val message = error?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "The prescription review request could not be completed."
                throw IllegalStateException(message)
            }
            return payload
        }
    }

    suspend fun list(branchId: String): List<Review> {
        val payload = request("GET", "", branchId)
        val array = payload.optJSONArray("reviews") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val productsJson = item.optJSONArray("products") ?: JSONArray()
                val products = buildList {
                    for (productIndex in 0 until productsJson.length()) {
                        val product = productsJson.optJSONObject(productIndex) ?: continue
                        add(Product(
                            offerId = product.optString("offerId"),
                            productId = product.optString("productId"),
                            productName = product.optString("productName"),
                            quantity = product.optInt("quantity", 1),
                        ))
                    }
                }
                add(Review(
                    id = item.optString("id"),
                    branchId = item.optString("branchId"),
                    customerDisplayName = item.optString("customerDisplayName", "Customer"),
                    customerPhone = item.optString("customerPhone"),
                    status = item.optString("status"),
                    submittedAt = item.optString("submittedAt").takeIf { it.isNotBlank() && it != "null" },
                    products = products,
                ))
            }
        }
    }

    suspend fun getDocument(branchId: String, reviewId: String): Document {
        require(reviewId.matches(Regex("[a-fA-F0-9-]{36}")))
        val payload = request("GET", "/${Uri.encode(reviewId)}/document", branchId)
        return Document(
            url = payload.optString("documentUrl"),
            contentType = payload.optString("contentType"),
            fileName = payload.optString("fileName"),
            expiresInSeconds = payload.optInt("expiresInSeconds", 0),
        ).also { require(it.url.startsWith("https://") && it.expiresInSeconds in 1..300) }
    }

    suspend fun decide(branchId: String, reviewId: String, decision: String, reason: String = ""): Decision {
        require(reviewId.matches(Regex("[a-fA-F0-9-]{36}")))
        require(decision == "approve" || decision == "reject")
        val body = JSONObject().put("decision", decision).put("reason", reason)
        val payload = request("POST", "/${Uri.encode(reviewId)}/decision", branchId, body)
        val review = payload.optJSONObject("review") ?: JSONObject()
        return Decision(
            reviewId = review.optString("id"),
            status = review.optString("status"),
            customerDisplayName = payload.optString("customerDisplayName", "Customer"),
            customerPhone = payload.optString("customerPhone"),
            verificationCode = payload.optString("verificationCode").takeIf { it.matches(Regex("\\d{8}")) },
            expiresAt = payload.optString("expiresAt").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}
