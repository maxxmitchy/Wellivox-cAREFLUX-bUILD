package com.example

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RescueFirestoreRulesSecurityTest {
    private val projectRoot: File by lazy {
        var dir: File? = File(".").canonicalFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        dir ?: File(".")
    }

    @Test
    fun rescueHandoffRulesBindClaimantBranchToDestinationBranch() {
        val rules = File(projectRoot, "firestore.rules").readText()
        val marker = "getAfter(/databases/$(database)/documents/expiry_rescue_listings/$(request.resource.data.listingId)).data.claimantBranchId == request.resource.data.destinationBranchId"
        assertTrue(
            "Rescue handoff must not create a physical transfer whose claimant branch differs from its destination branch",
            rules.contains(marker)
        )
    }
}
