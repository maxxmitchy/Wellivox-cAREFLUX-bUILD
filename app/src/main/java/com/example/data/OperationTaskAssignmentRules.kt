package com.example.data

/**
 * The UID is the authoritative task owner. A display name without a UID is
 * legacy/incomplete assignment metadata and must remain claimable.
 */
fun OperationTask.isUnclaimed(): Boolean =
    !isCompleted && taskType != "LEGACY_UNRESOLVED" && assignedToUid.isNullOrBlank()

fun OperationTask.isAssignedTo(userUid: String?): Boolean =
    !userUid.isNullOrBlank() && assignedToUid == userUid
