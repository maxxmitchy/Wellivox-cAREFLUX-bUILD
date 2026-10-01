package com.example.util

import android.content.Context
import android.util.Log
import com.example.data.OutboundSmsLog
import com.example.data.PharmacyDao
import com.example.data.remote.FirestoreRemoteDataSourceImpl
import com.example.transport.CarefluxBackendMessagingTransport
import com.example.transport.MessagingTransportGateway
import com.example.transport.OutboundMessageRequest
import com.example.transport.TransportDispatchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.UUID

object CarefluxMessagingManager {

    private const val TAG = "CarefluxMessagingManager"
    private const val DUP_CACHE_PREFS = "careflux_dedup_cache"

    // Gateway used for routing dispatch requests (defaults to Careflux Backend Transport)
    var transportGateway: MessagingTransportGateway = CarefluxBackendMessagingTransport()

    /**
     * Sanitizes raw phone string to standard E.164 format.
     * e.g., "08147578314" -> "+2348147578314"
     * "2348147578314" -> "+2348147578314"
     */
    fun sanitizeE164Phone(rawPhone: String, defaultCountryCode: String = "+234"): String {
        var clean = rawPhone.trim().replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
        if (clean.startsWith("+")) {
            return clean
        }
        if (clean.startsWith("0") && clean.length == 11) {
            return defaultCountryCode + clean.substring(1)
        }
        if (clean.startsWith("234") && clean.length == 13) {
            return "+$clean"
        }
        return if (clean.startsWith("+")) clean else "$defaultCountryCode$clean"
    }

    /**
     * Checks if current time is within Quiet Hours (9:00 PM to 8:00 AM).
     */
    fun isQuietHours(): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= 21 || hour < 8
    }

    /**
     * Daily Message Cap Guardrail for Messaging Safety Budget.
     * In Trial mode: Default cap is 50 messages/day.
     * In Pay-As-You-Go mode: Configurable daily safety budget cap (default 200 msgs/day, or 0 for unlimited).
     */
    private const val MESSAGING_CONFIG_PREFS = "careflux_messaging_config"
    private const val DAILY_CAP_PREFS = "careflux_daily_cap_cache"
    private const val PATIENT_THROTTLE_PREFS = "careflux_patient_frequency_cache"

    var DEFAULT_DAILY_MESSAGE_CAP = 50
    var DAILY_SAFETY_CAP = 200 // 0 = unlimited
    var MAX_MESSAGES_PER_PATIENT_PER_DAY = 2 // Anti-spam patient throttle limit

    private var lastDispatchTimestamp: Long = 0L
    private const val MIN_DISPATCH_INTERVAL_MS = 1000L // 1 msg/sec anti-burst rate limit

    fun isPayAsYouGoMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences(MESSAGING_CONFIG_PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean("is_payg_mode", false)
    }

    fun setPayAsYouGoMode(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(MESSAGING_CONFIG_PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("is_payg_mode", enabled).apply()
    }

    fun getEffectiveDailyCap(context: Context): Int {
        return if (isPayAsYouGoMode(context)) DAILY_SAFETY_CAP else DEFAULT_DAILY_MESSAGE_CAP
    }

    private fun getTodayDateKey(): String {
        val cal = Calendar.getInstance()
        return "cap_%04d_%02d_%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    fun getDailyMessageCount(context: Context): Int {
        val prefs = context.getSharedPreferences(DAILY_CAP_PREFS, Context.MODE_PRIVATE)
        return prefs.getInt(getTodayDateKey(), 0)
    }

    fun incrementDailyMessageCount(context: Context) {
        val prefs = context.getSharedPreferences(DAILY_CAP_PREFS, Context.MODE_PRIVATE)
        val key = getTodayDateKey()
        val current = prefs.getInt(key, 0)
        prefs.edit().putInt(key, current + 1).apply()
    }

    fun isDailyCapExceeded(context: Context): Boolean {
        val cap = getEffectiveDailyCap(context)
        if (cap <= 0) return false // 0 = Unlimited Pay-As-You-Go
        return getDailyMessageCount(context) >= cap
    }

    /**
     * Patient-Level Frequency Throttle: Checks if a specific patient phone number
     * has received more than MAX_MESSAGES_PER_PATIENT_PER_DAY messages in the last 24 hours.
     */
    fun isPatientFrequencyThrottled(context: Context, phone: String): Boolean {
        val prefs = context.getSharedPreferences(PATIENT_THROTTLE_PREFS, Context.MODE_PRIVATE)
        val clean = sanitizeE164Phone(phone)
        val keyCount = "${clean}_${getTodayDateKey()}_count"
        val count = prefs.getInt(keyCount, 0)
        return count >= MAX_MESSAGES_PER_PATIENT_PER_DAY
    }

    fun incrementPatientMessageCount(context: Context, phone: String) {
        val prefs = context.getSharedPreferences(PATIENT_THROTTLE_PREFS, Context.MODE_PRIVATE)
        val clean = sanitizeE164Phone(phone)
        val keyCount = "${clean}_${getTodayDateKey()}_count"
        val count = prefs.getInt(keyCount, 0)
        prefs.edit().putInt(keyCount, count + 1).apply()
    }

    /**
     * Deduplication check: checks if a message with (phone + medicationId + type) was sent in the last 24h.
     */
    fun isDuplicateDispatch(context: Context, phone: String, medIdOrKey: String, messageType: String, windowMillis: Long = 24 * 60 * 60 * 1000L): Boolean {
        val prefs = context.getSharedPreferences(DUP_CACHE_PREFS, Context.MODE_PRIVATE)
        val key = "${sanitizeE164Phone(phone)}_${medIdOrKey}_$messageType"
        val lastSent = prefs.getLong(key, 0L)
        val now = System.currentTimeMillis()
        return (now - lastSent) < windowMillis
    }

    fun markDispatchRecord(context: Context, phone: String, medIdOrKey: String, messageType: String) {
        val prefs = context.getSharedPreferences(DUP_CACHE_PREFS, Context.MODE_PRIVATE)
        val key = "${sanitizeE164Phone(phone)}_${medIdOrKey}_$messageType"
        prefs.edit().putLong(key, System.currentTimeMillis()).apply()
    }

    sealed class DispatchResult {
        data class Success(val providerMessageId: String, val channel: String, val status: String, val cost: String) : DispatchResult()
        data class Blocked(val reason: String) : DispatchResult()
        data class Failed(val error: String) : DispatchResult()
    }

    /**
     * Dispatch single message via WhatsApp priority with SMS Fallback through the trusted transport gateway.
     */
    suspend fun dispatchMessage(
        context: Context,
        dao: PharmacyDao?,
        rawPhone: String,
        messageContent: String,
        messageType: String = "General",
        medicationIdOrKey: String = "general",
        forceOverrideQuietHours: Boolean = false,
        templateContentSid: String? = null,
        branchId: String = "",
        userUid: String = "",
        channel: String = "SMS"
    ): DispatchResult = withContext(Dispatchers.IO) {

        if (branchId.isBlank()) {
            return@withContext DispatchResult.Failed("Authentication required: Active branch context is missing. Communication cannot be dispatched.")
        }
        if (userUid.isBlank()) {
            return@withContext DispatchResult.Failed("Authentication required: Originating user identity is missing. Communication cannot be dispatched.")
        }

        val cleanPhone = sanitizeE164Phone(rawPhone)
        val requestedChannel = channel.trim().uppercase().ifBlank { "SMS" }
        if (requestedChannel !in setOf("SMS", "WHATSAPP")) {
            return@withContext DispatchResult.Failed("Unsupported messaging channel: $channel")
        }

        // Guardrail 4: Quiet Hours Protocol
        if (!forceOverrideQuietHours && isQuietHours() && (messageType.contains("Refill", true) || messageType.contains("Promo", true))) {
            val blockMsg = "Blocked: Quiet Hours active (9:00 PM - 8:00 AM). Message queued for morning delivery."
            logDispatchToDb(dao, cleanPhone, messageContent, "Queued / Quiet Hours", "System Guardrail", blockMsg, requestedChannel, messageType, null, "$0.00")
            return@withContext DispatchResult.Blocked(blockMsg)
        }

        // Guardrail 2: 24h Deduplication
        if (isDuplicateDispatch(context, cleanPhone, medicationIdOrKey, messageType)) {
            val blockMsg = "Blocked: Duplicate $messageType sent to $cleanPhone within last 24 hours."
            logDispatchToDb(dao, cleanPhone, messageContent, "Blocked Duplicate", "System Guardrail", blockMsg, requestedChannel, messageType, null, "$0.00")
            return@withContext DispatchResult.Blocked(blockMsg)
        }

        // Guardrail 6: Daily Message & Budget Cap Check
        val activeCap = getEffectiveDailyCap(context)
        val modeName = if (isPayAsYouGoMode(context)) "Configured Safety Cap" else "Configured Safety Cap"
        if (isDailyCapExceeded(context)) {
            val blockMsg = "Blocked: Daily message quota ($activeCap msgs/day for $modeName) reached."
            logDispatchToDb(dao, cleanPhone, messageContent, "Blocked Daily Cap", "System Guardrail", blockMsg, requestedChannel, messageType, null, "$0.00")
            return@withContext DispatchResult.Blocked(blockMsg)
        }

        // Guardrail 7: Patient-Level Frequency Throttle (Anti-Spam)
        if (!forceOverrideQuietHours && isPatientFrequencyThrottled(context, cleanPhone)) {
            val blockMsg = "Blocked: Patient $cleanPhone has already received $MAX_MESSAGES_PER_PATIENT_PER_DAY messages today."
            logDispatchToDb(dao, cleanPhone, messageContent, "Blocked Patient Frequency", "System Guardrail", blockMsg, requestedChannel, messageType, null, "$0.00")
            return@withContext DispatchResult.Blocked(blockMsg)
        }

        // Guardrail 8: Anti-Burst Throttle (1 msg/sec API rate limit)
        val currentTime = System.currentTimeMillis()
        val elapsed = currentTime - lastDispatchTimestamp
        if (elapsed < MIN_DISPATCH_INTERVAL_MS) {
            delay(MIN_DISPATCH_INTERVAL_MS - elapsed)
        }
        lastDispatchTimestamp = System.currentTimeMillis()

        val globalId = "MSG_${UUID.randomUUID().toString().take(12)}"
        val txId = "TX_${UUID.randomUUID().toString().take(12)}"

        val request = OutboundMessageRequest(
            globalId = globalId,
            clientTransactionId = txId,
            branchId = branchId,
            originatingUserUid = userUid,
            recipientPhone = cleanPhone,
            messageContent = messageContent,
            channel = requestedChannel,
            messageType = messageType,
            templateContentSid = templateContentSid,
            forceOverrideQuietHours = forceOverrideQuietHours
        )

        // Dispatch only through the explicitly requested channel. A provider failure must
        // not silently switch channels and bypass the patient's channel-specific consent.
        val dispatchResult = if (requestedChannel == "WHATSAPP") {
            transportGateway.dispatchWhatsApp(request)
        } else {
            transportGateway.dispatchSms(request)
        }

        when (dispatchResult) {
            is TransportDispatchResult.Success -> {
                val providerMessageId = dispatchResult.providerMessageId
                val status = "sent"
                val costEst = if (requestedChannel == "WHATSAPP") "Standard WhatsApp Rate" else "Standard SMS Rate"

                markDispatchRecord(context, cleanPhone, medicationIdOrKey, messageType)
                incrementDailyMessageCount(context)
                incrementPatientMessageCount(context, cleanPhone)
                logDispatchToDb(dao, cleanPhone, messageContent, status, dispatchResult.provider, null, requestedChannel, messageType, providerMessageId, costEst)

                return@withContext DispatchResult.Success(providerMessageId = providerMessageId, channel = requestedChannel, status = status, cost = costEst)
            }
            is TransportDispatchResult.Blocked -> {
                logDispatchToDb(dao, cleanPhone, messageContent, "Blocked", "Careflux Multi-Channel", dispatchResult.reason, requestedChannel, messageType, null, "$0.00")
                return@withContext DispatchResult.Blocked(dispatchResult.reason)
            }
            is TransportDispatchResult.Failed -> {
                val errMsg = dispatchResult.error
                logDispatchToDb(dao, cleanPhone, messageContent, "Failed", dispatchResult.provider, errMsg, requestedChannel, messageType, null, "$0.00")
                return@withContext DispatchResult.Failed(errMsg)
            }
        }
    }

    private fun logDispatchToDb(
        dao: PharmacyDao?,
        recipient: String,
        content: String,
        status: String,
        gateway: String,
        error: String?,
        channel: String,
        messageType: String,
        providerMessageId: String?,
        costEst: String
    ) {
        val log = OutboundSmsLog(
            recipientPhone = recipient,
            messageContent = content,
            deliveryStatus = status,
            timestamp = System.currentTimeMillis(),
            gatewayUsed = gateway,
            errorMessage = error,
            channel = channel,
            messageType = messageType,
            providerMessageId = providerMessageId,
            costEstimate = costEst
        )

        CoroutineScope(Dispatchers.IO).launch {
            try {
                dao?.insertSmsLog(log)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        try {
            val remoteDataSource = FirestoreRemoteDataSourceImpl()
            val map = hashMapOf<String, Any?>(
                "recipientPhone" to recipient,
                "messageContent" to content,
                "deliveryStatus" to status,
                "timestamp" to System.currentTimeMillis(),
                "gatewayUsed" to gateway,
                "errorMessage" to error,
                "channel" to channel,
                "messageType" to messageType,
                "providerMessageId" to providerMessageId,
                "costEstimate" to costEst
            )
            CoroutineScope(Dispatchers.IO).launch {
                remoteDataSource.logOutboundSms(map)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
