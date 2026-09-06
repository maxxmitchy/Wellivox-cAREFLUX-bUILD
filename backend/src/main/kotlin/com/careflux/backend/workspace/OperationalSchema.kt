package com.careflux.backend.workspace

/**
 * Canonical names for the operational entities already represented by the
 * Android Room database. These names are transport/storage-neutral; adapters
 * must map them to Firestore documents and PostgreSQL rows without changing
 * domain identity or tenancy semantics.
 */
object OperationalSchema {
    const val ORGANIZATIONS = "organizations"
    const val USERS = "users"
    const val USER_BRANCH_ACCESS = "user_branch_access"
    const val CUSTOMERS = "customers"
    const val CUSTOMER_BRANCHES = "customer_branches"
    const val CUSTOMER_MEDICATIONS = "customer_medications"
    const val CLINICAL_INTERVENTIONS = "clinical_interventions"
    const val INVENTORY_ITEMS = "inventory_items"
    const val INVENTORY_BATCHES = "inventory_batches"
    const val INVENTORY_LEDGER_ENTRIES = "inventory_ledger_entries"
    const val OPERATIONS_TASKS = "operations_tasks"
    const val PURCHASE_ORDERS = "purchase_orders"
    const val PURCHASE_ORDER_LINES = "purchase_order_lines"
    const val PURCHASE_RECEIPTS = "purchase_receipt_records"
    const val APP_NOTIFICATIONS = "app_notifications"
    const val SALE_TRANSACTIONS = "sale_transactions"
    const val SALE_LINE_ITEMS = "sale_line_items"
    const val SALE_LINE_BATCH_ALLOCATIONS = "sale_line_batch_allocations"
    const val PAYMENT_TRANSACTIONS = "payment_transactions"
    const val SUPPLIERS = "suppliers"
    const val SYNC_OUTBOX = "sync_outbox"
    const val OUTBOUND_SMS_LOGS = "outbound_sms_logs"
    const val ADMIN_AUDIT_LOGS = "admin_audit_logs"
}

/**
 * Identity fields that must remain stable across local Room, Firestore and
 * PostgreSQL representations. Do not substitute local integer Room IDs for
 * cross-device identity.
 */
object OperationalIdentity {
    const val GLOBAL_ID = "globalId"
    const val BRANCH_ID = "branchId"
    const val ORIGINATING_USER_UID = "originatingUserUid"
    const val CLIENT_TRANSACTION_ID = "clientTransactionId"
    const val VERSION = "version"
}
