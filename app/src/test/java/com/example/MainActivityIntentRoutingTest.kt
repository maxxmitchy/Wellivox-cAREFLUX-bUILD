package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class MainActivityIntentRoutingTest {
    @Test
    fun systemAdminNotificationRouteWaitsForAuthoritativePrivilege() {
        assertEquals(
            "home",
            resolveWorkspaceTab("admin_dashboard", null, null, isSystemAdmin = false)
        )
        assertEquals(
            "admin_dashboard",
            resolveWorkspaceTab("admin_dashboard", null, null, isSystemAdmin = true)
        )
    }

    @Test
    fun pharmacyNotificationsCannotRouteIntoProfessionalInbox() {
        assertEquals(
            "home",
            resolveWorkspaceTab("professional_inbox", null, null, isSystemAdmin = false)
        )
    }

    @Test
    fun taskNotificationRoutesBranchTeamTaskToOperationsQueue() {
        assertEquals(
            "operations",
            resolveWorkspaceTab("branch_team", "ops_task_board", 41L, isSystemAdmin = false)
        )
        assertEquals(
            "branch_team",
            resolveWorkspaceTab("branch_team", null, null, isSystemAdmin = false)
        )
    }

    @Test
    fun unknownNotificationRouteFailsClosedToHome() {
        assertEquals(
            "home",
            resolveWorkspaceTab("unrecognized_admin_route", "secrets", 99L, isSystemAdmin = false)
        )
    }
}
