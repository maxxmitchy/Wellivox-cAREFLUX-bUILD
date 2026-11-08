package com.example.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local dispatch diagnostics. Payload text and patient details are deliberately
 * excluded; the durable AppNotification inbox/outbox remains the cross-device record.
 */
object NotificationDeliveryAudit {
    private const val PREFS_NAME = "app_settings"
    private const val KEY_EVENTS = "notification_delivery_audit_v1"
    private const val MAX_EVENTS = 200
    private val lock = Any()

    fun record(
        context: Context,
        branchId: String,
        targetTab: String,
        urgency: NotificationUrgency,
        dedupKey: String?,
        status: String,
        reason: String,
        timestamp: Long = System.currentTimeMillis()
    ) {
        try {
            synchronized(lock) {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val events = try {
                    JSONArray(prefs.getString(KEY_EVENTS, "[]") ?: "[]")
                } catch (_: Exception) {
                    JSONArray()
                }
                events.put(
                    JSONObject()
                        .put("generatedAt", timestamp)
                        .put("branchId", branchId)
                        .put("targetTab", targetTab)
                        .put("urgency", urgency.name)
                        .put("dedupKeyHash", dedupKey?.hashCode() ?: 0)
                        .put("status", status)
                        .put("reason", reason)
                )
                while (events.length() > MAX_EVENTS) events.remove(0)
                prefs.edit().putString(KEY_EVENTS, events.toString()).apply()
            }
        } catch (_: Exception) {
            // Diagnostics must never block a notification or an operational workflow.
        }
    }
}
