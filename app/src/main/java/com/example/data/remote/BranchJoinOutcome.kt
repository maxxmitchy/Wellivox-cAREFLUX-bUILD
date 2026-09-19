package com.example.data.remote

enum class BranchJoinStatus {
    ALREADY_MEMBER,
    REQUEST_SUBMITTED,
    REQUEST_ALREADY_PENDING
}

data class BranchJoinOutcome(
    val branchName: String,
    val role: String,
    val status: BranchJoinStatus
)
