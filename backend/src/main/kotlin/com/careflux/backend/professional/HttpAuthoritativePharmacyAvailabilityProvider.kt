package com.careflux.backend.professional

import com.careflux.backend.config.BackendServerConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Server-to-server adapter for Careflux's authoritative inventory service.
 *
 * The professional/mobile client never participates in this request. Pharmacy,
 * branch, product, quantity and inventory provenance are resolved by the
 * inventory authority and signed into the availability snapshot.
 */
class HttpAuthoritativePharmacyAvailabilityProvider(
    private val baseUrl: String = BackendServerConfig.INVENTORY_AUTHORITY_URL,
    private val bearerToken: String = BackendServerConfig.INVENTORY_AUTHORITY_TOKEN,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build(),
    private val json: Json = Json { ignoreUnknownKeys = true }
) : PharmacyAvailabilityProvider {

    override fun search(request: MedicineRequest): List<AuthoritativeAvailability> {
        require(baseUrl.isNotBlank()) { "Authoritative inventory service URL is not configured." }
        require(bearerToken.isNotBlank()) { "Authoritative inventory service credential is not configured." }

        val endpoint = baseUrl.trimEnd('/') + "/v1/inventory/availability/search"
        val body = json.encodeToString(
            InventoryAvailabilitySearchRequest.serializer(),
            InventoryAvailabilitySearchRequest(
                medicineRequestId = request.medicineRequestId,
                professionalId = request.professionalId,
                requestedProductText = request.requestedProductText,
                patientLocationText = request.patientLocationText
            )
        )

        val httpRequest = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $bearerToken")
            .header("X-Careflux-Service", "professional-workflow")
            .header("Idempotency-Key", request.medicineRequestId)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return httpClient.newCall(httpRequest).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    "Authoritative inventory search failed with HTTP ${response.code}."
                )
            }

            val payload = runCatching {
                json.decodeFromString(
                    InventoryAvailabilitySearchResponse.serializer(),
                    responseBody
                )
            }.getOrElse {
                throw IllegalStateException("Authoritative inventory response was malformed.", it)
            }

            payload.items.map { item ->
                require(item.pharmacyId.isNotBlank())
                require(item.branchId.isNotBlank())
                require(item.productId.isNotBlank())
                require(item.inventoryItemGlobalId.isNotBlank())
                require(item.observedAt > 0L)
                AuthoritativeAvailability(
                    pharmacyId = item.pharmacyId,
                    branchId = item.branchId,
                    productId = item.productId,
                    displayName = item.displayName,
                    distanceMeters = item.distanceMeters,
                    availableQuantity = item.availableQuantity,
                    inventoryItemGlobalId = item.inventoryItemGlobalId,
                    inventoryBatchGlobalIds = item.inventoryBatchGlobalIds,
                    inventoryVersion = item.inventoryVersion,
                    observedAt = item.observedAt,
                    requiresConfirmation = item.requiresConfirmation
                )
            }
        }
    }
}

@Serializable
data class InventoryAvailabilitySearchRequest(
    val medicineRequestId: String,
    val professionalId: String,
    val requestedProductText: String,
    val patientLocationText: String? = null
)

@Serializable
data class InventoryAvailabilitySearchResponse(
    val items: List<InventoryAvailabilityItem> = emptyList(),
    val observedAt: Long? = null
)

@Serializable
data class InventoryAvailabilityItem(
    val pharmacyId: String,
    val branchId: String,
    val productId: String,
    val displayName: String,
    val distanceMeters: Int? = null,
    val availableQuantity: Int? = null,
    val inventoryItemGlobalId: String,
    val inventoryBatchGlobalIds: List<String> = emptyList(),
    val inventoryVersion: Long? = null,
    val observedAt: Long,
    val requiresConfirmation: Boolean = false
)
