                val sourceBranchId = getActiveBranchId()
                val actorUid = getCurrentUserUid()
                require(sourceBranchId.isNotBlank() && actorUid.isNotBlank()) { "Authenticated source branch context is required" }
                require(listingId.isNotBlank() && saleEventId.isNotBlank() && settlementId.isNotBlank()) {
                    "Complete Rescue settlement identity is required"
                }

                val outbox = com.example.data.sync.SyncOutboxRecord(
                    branchId = sourceBranchId,
                    entityType = "RESCUE_SETTLEMENT",
                    entityId = settlementId,
                    operationType = "RESCUE_SETTLEMENT_CONFIRM",
                    payloadJson = org.json.JSONObject(mapOf(
                        "settlementId" to settlementId,
                        "listingId" to listingId,
                        "saleEventId" to saleEventId,
                        "actorUid" to actorUid,
                        "sourceBranchId" to sourceBranchId
                    )).toString(),
                    clientTransactionId = settlementId,
                    originatingUserUid = actorUid
                )
                repository.insertRescueAuthoritativeOutboxIfAbsent(outbox)

                val remote = repository.recordRescueSettlementAtomic(
                    settlementId = settlementId,
                    listingId = listingId,
                    saleEventId = saleEventId,
                    actorUid = actorUid,