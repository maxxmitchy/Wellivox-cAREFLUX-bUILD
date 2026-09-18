            putExtra("key_quantity_sold", quantity)
            putExtra("key_timestamp", System.currentTimeMillis())
            
            // Ensure background/closed apps can successfully wake up and register this
            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        }
        
        context.sendBroadcast(intent)
    }

    fun createRescueListing(inv: InventoryItem, qty: Int, price: Double, commPercentage: Double, durationDays: Int) {
        viewModelScope.launch {
            val deviceModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
            val actorUid = getCurrentUserUid()
            val branchId = getActiveBranchId()
            val ownerDeviceId = deviceId
            val now = System.currentTimeMillis()

            try {
                val validation = com.example.domain.rescue.RescueSecurityValidator.validateCreate(
                    inventory = inv,
                    actorUid = actorUid,
                    ownerDeviceId = ownerDeviceId,
                    quantity = qty,
                    price = price,
                    commissionPercentage = commPercentage,
                    durationDays = durationDays,
                    now = now
                )
                if (!validation.valid) {
                    android.util.Log.w("PharmacyViewModel", "Rescue listing rejected: ${validation.failure}")
                    return@launch
                }
                if (branchId.isBlank() || !isUserAuthorizedForBranch(branchId)) {
                    android.util.Log.w("PharmacyViewModel", "Rescue listing rejected: missing or unauthorized branch.")
                    return@launch
                }

                // Rescue must be anchored to one real batch. Never infer physical
                // stock from product name alone.
                val sourceBatch = repository.getBatchesForItemAndBranchDirect(inv.id, branchId)
                    .firstOrNull {
                        it.batchNumber.trim() == inv.batchNumber.trim() &&
                            it.status == com.example.data.BatchStatus.ACTIVE &&
                            it.stockQuantity >= qty &&
                            it.expiryDate == inv.expiryDate &&
                            it.globalId.isNotBlank()
                    }
                if (sourceBatch == null) {
                    android.util.Log.w("PharmacyViewModel", "Rescue listing rejected: eligible physical batch not found.")
                    return@launch
                }

                val firestoreId = "rescue_" + java.util.UUID.randomUUID().toString()
                val lgaVal = getPharmacyLga()
                val stateVal = getPharmacyState()

                // Remote write is the authoritative publication step. The local
                // projection is only updated after the server accepts the listing.
                val listingData = mapOf<String, Any?>(
                    "firestoreId" to firestoreId,
                    "productName" to inv.name.trim(),
                    "batchNumber" to sourceBatch.batchNumber.trim(),
                    "inventoryItemId" to inv.id,
                    "inventoryItemGlobalId" to inv.globalId,
                    "inventoryBatchId" to sourceBatch.id,
                    "inventoryBatchGlobalId" to sourceBatch.globalId,
                    "quantity" to qty,
                    "expiryDate" to inv.expiryDate,
                    "sellingPrice" to price,
                    "commissionPercentage" to commPercentage,
                    "rescueDurationDays" to durationDays,
                    "ownerDeviceId" to ownerDeviceId,
                    "ownerDeviceModel" to deviceModel,
                    "ownerUid" to actorUid,
                    "branchId" to branchId,
                    "listedAt" to now,
                    "createdAt" to now,
                    "status" to "Available",
                    "acceptedByDeviceId" to "",
                    "acceptedByDeviceModel" to "",
                    "acceptedAt" to 0L,
                    "profitShareAmount" to 0.0,
                    "claimantUid" to "",
                    "claimantBranchId" to "",
                    "claimedAt" to 0L,
                    "soldAt" to 0L,
                    "ownerLga" to lgaVal,
                    "ownerState" to stateVal
                )

                val remoteResult = repository.upsertRemoteDocument("expiry_rescue_listings", firestoreId, listingData)
                if (remoteResult.isFailure) {
                    android.util.Log.w(
                        "PharmacyViewModel",
                        "Rescue listing publication failed: ${remoteResult.exceptionOrNull()?.localizedMessage}"
                    )
                    return@launch
                }

                repository.insertRescueListing(
                    RescueListing(
                        firestoreId = firestoreId,
                        productName = inv.name.trim(),
                        batchNumber = sourceBatch.batchNumber.trim(),
                        inventoryItemId = inv.id,
                        inventoryItemGlobalId = inv.globalId,
                        inventoryBatchId = sourceBatch.id,
                        inventoryBatchGlobalId = sourceBatch.globalId,
                        quantity = qty,
                        expiryDate = inv.expiryDate,
                        sellingPrice = price,
                        commissionPercentage = commPercentage,
                        rescueDurationDays = durationDays,
                        ownerDeviceId = ownerDeviceId,