package com.example

import com.example.data.DispenseActivity
import com.example.data.DispenseItem
import com.example.data.DispenseSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DispenseWorkspaceContractTest {

    @Test
    fun session_defaults_to_active_and_stale_after_48_hours() {
        val now = System.currentTimeMillis()
        val session = DispenseSession(
            branchId = "branch-1",
            createdByUid = "user-1",
            createdAt = now
        )

        assertEquals("ACTIVE", session.status)
        assertEquals(now, session.lastActivityAt)
        assertEquals(48L * 60L * 60L * 1000L, session.staleAt - session.createdAt)
        assertEquals(session.createdByUid, session.originatingUserUid)
    }

    @Test
    fun item_preserves_branch_session_and_actor_lineage() {
        val item = DispenseItem(
            sessionId = "session-1",
            branchId = "branch-1",
            inventoryItemGlobalId = "inventory-1",
            inventoryItemId = 42,
            productNameSnapshot = "Metformin 500mg",
            quantity = 1,
            addedByUid = "user-1"
        )

        assertEquals("session-1", item.sessionId)
        assertEquals("branch-1", item.branchId)
        assertEquals("user-1", item.addedByUid)
        assertEquals("user-1", item.originatingUserUid)
        assertTrue(item.quantity > 0)
    }

    @Test
    fun activity_is_append_only_identity_with_actor_and_branch_lineage() {
        val activity = DispenseActivity(
            sessionId = "session-1",
            branchId = "branch-1",
            actorUid = "user-2",
            eventType = "ITEM_ADDED"
        )

        assertEquals("session-1", activity.sessionId)
        assertEquals("branch-1", activity.branchId)
        assertEquals("user-2", activity.actorUid)
        assertEquals("user-2", activity.originatingUserUid)
    }
}
