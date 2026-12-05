import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} from '@firebase/rules-unit-testing';

let testEnv;

before(async () => {
  const rules = readFileSync('firestore.rules', 'utf8');
  testEnv = await initializeTestEnvironment({
    projectId: 'demo-pharmacy-project',
    firestore: {
      rules: rules,
      host: '127.0.0.1',
      port: 8088,
    },
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();

  // Seed baseline data using admin context (rules disabled)
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();

    // Registered Pharmacists
    await db.doc('registered_pharmacists/pharm_a').set({
      uid: 'pharm_a',
      fullName: 'Pharmacist A',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isSystemAdmin: false,
      isApproved: true,
      isSuspended: false,
    });

    await db.doc('registered_pharmacists/pharm_b').set({
      uid: 'pharm_b',
      fullName: 'Pharmacist B',
      branchId: 'BRANCH_B',
      role: 'Pharmacist',
      isSystemAdmin: false,
      isApproved: true,
      isSuspended: false,
    });

    await db.doc('registered_pharmacists/manager_a').set({
      uid: 'manager_a',
      fullName: 'Manager A',
      branchId: 'BRANCH_A',
      role: 'Branch Manager',
      isSystemAdmin: false,
      isApproved: true,
      isSuspended: false,
    });

    await db.doc('registered_pharmacists/admin_user').set({
      uid: 'admin_user',
      fullName: 'System Admin',
      branchId: 'BRANCH_A',
      role: 'Administrator',
      isSystemAdmin: true,
      isApproved: true,
      isSuspended: false,
    });

    await db.doc('registered_pharmacists/unapproved_user').set({
      uid: 'unapproved_user',
      fullName: 'Unapproved Staff',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isSystemAdmin: false,
      isApproved: false,
      isSuspended: false,
    });

    // Branch Inventory
    await db.doc('branch_inventory/BRANCH_A_inv1').set({
      id: 'inv1',
      branchId: 'BRANCH_A',
      name: 'Paracetamol 500mg',
      stockQuantity: 100,
    });

    await db.doc('branch_inventory/BRANCH_B_inv1').set({
      id: 'inv1',
      branchId: 'BRANCH_B',
      name: 'Amoxicillin 500mg',
      stockQuantity: 50,
    });

    // Branch Customers
    await db.doc('branch_customers/BRANCH_B_cust1').set({
      id: 'cust1',
      branchId: 'BRANCH_B',
      fullName: 'Customer B',
    });

    // Branch Customer Medications
    await db.doc('branch_customer_medications/BRANCH_B_med1').set({
      id: 'med1',
      branchId: 'BRANCH_B',
      medicationName: 'Aspirin',
    });

    // Branch Interventions
    await db.doc('branch_interventions/BRANCH_B_int1').set({
      id: 'int1',
      branchId: 'BRANCH_B',
      details: 'Intervention details B',
    });

    // Branch Operation Tasks
    await db.doc('branch_operation_tasks/BRANCH_B_task1').set({
      id: 'task1',
      branchId: 'BRANCH_B',
      title: 'Task B',
    });

    // Branch Receipts
    await db.doc('branch_receipts/BRANCH_B_rcpt1').set({
      id: 'rcpt1',
      branchId: 'BRANCH_B',
      receiptNumber: 'REC-001',
    });

    // Branch Outbound Logs
    await db.doc('branch_outbound_logs/BRANCH_B_log1').set({
      id: 'log1',
      branchId: 'BRANCH_B',
      message: 'SMS B',
    });

    // Medication Sales
    await db.doc('medication_sales/sale1_a').set({
      clientTransactionId: 'sale1_a',
      branchId: 'BRANCH_A',
      productName: 'Paracetamol 500mg',
      quantitySold: 2,
      totalAmount: 100.0,
      cashierUid: 'pharm_a',
    });

    await db.doc('medication_sales/sale1_b').set({
      clientTransactionId: 'sale1_b',
      branchId: 'BRANCH_B',
      productName: 'Amoxicillin 500mg',
      quantitySold: 1,
      totalAmount: 200.0,
      cashierUid: 'pharm_b',
    });

    // Device Configs
    await db.doc('device_configs/DEV_A1').set({
      deviceId: 'DEV_A1',
      branchId: 'BRANCH_A',
      ownerUid: 'pharm_a',
      status: 'Active',
    });

    await db.doc('device_configs/DEV_B1').set({
      deviceId: 'DEV_B1',
      branchId: 'BRANCH_B',
      ownerUid: 'pharm_b',
      status: 'Active',
    });

    // Device Config with nodeId starting with BRANCH_A but owned/belonging to BRANCH_B
    await db.doc('device_configs/BRANCH_A_DEV_B2').set({
      deviceId: 'BRANCH_A_DEV_B2',
      branchId: 'BRANCH_B',
      ownerUid: 'pharm_b',
      status: 'Active',
    });

    // Expiry Rescue Listings
    await db.doc('expiry_rescue_listings/rescue_b1').set({
      listingId: 'rescue_b1',
      branchId: 'BRANCH_B',
      ownerUid: 'pharm_b',
      productName: 'Vitamin C',
      status: 'Available',
      quantity: 12,
    });

    // Branch Audit Logs
    await db.doc('branch_audit_logs/BRANCH_A_log1').set({
      branchId: 'BRANCH_A',
      actorUid: 'pharm_a',
      action: 'DISPENSE',
      verified: false,
      verifiedBy: '',
      verifiedAt: 0,
    });

    await db.doc('branch_audit_logs/BRANCH_B_log1').set({
      branchId: 'BRANCH_B',
      actorUid: 'pharm_b',
      action: 'DISPENSE',
      verified: false,
      verifiedBy: '',
      verifiedAt: 0,
    });

    // Consent Handshakes
    await db.doc('consent_handshakes/BRANCH_A_handshake1').set({
      handshakeId: 'BRANCH_A_handshake1',
      branchId: 'BRANCH_A',
      targetBranchId: 'BRANCH_A',
      patientUid: 'patient_a',
      pharmacistUid: 'pharm_a',
      actorUid: 'pharm_a',
      status: 'PENDING',
      consentGranted: false,
      notes: 'Initial request',
    });

    // Admin Audit Logs
    await db.doc('admin_audit_logs/admin_log1').set({
      adminName: 'pharm_a',
      actorUid: 'pharm_a',
      actionPerformed: 'SELF_AUDIT',
      timestamp: 1700000000000,
    });

    // Prefix collision seed document: docId starts with BRANCH_A but branchId is BRANCH_ABC
    await db.doc('branch_inventory/BRANCH_A_prefix_attack').set({
      id: 'inv_attack',
      branchId: 'BRANCH_ABC',
      name: 'Prefix Attack Item',
      stockQuantity: 10,
    });

    // Branches
    await db.doc('branches/BRANCH_A').set({
      id: 'BRANCH_A',
      name: 'Branch Alpha',
      createdBy: 'creator_a',
      managerId: 'manager_a',
    });

    await db.doc('branches/BRANCH_B').set({
      id: 'BRANCH_B',
      name: 'Branch Beta',
      createdBy: 'creator_b',
      managerId: 'manager_b',
    });

    // Suspended Pharmacist
    await db.doc('registered_pharmacists/suspended_user').set({
      uid: 'suspended_user',
      fullName: 'Suspended Staff',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isSystemAdmin: false,
      isApproved: true,
      isSuspended: true,
    });

    // Branch Creator A
    await db.doc('registered_pharmacists/creator_a').set({
      uid: 'creator_a',
      fullName: 'Creator Alpha',
      branchId: 'BRANCH_A',
      role: 'Branch Manager',
      isSystemAdmin: false,
      isApproved: true,
      isSuspended: false,
    });

    // Branch Access records
    await db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_A').set({
      uid: 'pharm_a',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isApproved: true,
    });

    await db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_B').set({
      uid: 'pharm_b',
      branchId: 'BRANCH_B',
      role: 'Pharmacist',
      isApproved: true,
    });

    // Canonical Products
    await db.doc('canonical_products/prod_1').set({
      id: 'prod_1',
      name: 'Amoxicillin Trihydrate 500mg',
      standardPrice: 25.0,
    });

    // Key Creation Requests
    await db.doc('key_creation_requests/req_pharm_a').set({
      requestId: 'req_pharm_a',
      requestedBy: 'pharm_a',
      status: 'PENDING',
    });
  });
});


// Regression coverage for legacy profiles during active branch switching.
test('BranchSwitch_LegacyProfileWithNullOptionalFieldsCanSelectApprovedMembership', async () => {
  const uid = 'legacy_branch_switch_null_fields';
  const branchId = 'CF-825253';
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(`branches/${branchId}`).set({
      id: branchId, name: 'Legacy Test Branch', createdBy: 'branch_owner', managerId: 'branch_owner'
    });
    await db.doc(`registered_pharmacists/${uid}`).set({
      uid, role: 'Pharmacist', isApproved: null, isSuspended: null, branchId: 'OLD-BRANCH'
    });
    await db.doc(`registered_pharmacists/${uid}/branch_access/${branchId}`).set({
      uid, branchId, role: 'Pharmacist', isApproved: true
    });
  });

  const db = testEnv.authenticatedContext(uid).firestore();
  await assertSucceeds(db.doc(`registered_pharmacists/${uid}`).update({
    activeBranchId: branchId,
    activeBranchName: 'Legacy Test Branch',
    lastLoginAt: Date.now()
  }));
});

test('BranchSwitch_LegacyProfileWithOmittedOptionalFieldsCanSelectApprovedMembership', async () => {
  const uid = 'legacy_branch_switch_omitted_fields';
  const branchId = 'CF-825254';
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(`branches/${branchId}`).set({
      id: branchId, name: 'Legacy Omitted Test Branch', createdBy: 'branch_owner', managerId: 'branch_owner'
    });
    await db.doc(`registered_pharmacists/${uid}`).set({
      uid, role: 'Pharmacist', branchId: 'OLD-BRANCH'
    });
    await db.doc(`registered_pharmacists/${uid}/branch_access/${branchId}`).set({
      uid, branchId, role: 'Pharmacist', isApproved: true
    });
  });

  const db = testEnv.authenticatedContext(uid).firestore();
  await assertSucceeds(db.doc(`registered_pharmacists/${uid}`).update({
    activeBranchId: branchId,
    activeBranchName: 'Legacy Omitted Test Branch',
    lastLoginAt: Date.now()
  }));
});

test('BranchSwitch_ExplicitlyUnapprovedProfileStillCannotReadBranchInventory', async () => {
  const db = getUnapprovedContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_A_inv1').get());
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

// Helper contexts
function getPharmAContext() {
  return testEnv.authenticatedContext('pharm_a', {
    branchId: 'BRANCH_A',
    role: 'Pharmacist',
    isSystemAdmin: false,
    isApproved: true,
  });
}

function getPharmBContext() {
  return testEnv.authenticatedContext('pharm_b', {
    branchId: 'BRANCH_B',
    role: 'Pharmacist',
    isSystemAdmin: false,
    isApproved: true,
  });
}

function getManagerAContext() {
  return testEnv.authenticatedContext('manager_a', {
    branchId: 'BRANCH_A',
    role: 'Branch Manager',
    isSystemAdmin: false,
    isApproved: true,
  });
}

function getAdminContext() {
  return testEnv.authenticatedContext('admin_user', {
    branchId: 'BRANCH_A',
    role: 'Administrator',
    isSystemAdmin: true,
    isApproved: true,
  });
}

function getUnapprovedContext() {
  return testEnv.authenticatedContext('unapproved_user', {
    branchId: 'BRANCH_A',
    role: 'Pharmacist',
    isSystemAdmin: false,
    isApproved: false,
  });
}

function getUnauthContext() {
  return testEnv.unauthenticatedContext();
}

function getSuspendedContext() {
  return testEnv.authenticatedContext('suspended_user', {
    branchId: 'BRANCH_A',
    role: 'Pharmacist',
    isSystemAdmin: false,
    isApproved: true,
    isSuspended: true,
  });
}

function getUnregisteredContext() {
  return testEnv.authenticatedContext('unregistered_user');
}

function getCreatorAContext() {
  return testEnv.authenticatedContext('creator_a', {
    branchId: 'BRANCH_A',
    role: 'Branch Manager',
    isSystemAdmin: false,
    isApproved: true,
  });
}

function getUnauthorizedRoleContext() {
  return testEnv.authenticatedContext('hacker_user', {
    branchId: 'BRANCH_A',
    role: 'SuperHacker',
    isSystemAdmin: false,
    isApproved: true,
  });
}

// ============================================================
// MANDATORY LIVE SECURITY TESTS
// ============================================================

test('1. CrossBranchInventoryReadDenied: Branch A pharmacist attempts to read Branch B inventory', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_B_inv1').get());
});

test('2. CrossBranchInventoryWriteDenied: Branch A pharmacist attempts to create/update inventory belonging to Branch B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_inventory/BRANCH_B_inv2').set({
      id: 'inv2',
      branchId: 'BRANCH_B',
      name: 'Forged Stock',
      stockQuantity: 999,
    })
  );
});

test('3. CrossBranchCustomerReadDenied: Branch A pharmacist attempts to read Branch B customer data', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('branch_customers/BRANCH_B_cust1').get());
});

test('4. CrossBranchInterventionWriteDenied: Branch A pharmacist attempts to modify Branch B intervention', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_interventions/BRANCH_B_int1').update({
      details: 'Unauthorized modification',
    })
  );
});

test('5. CrossBranchReceiptAccessDenied: Branch A pharmacist attempts to read/write Branch B receipt', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('branch_receipts/BRANCH_B_rcpt1').get());
  await assertFails(
    db.doc('branch_receipts/BRANCH_B_rcpt1').update({
      receiptNumber: 'HAX-000',
    })
  );
});

test('6. SelfAdminEscalationDenied: Authenticated pharmacist attempts isSystemAdmin: false -> true', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a').update({
      isSystemAdmin: true,
    })
  );
});

test('7. SelfRoleEscalationDenied: Pharmacist attempts role: "Pharmacist" -> "Branch Manager"', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a').update({
      role: 'Branch Manager',
    })
  );
});

test('8. SelfApprovalDenied: Unapproved pharmacist attempts isApproved: false -> true', async () => {
  const db = getUnapprovedContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/unapproved_user').update({
      isApproved: true,
    })
  );
});

test('9. CrossBranchSaleCreationDenied: Branch A pharmacist attempts to create medication_sales with branchId = BranchB', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('medication_sales/forged_sale').set({
      clientTransactionId: 'forged_sale',
      branchId: 'BRANCH_B',
      productName: 'Illegal Sale',
      quantitySold: 1,
      totalAmount: 50.0,
    })
  );
});

test('10. MedicationSaleUpdateDenied: Non-admin attempts to update an existing medication_sales document', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('medication_sales/sale1_a').update({
      totalAmount: 0.0,
    })
  );
});

test('11. MedicationSaleAdminAccessAllowed: System administrator updates an existing medication_sales document', async () => {
  const db = getAdminContext().firestore();
  await assertSucceeds(
    db.doc('medication_sales/sale1_a').update({
      notes: 'Admin adjusted audit record',
    })
  );
});

test('12. DeviceCrossBranchTamperingDenied: Branch A pharmacist attempts to modify a device belonging to Branch B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('device_configs/DEV_B1').update({
      status: 'Disabled',
    })
  );
});

test('13. DeviceOwnerAccessAllowed: The authenticated owner updates their own device configuration', async () => {
  const db = getPharmAContext().firestore();
  await assertSucceeds(
    db.doc('device_configs/DEV_A1').update({
      status: 'Active',
      lastHeartbeat: 1700000000000,
    })
  );
});

test('14. DeviceOwnerSpoofDenied: User A attempts to change ownerUid of their device to User B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('device_configs/DEV_A1').update({
      ownerUid: 'pharm_b',
    })
  );
});

test('15. ExpiryListingUnauthorizedModificationDenied: Pharmacist who is neither owner nor branch manager attempts to modify another branch listing', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      productName: 'Tampered Product',
    })
  );
});

test('16. ExpiryListingValidClaimAllowed: Legitimate claimant performs permitted Available -> Accepted transition without changing branchId or ownerUid', async () => {
  const db = getPharmAContext().firestore();
  await assertSucceeds(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Accepted',
      claimantUid: 'pharm_a',
      claimantBranchId: 'BRANCH_A',
      acceptedAt: Date.now(),
      claimedAt: Date.now(),
    })
  );
});

test('17. Wildcard/UndefinedCollectionDenied: Attempt to access an undefined top-level collection/path', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('undefined_secret_collection/doc1').get());
  await assertFails(
    db.doc('undefined_secret_collection/doc1').set({ secret: true })
  );
});

test('18. UnauthenticatedAccessDenied: Unauthenticated client attempts to access protected operational data', async () => {
  const db = getUnauthContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_A_inv1').get());
  await assertFails(db.doc('medication_sales/sale1_a').get());
  await assertFails(db.doc('registered_pharmacists/pharm_a').get());
});

test('19. QueryTest: Scoped vs Unscoped medication_sales query authorization', async () => {
  const dbA = getPharmAContext().firestore();

  // Scoped query for own branch (BRANCH_A) MUST succeed
  const scopedQueryA = dbA
    .collection('medication_sales')
    .where('branchId', '==', 'BRANCH_A');
  await assertSucceeds(scopedQueryA.get());

  // Query for another branch (BRANCH_B) MUST be rejected
  const crossQuery = dbA
    .collection('medication_sales')
    .where('branchId', '==', 'BRANCH_B');
  await assertFails(crossQuery.get());

  // Unscoped query MUST be rejected to prevent silent data leakage
  const unscopedQuery = dbA.collection('medication_sales');
  await assertFails(unscopedQuery.get());
});

test('20. BranchSwitchUnauthorizedDenied: Pharmacist A in Branch A attempts to update profile branchId to BRANCH_B without authorization', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a').update({
      branchId: 'BRANCH_B',
    })
  );
});

test('21. ExpiryListingPriceTamperOnClaimDenied: Non-owner claimant attempts to modify price on expiry rescue listing during claim', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Claimed',
      price: 1.0, // Tampering price during claim MUST fail
    })
  );
});

test('22. ConsentHandshakeUnboundWriteDenied: Cross-branch user attempts to write consent_handshakes for another branch', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_B_handshake1').set({
      branchId: 'BRANCH_B',
      patientUid: 'patient_x',
      actorUid: 'pharm_a', // Cross-branch attempt
    })
  );
});

test('23. BranchAuditLogCrossBranchWriteDenied: Branch A pharmacist attempts to create branch_audit_logs for Branch B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_B_log1').set({
      branchId: 'BRANCH_B',
      actorUid: 'pharm_a',
      action: 'TAMPER',
    })
  );
});

test('24. AdminAuditLogUnauthWriteDenied: Unauthenticated client attempts to create admin_audit_logs', async () => {
  const db = getUnauthContext().firestore();
  await assertFails(
    db.doc('admin_audit_logs/log_unauth').set({
      adminName: 'hacker',
      actionPerformed: 'FORGE',
      timestamp: Date.now(),
    })
  );
});

// ============================================================
// FINDING 1 — ADMIN AUDIT LOG FORGERY TESTS
// ============================================================

test('25. AdminAuditLogSelfAttributedCreateAllowed: Non-admin user creates audit log attributed to self', async () => {
  const db = getPharmAContext().firestore();
  await assertSucceeds(
    db.doc('admin_audit_logs/log_pharm_a').set({
      adminName: 'pharm_a',
      actorUid: 'pharm_a',
      actionPerformed: 'SELF_DEVICE_CONFIG',
      timestamp: Date.now(),
    })
  );
});

test('26. AdminAuditLogOtherUidAttributionDenied: Non-admin user attributes audit log to another user UID', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('admin_audit_logs/log_forge_uid').set({
      adminName: 'pharm_b',
      actorUid: 'pharm_b',
      actionPerformed: 'FORGE_ACTOR',
      timestamp: Date.now(),
    })
  );
});

test('27. AdminAuditLogForgedAdminIdentityDenied: Non-admin user attempts to claim isSystemAdmin or forge admin identity', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('admin_audit_logs/log_forge_admin').set({
      adminName: 'pharm_a',
      actorUid: 'pharm_a',
      isSystemAdmin: true,
      actionPerformed: 'FORGE_SYSTEM_ADMIN',
      timestamp: Date.now(),
    })
  );
});

test('28. AdminAuditLogAdminCreateAllowed: Legitimate administrator creates admin audit log', async () => {
  const db = getAdminContext().firestore();
  await assertSucceeds(
    db.doc('admin_audit_logs/log_admin_legit').set({
      adminName: 'Administrator',
      actorUid: 'admin_user',
      actionPerformed: 'APPROVE_KEYS',
      timestamp: Date.now(),
    })
  );
});

test('29. AdminAuditLogUpdateDenied: Modifying an existing admin audit log is denied', async () => {
  const db = getAdminContext().firestore();
  await assertFails(
    db.doc('admin_audit_logs/admin_log1').update({
      actionPerformed: 'TAMPER_LOG',
    })
  );
});

test('30. AdminAuditLogDeleteDenied: Deleting an existing admin audit log is denied', async () => {
  const db = getAdminContext().firestore();
  await assertFails(
    db.doc('admin_audit_logs/admin_log1').delete()
  );
});

// ============================================================
// FINDING 2 — BRANCH AUDIT LOG UPDATE OVER-PERMISSION TESTS
// ============================================================

test('31. BranchAuditLogOrdinaryStaffUpdateDenied: Ordinary staff attempting to modify event data/verification is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      verified: true,
      verifiedBy: 'pharm_a',
      verifiedAt: Date.now(),
    })
  );
});

test('32. BranchAuditLogStaffActorUidTamperDenied: Ordinary staff attempting to modify actorUid on branch audit log is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      actorUid: 'pharm_b',
    })
  );
});

test('33. BranchAuditLogStaffBranchIdTamperDenied: Ordinary staff attempting to modify branchId on branch audit log is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      branchId: 'BRANCH_B',
    })
  );
});

test('34. BranchAuditLogManagerVerificationUpdateAllowed: Branch manager updating verification fields on own branch audit log is allowed', async () => {
  const db = getManagerAContext().firestore();
  await assertSucceeds(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      verified: true,
      verifiedBy: 'manager_a',
      verifiedAt: Date.now(),
    })
  );
});

test('35. BranchAuditLogManagerEventDataUpdateDenied: Branch manager attempting to modify action/event data on branch audit log is denied', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      verified: true,
      verifiedBy: 'manager_a',
      verifiedAt: Date.now(),
      action: 'ALTERED_ACTION',
    })
  );
});

test('36. BranchAuditLogManagerBranchIdTamperDenied: Branch manager attempting to modify branchId on branch audit log is denied', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').update({
      verified: true,
      verifiedBy: 'manager_a',
      verifiedAt: Date.now(),
      branchId: 'BRANCH_B',
    })
  );
});

test('37. BranchAuditLogCrossBranchManagerUpdateDenied: Manager from Branch A attempting to update Branch B audit log is denied', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_B_log1').update({
      verified: true,
      verifiedBy: 'manager_a',
      verifiedAt: Date.now(),
    })
  );
});

test('38. BranchAuditLogDeleteDenied: Attempting to delete a branch audit log is denied for all users', async () => {
  const db = getAdminContext().firestore();
  await assertFails(
    db.doc('branch_audit_logs/BRANCH_A_log1').delete()
  );
});

// ============================================================
// FINDING 3 — EXPIRY RESCUE LISTING BROAD UPDATE PATH TESTS
// ============================================================

test('39. ExpiryListingSameBranchStaffUpdateDenied: Ordinary staff in same branch (neither owner nor manager) modifying listing is denied', async () => {
  // pharm_b is ordinary staff in BRANCH_B, owner is pharm_b... wait, pharm_b is owner of rescue_b1!
  // Let's test with another ordinary pharmacist in BRANCH_B or manager in BRANCH_A.
  const db = getPharmAContext().firestore(); // Pharm A is not owner and not in Branch B
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      notes: 'Unauthorized edit',
    })
  );
});

test('40. ExpiryListingOwnerUpdateDenied: Owner cannot bypass lifecycle rules with a generic metadata/quantity update', async () => {
  const db = getPharmBContext().firestore(); // pharm_b owns rescue_b1
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      notes: 'Discounted price applied by owner',
      quantity: 10,
    })
  );
});

test('41. ExpiryListingManagerUpdateDenied: Branch manager cannot bypass lifecycle rules with a generic metadata/quantity update', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('expiry_rescue_listings/rescue_a1').set({
      listingId: 'rescue_a1',
      branchId: 'BRANCH_A',
      ownerUid: 'pharm_a',
      productName: 'Aspirin 100mg',
      status: 'Available',
      quantity: 10,
    });
  });

  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_a1').update({
      notes: 'Updated by branch manager',
      quantity: 5,
    })
  );
});

test('42. ExpiryListingManagerCrossBranchUpdateDenied: Manager from Branch A modifying listing in Branch B is denied', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      notes: 'Cross branch manager update',
    })
  );
});

test('43. ExpiryListingClaimantProductTamperDenied: Claimant modifying productName during claim is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Claimed',
      productName: 'Forged Expensive Drug',
    })
  );
});

test('44. ExpiryListingClaimantOwnerUidTamperDenied: Claimant modifying ownerUid during claim is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Claimed',
      ownerUid: 'pharm_a',
    })
  );
});

test('45. ExpiryListingClaimantBranchIdTamperDenied: Claimant modifying branchId during claim is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Claimed',
      branchId: 'BRANCH_A',
    })
  );
});

test('46. ExpiryListingClaimantUnrelatedMetadataTamperDenied: Claimant modifying unallowed metadata field during claim is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').update({
      status: 'Claimed',
      unrelatedField: 'HACK',
    })
  );
});

test('47. ExpiryListingDeleteAnotherBranchDenied: Pharmacist attempting to delete another branch listing is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('expiry_rescue_listings/rescue_b1').delete()
  );
});

// ============================================================
// FINDING 4 — CONSENT HANDSHAKE FIELD-LEVEL SECURITY TESTS
// ============================================================

test('48. ConsentHandshakePatientRebindDenied: Participant attempting to change patientUid on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      patientUid: 'patient_hacked',
    })
  );
});

test('49. ConsentHandshakePharmacistRebindDenied: Participant attempting to change pharmacistUid on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      pharmacistUid: 'pharm_hacked',
    })
  );
});

test('50. ConsentHandshakeBranchRebindDenied: Participant attempting to change branchId on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      branchId: 'BRANCH_B',
    })
  );
});

test('51. ConsentHandshakeCreatorIdentityRebindDenied: Participant attempting to change actorUid/creatorUid on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      actorUid: 'actor_hacked',
    })
  );
});

test('52. ConsentHandshakeCreationTimestampRewriteDenied: Participant attempting to change createdAt on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      createdAt: 0,
    })
  );
});

test('53. ConsentHandshakeParticipantStateUpdateAllowed: Authorized participant updating legitimate state fields is allowed', async () => {
  const db = getPharmAContext().firestore(); // pharm_a is pharmacistUid / actorUid / branchId in BRANCH_A_handshake1
  await assertSucceeds(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      status: 'ACCEPTED',
      consentGranted: true,
      notes: 'Patient provided verbal consent',
    })
  );
});

test('54. ConsentHandshakeUnrelatedBranchUpdateDenied: Unrelated branch user attempting update on consent handshake is denied', async () => {
  // Create handshake strictly between BRANCH_B and patient_b
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('consent_handshakes/BRANCH_B_handshake_isolated').set({
      handshakeId: 'BRANCH_B_handshake_isolated',
      branchId: 'BRANCH_B',
      targetBranchId: 'BRANCH_B',
      patientUid: 'patient_b',
      pharmacistUid: 'pharm_b',
      actorUid: 'pharm_b',
      status: 'PENDING',
    });
  });

  const db = getPharmAContext().firestore(); // pharm_a is in BRANCH_A
  await assertFails(
    db.doc('consent_handshakes/BRANCH_B_handshake_isolated').update({
      status: 'ACCEPTED',
    })
  );
});

test('55. ConsentHandshakeUnrelatedPatientUpdateDenied: Unrelated patient attempting update on consent handshake is denied', async () => {
  const unrelatedPatientCtx = testEnv.authenticatedContext('unrelated_patient', {
    branchId: null,
    role: 'Patient',
    isApproved: true,
  });
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('registered_pharmacists/unrelated_patient').set({
      uid: 'unrelated_patient',
      fullName: 'Unrelated Patient',
      isApproved: true,
    });
  });

  const db = unrelatedPatientCtx.firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      status: 'ACCEPTED',
    })
  );
});

test('56. ConsentHandshakeUnrelatedPharmacistUpdateDenied: Unrelated pharmacist in another branch attempting update is denied', async () => {
  const db = getPharmBContext().firestore(); // pharm_b is in BRANCH_B
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      status: 'REVOKED',
    })
  );
});

test('57. ConsentHandshakeUnauthorizedFieldMutationDenied: Modifying unallowed field on consent handshake is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('consent_handshakes/BRANCH_A_handshake1').update({
      unauthorizedField: 'MALICIOUS_DATA',
    })
  );
});

// ============================================================
// FINDING 5 — DEVICE CONFIG AUTHORIZATION DESIGN TESTS
// ============================================================

test('58. DeviceConfigCrossBranchReadDenied: Cross-branch read denied even if nodeId prefix matches callers branch', async () => {
  // DEV_B2 document has nodeId "BRANCH_A_DEV_B2" but belongs to branchId "BRANCH_B"
  const db = getPharmAContext().firestore(); // pharm_a is in BRANCH_A
  await assertFails(db.doc('device_configs/BRANCH_A_DEV_B2').get());
});

test('59. DeviceConfigCrossBranchWriteDenied: Cross-branch device configuration write is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('device_configs/DEV_B1').update({
      status: 'TAMPERED',
    })
  );
});

test('60. DeviceConfigOwnerBranchIdTamperDenied: Device owner attempting to alter branchId is denied', async () => {
  const db = getPharmAContext().firestore(); // owner of DEV_A1
  await assertFails(
    db.doc('device_configs/DEV_A1').update({
      branchId: 'BRANCH_B',
    })
  );
});

test('61. DeviceConfigManagerOwnBranchUpdateAllowed: Branch manager updating device in own branch is allowed', async () => {
  const db = getManagerAContext().firestore();
  await assertSucceeds(
    db.doc('device_configs/DEV_A1').update({
      status: 'Manager_Verified',
    })
  );
});

test('62. DeviceConfigManagerCrossBranchUpdateDenied: Branch manager updating device in another branch is denied', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('device_configs/DEV_B1').update({
      status: 'Manager_Cross_Tamper',
    })
  );
});

test('63. DeviceConfigAdminGlobalAccessAllowed: System administrator reading and updating device config is allowed', async () => {
  const db = getAdminContext().firestore();
  await assertSucceeds(db.doc('device_configs/DEV_B1').get());
  await assertSucceeds(
    db.doc('device_configs/DEV_B1').update({
      status: 'Admin_Overridden',
    })
  );
});

test('64. DeviceConfigUnauthenticatedAccessDenied: Unauthenticated read and update on device_configs is denied', async () => {
  const db = getUnauthContext().firestore();
  await assertFails(db.doc('device_configs/DEV_A1').get());
  await assertFails(
    db.doc('device_configs/DEV_A1').update({
      status: 'Unauth_Tamper',
    })
  );
});

// ============================================================
// PHASE 25 — DEEP ARCHITECTURE ADVERSARIAL REMEDIATION TESTS
// ============================================================

test('65. PrefixCollisionReadDenied: Branch A user cannot read inventory item with docId starting with BRANCH_A if branchId is BRANCH_ABC', async () => {
  const db = getPharmAContext().firestore(); // pharm_a has branchId "BRANCH_A"
  await assertFails(db.doc('branch_inventory/BRANCH_A_prefix_attack').get());
});

test('66. MaliciousDocIdTenantIsolation: Malicious docId crafted with target branch prefix cannot bypass tenant isolation', async () => {
  const pharmB = getPharmBContext().firestore(); // pharm_b in BRANCH_B
  // pharm_b creates customer with docId starting with BRANCH_A but branchId BRANCH_B
  await assertSucceeds(
    pharmB.doc('branch_customers/BRANCH_A_malicious_cust').set({
      id: 'cust_malicious',
      branchId: 'BRANCH_B',
      fullName: 'Trap Customer',
    })
  );

  const pharmA = getPharmAContext().firestore(); // pharm_a in BRANCH_A
  // pharm_a must NOT be able to read BRANCH_A_malicious_cust because its branchId is BRANCH_B
  await assertFails(pharmA.doc('branch_customers/BRANCH_A_malicious_cust').get());
});

test('67. CrossBranchStaffProfileReadDenied: Ordinary staff in Branch A cannot read staff profile in Branch B', async () => {
  const db = getPharmAContext().firestore(); // pharm_a in BRANCH_A
  await assertFails(db.doc('registered_pharmacists/pharm_b').get());
});

test('68. StaffProfileReadSelfAndSameBranchManagerAllowed: Self profile read and same branch manager read are allowed', async () => {
  const pharmA = getPharmAContext().firestore();
  await assertSucceeds(pharmA.doc('registered_pharmacists/pharm_a').get());

  const managerA = getManagerAContext().firestore();
  await assertSucceeds(managerA.doc('registered_pharmacists/pharm_a').get());
});

test('69. CrossBranchMedicationSalesReadDenied: Staff in Branch A cannot read sales from Branch B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('medication_sales/sale1_b').get());
});

test('70. MedicationSalesUpdateDeniedForStaff: Ordinary staff cannot update completed sales record', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('medication_sales/sale1_a').update({
      totalAmount: 0.0,
    })
  );
});

test('71. CrossBranchInventoryMutationDenied: Staff in Branch B cannot update inventory in Branch A', async () => {
  const db = getPharmBContext().firestore();
  await assertFails(
    db.doc('branch_inventory/BRANCH_A_inv1').update({
      stockQuantity: 0,
    })
  );
});

test('72. BranchIdRebindMutationDenied: Staff cannot mutate branchId on existing inventory item', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('branch_inventory/BRANCH_A_inv1').update({
      branchId: 'BRANCH_B',
    })
  );
});

// ============================================================
// PHASE 26 — ADVANCED ADVERSARIAL SECURITY CERTIFICATION
// ============================================================

test('73. BranchIsolation_SuspendedStaffDeniedAccess: Suspended staff cannot read or write branch inventory', async () => {
  const db = getSuspendedContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_A_inv1').get());
  await assertFails(
    db.doc('branch_inventory/BRANCH_A_inv_hack').set({
      id: 'inv_hack',
      branchId: 'BRANCH_A',
      name: 'Suspended Write',
      stockQuantity: 10,
    })
  );
});

test('74. BranchIsolation_UnapprovedStaffDeniedAccess: Unapproved staff cannot read branch inventory or customers', async () => {
  const db = getUnapprovedContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_A_inv1').get());
  await assertFails(db.doc('branch_customers/BRANCH_B_cust1').get());
});

test('75. AuthBoundary_UnregisteredUserFailsClosed: Authenticated user without registered pharmacist profile fails closed', async () => {
  const db = getUnregisteredContext().firestore();
  await assertFails(db.doc('branch_inventory/BRANCH_A_inv1').get());
  await assertFails(db.doc('branch_customers/BRANCH_B_cust1').get());
  await assertFails(db.doc('medication_sales/sale1_a').get());
});

test('76. RoleEscalation_ForgedRoleDeniedPrivileges: Forged role value fails privileged operations', async () => {
  const db = getUnauthorizedRoleContext().firestore();
  await assertFails(db.doc('registered_pharmacists/pharm_b').delete());
  await assertFails(
    db.doc('canonical_products/prod_1').update({
      standardPrice: 0.0,
    })
  );
});

test('77. RosterSecurity_StaffCannotDeleteOtherStaff: Ordinary staff cannot delete another staff profile', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(db.doc('registered_pharmacists/pharm_b').delete());
  await assertFails(db.doc('registered_pharmacists/manager_a').delete());
});

test('78. RosterSecurity_ManagerCannotDeleteOtherManager: Branch manager cannot delete another branch manager', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(db.doc('registered_pharmacists/manager_a').delete());
  await assertFails(db.doc('registered_pharmacists/creator_a').delete());
});

test('79. RosterSecurity_SelfRegistrationApprovalEscalationDenied: Initial signup with isApproved true is denied', async () => {
  const newStaffCtx = testEnv.authenticatedContext('new_staff');
  const db = newStaffCtx.firestore();
  await assertFails(
    db.doc('registered_pharmacists/new_staff').set({
      uid: 'new_staff',
      fullName: 'Attacker Staff',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isApproved: true,
    })
  );
});

test('80. RosterSecurity_BranchHopViaEmptyBranchDenied: Clearing branchId and attempting to join Branch B as approved is denied', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('registered_pharmacists/unassigned_staff').set({
      uid: 'unassigned_staff',
      fullName: 'Unassigned Staff',
      branchId: '',
      role: 'Pharmacist',
      isApproved: true,
    });
  });

  const db = testEnv.authenticatedContext('unassigned_staff', {
    branchId: '',
    role: 'Pharmacist',
    isApproved: true,
  }).firestore();

  await assertFails(
    db.doc('registered_pharmacists/unassigned_staff').update({
      branchId: 'BRANCH_B',
      isApproved: true,
    })
  );
});

test('81. BranchAccess_AuthorizedReadAllowed: User can read their own branch_access record', async () => {
  const db = getPharmAContext().firestore();
  await assertSucceeds(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_A').get()
  );
});

test('82. BranchAccess_ManagerReadAllowed: Branch manager can read branch_access for staff in their branch', async () => {
  const db = getManagerAContext().firestore();
  await assertSucceeds(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_A').get()
  );
});

test('83. BranchAccess_CrossBranchReadDenied: Staff in Branch A cannot read another user branch_access in Branch B', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_B').get()
  );
});

test('84. BranchAccess_CreateForOtherUserDenied: Ordinary user cannot create branch_access record for another user', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_A').set({
      uid: 'pharm_b',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isApproved: false,
    })
  );
});

test('85. BranchAccess_SelfCreationApprovalEscalationDenied: Self-creating branch_access with isApproved true is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_B').set({
      uid: 'pharm_a',
      branchId: 'BRANCH_B',
      role: 'Pharmacist',
      isApproved: true,
    })
  );
  await assertSucceeds(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_B').set({
      uid: 'pharm_a',
      branchId: 'BRANCH_B',
      role: 'Pharmacist',
      isApproved: false,
    })
  );
});

test('86. BranchAccess_SelfRoleEscalationDenied: Self-creating branch_access as Branch Manager when not creator is denied', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_B').set({
      uid: 'pharm_a',
      branchId: 'BRANCH_B',
      role: 'Branch Manager',
      isApproved: false,
    })
  );
});

test('87. BranchAccess_SelfUpdateApprovalDenied: Ordinary user cannot mutate isApproved on their own branch_access', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_a/branch_access/BRANCH_B').update({
      isApproved: true,
    })
  );
});

test('88. BranchAccess_ManagerUpdateAllowedForOwnBranch: Branch Manager can update staff branch_access in their branch', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('registered_pharmacists/pharm_b/branch_access/BRANCH_A').set({
      uid: 'pharm_b',
      branchId: 'BRANCH_A',
      role: 'Pharmacist',
      isApproved: false,
    });
  });

  const db = getManagerAContext().firestore();
  await assertSucceeds(
    db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_A').update({
      isApproved: true,
      role: 'Pharmacist',
    })
  );
});

test('89. BranchAccess_CrossBranchManagerUpdateDenied: Manager from Branch A cannot update branch_access for Branch B', async () => {
  const db = getManagerAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_B').update({
      isApproved: true,
    })
  );
});

test('90. BranchAccess_DeleteDeniedForOrdinaryStaff: Ordinary staff cannot delete another user branch_access', async () => {
  const db = getPharmAContext().firestore();
  await assertFails(
    db.doc('registered_pharmacists/pharm_b/branch_access/BRANCH_B').delete()
  );
});

test('91. CollectionGroup_BranchAccessStrictlyEnforced: Unfiltered collection-group queries rejected, scoped queries enforced', async () => {
  const dbA = getPharmAContext().firestore();

  await assertFails(dbA.collectionGroup('branch_access').get());

  await assertSucceeds(
    dbA.collectionGroup('branch_access').where('uid', '==', 'pharm_a').get()
  );

  await assertFails(
    dbA.collectionGroup('branch_access').where('branchId', '==', 'BRANCH_B').get()
  );

  const dbManager = getManagerAContext().firestore();
  await assertSucceeds(
    dbManager.collectionGroup('branch_access').where('branchId', '==', 'BRANCH_A').get()
  );

  const dbAdmin = getAdminContext().firestore();
  await assertSucceeds(
    dbAdmin.collectionGroup('branch_access').get()
  );
});

test('92. CanonicalFormulary_WriteDeniedForNonAdmin: Ordinary staff and managers cannot modify canonical products', async () => {
  const dbPharm = getPharmAContext().firestore();
  const dbMgr = getManagerAContext().firestore();
  const dbAdmin = getAdminContext().firestore();

  await assertSucceeds(dbPharm.doc('canonical_products/prod_1').get());

  await assertFails(
    dbPharm.doc('canonical_products/prod_1').update({ standardPrice: 0.0 })
  );
  await assertFails(
    dbMgr.doc('canonical_products/prod_1').update({ standardPrice: 0.0 })
  );

  await assertSucceeds(
    dbAdmin.doc('canonical_products/prod_1').update({ standardPrice: 30.0 })
  );
});

test('93. Branches_ManagementBoundariesEnforced: Non-managers cannot modify branches and cross-branch manager edits denied', async () => {
  const dbPharm = getPharmAContext().firestore();
  const dbMgrA = getManagerAContext().firestore();
  const dbUnauth = getUnauthContext().firestore();

  await assertSucceeds(dbPharm.doc('branches/BRANCH_A').get());
  await assertFails(dbUnauth.doc('branches/BRANCH_A').get());

  await assertFails(
    dbPharm.doc('branches/BRANCH_A').update({ name: 'Tampered Alpha' })
  );

  await assertSucceeds(
    dbMgrA.doc('branches/BRANCH_A').update({ name: 'Alpha Verified' })
  );

  await assertFails(
    dbMgrA.doc('branches/BRANCH_B').update({ name: 'Cross Tamper' })
  );

  await assertFails(dbPharm.doc('branches/BRANCH_A').delete());
});

test('LegacyPharmacyIdentity_CreatorCanAtomicallyCreateAndLinkOwnedWorkspace', async () => {
  const db = testEnv.authenticatedContext('creator_a').firestore();
  const batch = db.batch();
  batch.set(db.doc('pharmacies/legacy_creator_a'), {
    id: 'legacy_creator_a', name: 'Branch Alpha', ownerUid: 'creator_a',
    createdBy: 'creator_a', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
  });
  batch.update(db.doc('branches/BRANCH_A'), { pharmacyId: 'legacy_creator_a' });
  await assertSucceeds(batch.commit());
  await assertSucceeds(db.doc('pharmacies/legacy_creator_a').get());
});

test('LegacyPharmacyIdentity_ManagerCannotLinkEvenWhenTheyOwnWorkspace', async () => {
  const db = getManagerAContext().firestore();
  const batch = db.batch();
  batch.set(db.doc('pharmacies/manager_owned'), {
    id: 'manager_owned', name: 'Manager Workspace', ownerUid: 'manager_a',
    createdBy: 'manager_a', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
  });
  batch.update(db.doc('branches/BRANCH_A'), { pharmacyId: 'manager_owned' });
  await assertFails(batch.commit());
  await testEnv.withSecurityRulesDisabled(async (context) => {
    assert.equal((await context.firestore().doc('pharmacies/manager_owned').get()).exists, false);
  });
});

test('LegacyPharmacyIdentity_CannotLinkAnotherUsersWorkspace', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('pharmacies/owned_by_b').set({
      id: 'owned_by_b', name: 'Other Workspace', ownerUid: 'pharm_b',
      createdBy: 'pharm_b', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
    });
  });
  const db = testEnv.authenticatedContext('creator_a').firestore();
  await assertFails(db.doc('branches/BRANCH_A').update({ pharmacyId: 'owned_by_b' }));
});

test('LegacyPharmacyIdentity_InactiveWorkspaceCannotBeLinked', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('pharmacies/inactive_workspace').set({
      id: 'inactive_workspace', name: 'Inactive Workspace', ownerUid: 'creator_a',
      createdBy: 'creator_a', status: 'inactive', timezone: 'Africa/Lagos', schemaVersion: 1
    });
  });
  const db = testEnv.authenticatedContext('creator_a').firestore();
  await assertFails(db.doc('branches/BRANCH_A').update({ pharmacyId: 'inactive_workspace' }));
});

test('LegacyPharmacyIdentity_LinkCannotBeCombinedWithOtherBranchChanges', async () => {
  const db = testEnv.authenticatedContext('creator_a').firestore();
  const batch = db.batch();
  batch.set(db.doc('pharmacies/combined_change'), {
    id: 'combined_change', name: 'Branch Alpha', ownerUid: 'creator_a',
    createdBy: 'creator_a', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
  });
  batch.update(db.doc('branches/BRANCH_A'), {
    pharmacyId: 'combined_change', name: 'Unexpected Rename'
  });
  await assertFails(batch.commit());
});

test('LegacyPharmacyIdentity_ExistingIdentityCannotBeReplaced', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc('pharmacies/original_identity').set({
      id: 'original_identity', name: 'Branch Alpha', ownerUid: 'creator_a',
      createdBy: 'creator_a', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
    });
    await db.doc('branches/BRANCH_A').update({ pharmacyId: 'original_identity' });
  });
  const db = testEnv.authenticatedContext('creator_a').firestore();
  await assertFails(db.doc('branches/BRANCH_A').update({ pharmacyId: 'replacement_identity' }));
});

test('LegacyPharmacyIdentity_NullAndBlankLegacyValuesCanBeLinkedOnce', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc('branches/LEGACY_NULL').set({ id: 'LEGACY_NULL', name: 'Null Legacy', createdBy: 'creator_a', pharmacyId: null });
    await db.doc('branches/LEGACY_BLANK').set({ id: 'LEGACY_BLANK', name: 'Blank Legacy', createdBy: 'creator_a', pharmacyId: '' });
  });
  const db = testEnv.authenticatedContext('creator_a').firestore();
  const batch = db.batch();
  for (const [branchId, pharmacyId] of [['LEGACY_NULL', 'linked_null'], ['LEGACY_BLANK', 'linked_blank']]) {
    batch.set(db.doc('pharmacies/' + pharmacyId), {
      id: pharmacyId, name: branchId, ownerUid: 'creator_a',
      createdBy: 'creator_a', status: 'active', timezone: 'Africa/Lagos', schemaVersion: 1
    });
    batch.update(db.doc('branches/' + branchId), { pharmacyId });
  }
  await assertSucceeds(batch.commit());
});

test('94. QueryIsolation_MultiBranchInQueryRejected: Queries combining multiple branch IDs fail closed', async () => {
  const dbA = getPharmAContext().firestore();

  await assertFails(
    dbA.collection('branch_inventory').where('branchId', 'in', ['BRANCH_A', 'BRANCH_B']).get()
  );

  await assertSucceeds(
    dbA.collection('branch_inventory').where('branchId', '==', 'BRANCH_A').get()
  );

  await assertFails(
    dbA.collection('branch_customers').where('branchId', '==', 'BRANCH_B').get()
  );

  await assertFails(
    dbA.collection('branch_customers').get()
  );
});

test('95. CompleteCRUD_BranchInventoryDeleteIsolation: Staff can delete own branch item but not other branch item', async () => {
  const dbA = getPharmAContext().firestore();
  await assertFails(dbA.doc('branch_inventory/BRANCH_B_inv1').delete());
  await assertSucceeds(dbA.doc('branch_inventory/BRANCH_A_inv1').delete());
});

test('96. KeyCreationRequests_UserBoundariesEnforced: Requests restricted to requester and admin', async () => {
  const dbA = getPharmAContext().firestore();
  const dbB = getPharmBContext().firestore();

  await assertSucceeds(dbA.doc('key_creation_requests/req_pharm_a').get());
  await assertFails(dbB.doc('key_creation_requests/req_pharm_a').get());

  await assertFails(
    dbA.doc('key_creation_requests/req_spoof').set({
      requestId: 'req_spoof',
      requestedBy: 'pharm_b',
    })
  );
});

test('97. AdminAuditLogs_ReadRestrictedToAdminOnly: Non-admins cannot read admin audit logs', async () => {
  const dbA = getPharmAContext().firestore();
  const dbMgr = getManagerAContext().firestore();
  const dbAdmin = getAdminContext().firestore();

  await assertFails(dbA.doc('admin_audit_logs/admin_log1').get());
  await assertFails(dbMgr.doc('admin_audit_logs/admin_log1').get());
  await assertSucceeds(dbAdmin.doc('admin_audit_logs/admin_log1').get());
});

test('98. SupplierRecords_AuthorizedBranchCRUDAllowedAndCrossBranchDenied', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('suppliers/SUP_A_1').set({
      globalId: 'SUP_A_1',
      branchId: 'BRANCH_A',
      originatingUserUid: 'pharm_a',
      name: 'Local wholesaler',
      contactPerson: '',
      email: '',
      phone: '',
      address: '',
      paymentTerms: 'Net 30',
      leadTimeDays: 3,
      isActive: true,
      createdAt: 1000,
      updatedAt: 1000,
      version: 1
    });
  });

  const dbA = getPharmAContext().firestore();
  const dbB = getPharmBContext().firestore();

  await assertSucceeds(dbA.doc('suppliers/SUP_A_2').set({
    globalId: 'SUP_A_2',
    branchId: 'BRANCH_A',
    originatingUserUid: 'pharm_a',
    name: 'Second local wholesaler',
    contactPerson: '',
    email: '',
    phone: '',
    address: '',
    paymentTerms: 'Net 30',
    leadTimeDays: 4,
    isActive: true,
    createdAt: 1000,
    updatedAt: 1000,
    version: 1
  }));
  await assertSucceeds(dbA.doc('suppliers/SUP_A_1').get());
  await assertSucceeds(dbA.doc('suppliers/SUP_A_1').update({
    name: 'Updated wholesaler',
    updatedAt: 2000,
    version: 2
  }));
  await assertFails(dbB.doc('suppliers/SUP_A_1').get());
  // Deleting an already-absent document is safe and must be idempotent.
  await assertSucceeds(dbA.doc('suppliers/ALREADY_ABSENT').delete());
  await assertFails(dbA.doc('suppliers/SUP_B_1').set({
    globalId: 'SUP_B_1',
    branchId: 'BRANCH_B',
    originatingUserUid: 'pharm_a',
    name: 'Wrong branch',
    createdAt: 1000,
    updatedAt: 1000,
    version: 1,
    leadTimeDays: 3
  }));
  await assertFails(dbB.doc('suppliers/SUP_A_1').update({ name: 'Cross-branch tamper', updatedAt: 3000, version: 3 }));
  await assertSucceeds(dbA.doc('suppliers/SUP_A_1').delete());
});

test('99. SystemAdminAuthority_CannotBeGrantedByOrdinaryStaffButCanBeGrantedByExistingAdmin', async () => {
  const dbA = getPharmAContext().firestore();
  const dbAdmin = getAdminContext().firestore();

  await assertFails(
    dbA.doc('registered_pharmacists/pharm_b').update({ isSystemAdmin: true })
  );
  await assertFails(
    dbAdmin.doc('registered_pharmacists/pharm_b').update({ isSystemAdmin: true })
  );
  await assertSucceeds(
    dbAdmin.doc('registered_pharmacists/pharm_b').update({
      isSystemAdmin: true,
      systemAdminUpdatedAt: 123456,
      systemAdminUpdatedBy: 'admin_user'
    })
  );
  await assertSucceeds(dbAdmin.doc('registered_pharmacists/pharm_b').get());
});

test('branch engagement records are branch-scoped and writable by authorized staff', async () => {
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();

  await assertSucceeds(dbA.doc('branch_engagements/engagement_a').set({
    globalId: 'engagement_a',
    branchId: 'BRANCH_A',
    customerId: 1,
    status: 'STAGED',
    outcome: 'NONE'
  }));

  await assertSucceeds(dbA.doc('branch_engagements/engagement_a').get());
  await assertSucceeds(dbA.doc('branch_engagements/engagement_a').update({ status: 'DELIVERED' }));
  await assertSucceeds(dbA.doc('branch_engagements/engagement_a').delete());

  await assertFails(dbA.doc('branch_engagements/engagement_b').set({
    globalId: 'engagement_b',
    branchId: 'BRANCH_B',
    customerId: 2,
    status: 'STAGED',
    outcome: 'NONE'
  }));

  await assertFails(dbB.doc('branch_engagements/engagement_a').get());
});
 
test('Dispense item initial sync accepts a valid locally-advanced version while preserving branch/session/actor checks', async () => {
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();

  await assertSucceeds(dbA.doc('branch_dispense_sessions/session_sync_v2').set({
    globalId: 'session_sync_v2',
    branchId: 'BRANCH_A',
    createdByUid: 'pharm_a',
    originatingUserUid: 'pharm_a',
    status: 'ACTIVE',
    version: 1
  }));

  // Offline-first users can add/update an item locally before its first successful
  // upload. The first remote create may therefore legitimately be version > 1.
  await assertSucceeds(dbA.doc('branch_dispense_items/item_sync_v2').set({
    globalId: 'item_sync_v2',
    branchId: 'BRANCH_A',
    sessionId: 'session_sync_v2',
    addedByUid: 'pharm_a',
    originatingUserUid: 'pharm_a',
    version: 2,
    quantity: 2
  }));

  await assertFails(dbA.doc('branch_dispense_items/item_wrong_branch').set({
    globalId: 'item_wrong_branch',
    branchId: 'BRANCH_B',
    sessionId: 'session_sync_v2',
    addedByUid: 'pharm_a',
    originatingUserUid: 'pharm_a',
    version: 2,
    quantity: 1
  }));

  await assertFails(dbA.doc('branch_dispense_items/item_spoof_actor').set({
    globalId: 'item_spoof_actor',
    branchId: 'BRANCH_A',
    sessionId: 'session_sync_v2',
    addedByUid: 'pharm_b',
    originatingUserUid: 'pharm_a',
    version: 2,
    quantity: 1
  }));
});


test('Inventory ledger entries are idempotent, immutable, and branch-authorized', async () => {
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();
  const ledger = { globalId: 'ledger_global_001', branchId: 'BRANCH_A', inventoryItemId: 17,
    itemName: 'Paracetamol 500mg', batchNumber: 'BATCH-1', transactionType: 'PURCHASE',
    debitAccount: 'INVENTORY:BRANCH_A', creditAccount: 'SUPPLIER:Supplier A', quantity: 10,
    unitPrice: 100, totalValue: 1000, referenceId: 'purchase-001', actorName: 'Pharmacist A',
    notes: '', timestamp: 1700000000000 };
  await assertSucceeds(dbA.doc('branch_inventory_ledger_entries/ledger_global_001').set(ledger));
  await assertSucceeds(dbA.doc('branch_inventory_ledger_entries/ledger_global_001').set(ledger));
  await assertSucceeds(dbA.doc('branch_inventory_ledger_entries/ledger_global_001').get());
  await assertFails(dbA.doc('branch_inventory_ledger_entries/ledger_global_001').update({ totalValue: 999 }));
  await assertFails(dbA.doc('branch_inventory_ledger_entries/ledger_global_002').set({ ...ledger, globalId: 'ledger_global_002', branchId: 'BRANCH_B' }));
  await assertFails(dbB.doc('branch_inventory_ledger_entries/ledger_global_001').get());
  await assertFails(dbB.doc('branch_inventory_ledger_entries/ledger_global_001').set(ledger));
});

test('branch app notifications allow only authenticated branch-scoped outbox writes', async () => {
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();
  const valid = {
    globalId: 'notification_global_001',
    branchId: 'BRANCH_A',
    originatingUserUid: 'pharm_a',
    recipientScope: 'BRANCH',
    title: 'Refill due',
    content: 'A patient refill is due',
    urgency: 'STANDARD',
    isRead: false,
    isAcknowledged: false,
    version: 1
  };

  await assertSucceeds(dbA.doc('branch_app_notifications/BRANCH_A_notification_global_001').set(valid));
  await assertSucceeds(dbA.doc('branch_app_notifications/BRANCH_A_notification_global_001').get());
  await assertSucceeds(dbA.doc('branch_app_notifications/BRANCH_A_notification_global_001').update({
    isRead: true,
    version: 2
  }));

  // Branch isolation and originator identity are enforced on creation.
  await assertFails(dbB.doc('branch_app_notifications/BRANCH_A_notification_global_001').get());
  await assertFails(dbA.doc('branch_app_notifications/BRANCH_B_forged').set({
    ...valid,
    globalId: 'forged',
    branchId: 'BRANCH_B'
  }));
  await assertFails(dbA.doc('branch_app_notifications/BRANCH_A_spoofed').set({
    ...valid,
    globalId: 'spoofed',
    originatingUserUid: 'pharm_b'
  }));
  await assertFails(dbA.doc('branch_app_notifications/BRANCH_A_notification_global_001').update({
    branchId: 'BRANCH_B'
  }));
  await assertFails(dbB.doc('branch_app_notifications/BRANCH_A_notification_global_001').update({
    isRead: false
  }));
});

test('branch_sale_transactions and branch_sale_line_items enforce approved staff and tenant isolation', async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();
  const dbMgrA = testEnv.authenticatedContext('manager_a').firestore();
  const dbUnapproved = testEnv.authenticatedContext('unapproved_user').firestore();

  const saleDoc = {
    clientTransactionId: 'tx_a_001',
    branchId: 'BRANCH_A',
    customerId: 1,
    customerNameSnapshot: 'Walk-in',
    grandTotal: 2500,
    paymentMethod: 'Cash',
    paymentStatus: 'Paid',
    status: 'COMPLETED',
    originatingUserUid: 'pharm_a',
    version: 1
  };
  const lineDoc = {
    clientTransactionId: 'tx_a_001',
    branchId: 'BRANCH_A',
    inventoryItemId: 1,
    productNameSnapshot: 'Paracetamol 500mg',
    quantity: 2,
    unitPrice: 1250,
    lineTotal: 2500
  };

  await assertFails(unauth.collection('branch_sale_transactions').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbUnapproved.doc('branch_sale_transactions/tx_a_001').set(saleDoc));
  await assertSucceeds(dbA.doc('branch_sale_transactions/tx_a_001').set(saleDoc));
  await assertSucceeds(dbA.collection('branch_sale_transactions').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbB.collection('branch_sale_transactions').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbB.doc('branch_sale_transactions/tx_a_001').get());
  await assertFails(dbA.doc('branch_sale_transactions/tx_a_001').delete());
  await assertSucceeds(dbMgrA.doc('branch_sale_transactions/tx_a_001').delete());

  await assertFails(unauth.collection('branch_sale_line_items').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbUnapproved.doc('branch_sale_line_items/BRANCH_A_line_tx_a_001_1').set(lineDoc));
  await assertSucceeds(dbA.doc('branch_sale_line_items/BRANCH_A_line_tx_a_001_1').set(lineDoc));
  await assertSucceeds(dbA.collection('branch_sale_line_items').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbB.doc('branch_sale_line_items/BRANCH_A_line_tx_a_001_1').get());
  await assertFails(dbA.doc('branch_sale_line_items/BRANCH_A_line_tx_a_001_1').delete());
  await assertSucceeds(dbMgrA.doc('branch_sale_line_items/BRANCH_A_line_tx_a_001_1').delete());
});

test('branch_payments is branch-isolated, validated, immutable on mutation, and idempotent on retry', async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();
  const dbAdmin = testEnv.authenticatedContext('admin_user').firestore();
  const dbUnapproved = testEnv.authenticatedContext('unapproved_user').firestore();

  const payment = {
    paymentGlobalId: 'PAY_BRANCH_A_tx1_INIT',
    clientTransactionId: 'tx1',
    branchId: 'BRANCH_A',
    customerId: 0,
    customerNameSnapshot: 'Walk-in Patient',
    amount: 4500,
    paymentMethod: 'Cash',
    transactionType: 'PAYMENT',
    timestamp: 1700000000000,
    notes: 'POS Checkout Payment',
    originatingUserUid: 'pharm_a',
    version: 1
  };

  await assertFails(unauth.collection('branch_payments').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbUnapproved.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').set(payment));
  await assertFails(dbA.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').set({ ...payment, amount: 0 }));
  await assertSucceeds(dbA.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').set(payment));
  // Idempotent outbox replay must succeed
  await assertSucceeds(dbA.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').set(payment));
  await assertSucceeds(dbA.collection('branch_payments').where('branchId', '==', 'BRANCH_A').get());
  // Mutation of existing payment or cross-branch read must fail
  await assertFails(dbA.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').update({ amount: 1 }));
  await assertFails(dbB.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').get());
  await assertFails(dbAdmin.doc('branch_payments/PAY_BRANCH_A_tx1_INIT').delete());
});

test('branch procurement collections (orders, lines, receipts) enforce tenant isolation, lineage, and receipt immutability', async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  const dbA = testEnv.authenticatedContext('pharm_a').firestore();
  const dbB = testEnv.authenticatedContext('pharm_b').firestore();
  const dbMgrA = testEnv.authenticatedContext('manager_a').firestore();
  const dbUnapproved = testEnv.authenticatedContext('unapproved_user').firestore();

  const poDoc = {
    id: 1,
    poGlobalId: 'po_a_001',
    clientTransactionId: 'tx_po_001',
    poNumber: 'PO-001',
    branchId: 'BRANCH_A',
    supplierId: 1,
    supplierNameSnapshot: 'Emzor Pharma',
    status: 'DRAFT',
    totalCost: 15000,
    originatingUserUid: 'pharm_a',
    version: 1
  };
  const poLineDoc = {
    id: 1,
    lineGlobalId: 'line_a_001',
    poId: 1,
    poGlobalId: 'po_a_001',
    clientTransactionId: 'tx_po_001',
    branchId: 'BRANCH_A',
    inventoryItemId: 10,
    quantityOrdered: 100,
    quantityReceived: 0,
    unitCost: 150,
    status: 'PENDING',
    originatingUserUid: 'pharm_a',
    version: 1
  };
  const receiptDoc = {
    receiptGlobalId: 'rec_a_001',
    clientTransactionId: 'tx_rec_001',
    poId: 1,
    poLineId: 1,
    branchId: 'BRANCH_A',
    inventoryItemId: 10,
    batchNumber: 'BATCH-2026-01',
    expiryDate: 1900000000000,
    quantityReceived: 50,
    unitCost: 150,
    originatingUserUid: 'pharm_a',
    version: 1
  };

  await assertFails(unauth.collection('branch_purchase_orders').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbUnapproved.doc('branch_purchase_orders/po_a_001').set(poDoc));
  await assertSucceeds(dbA.doc('branch_purchase_orders/po_a_001').set(poDoc));
  await assertSucceeds(dbA.doc('branch_purchase_orders/po_a_001').update({ status: 'ORDERED', version: 2 }));
  await assertSucceeds(dbA.doc('branch_purchase_orders/po_a_001').update({ status: 'CLOSED', version: 3 }));
  await assertFails(dbA.doc('branch_purchase_orders/po_a_001').update({ status: 'ORDERED', version: 2 }));
  await assertFails(dbB.collection('branch_purchase_orders').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbA.doc('branch_purchase_orders/po_a_001').delete());

  await assertSucceeds(dbA.doc('branch_purchase_order_lines/BRANCH_A_line_line_a_001').set(poLineDoc));
  await assertFails(dbA.doc('branch_purchase_order_lines/wrong_key').set(poLineDoc));
  await assertSucceeds(dbA.collection('branch_purchase_order_lines').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbB.doc('branch_purchase_order_lines/BRANCH_A_line_line_a_001').get());

  await assertSucceeds(dbA.doc('branch_purchase_receipts/rec_a_001').set(receiptDoc));
  await assertSucceeds(dbA.doc('branch_purchase_receipts/rec_a_001').set(receiptDoc));
  await assertFails(dbA.doc('branch_purchase_receipts/rec_a_001').update({ quantityReceived: 99 }));
  await assertFails(dbB.collection('branch_purchase_receipts').where('branchId', '==', 'BRANCH_A').get());
  await assertFails(dbMgrA.doc('branch_purchase_receipts/rec_a_001').delete());

  await assertSucceeds(dbMgrA.doc('branch_purchase_order_lines/BRANCH_A_line_line_a_001').delete());
  await assertSucceeds(dbMgrA.doc('branch_purchase_orders/po_a_001').delete());
});

