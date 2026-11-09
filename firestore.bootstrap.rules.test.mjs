import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: 'demo-careflux-bootstrap',
    firestore: {
      rules: readFileSync('firestore.rules', 'utf8'),
      host: '127.0.0.1',
      port: 8088,
    },
  });
});

after(async () => {
  await testEnv?.cleanup();
});

test('atomic new-user branch bootstrap is authorized only for the branch creator', async () => {
  const uid = 'new_bootstrap_user';
  const branchId = 'CF-BOOTSTRAP-001';
  const pharmacyId = 'PHARM-BOOTSTRAP-001';
  const db = testEnv.authenticatedContext(uid).firestore();

  const batch = db.batch();
  // New branches must be linked to an active pharmacy workspace in the same
  // atomic bootstrap operation. The rules validate this relationship with
  // getAfter(), so the workspace and branch are deliberately created together.
  batch.set(db.doc(`pharmacies/${pharmacyId}`), {
    id: pharmacyId,
    ownerUid: uid,
    createdBy: uid,
    status: 'active',
    timezone: 'Africa/Lagos',
    schemaVersion: 1,
  });
  batch.set(db.doc(`branches/${branchId}`), {
    id: branchId,
    pharmacyId,
    name: 'Bootstrap Pharmacy',
    lga: 'Ikeja',
    state: 'Lagos',
    createdBy: uid,
    managerId: uid,
    managerName: 'Bootstrap Pharmacist',
    managerEmail: 'bootstrap@example.com',
    isActive: true,
  });
  batch.set(db.doc(`registered_pharmacists/${uid}/branch_access/${branchId}`), {
    branchId,
    uid,
    role: 'Branch Manager',
    isApproved: true,
    isPrimary: true,
    grantedBy: uid,
  });
  batch.set(db.doc(`registered_pharmacists/${uid}`), {
    uid,
    email: 'bootstrap@example.com',
    displayName: 'Bootstrap Pharmacist',
    branchId,
    branchName: 'Bootstrap Pharmacy',
    role: 'Branch Manager',
    isApproved: true,
    isSystemAdmin: false,
    isSuspended: false,
  });

  await assertSucceeds(batch.commit());
});

test('atomic bootstrap cannot attach a privileged profile to a branch owned by another user', async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc('branches/FOREIGN-BRANCH').set({
      id: 'FOREIGN-BRANCH',
      name: 'Foreign Pharmacy',
      createdBy: 'legitimate_owner',
      managerId: 'legitimate_owner',
      isActive: true,
    });
  });

  const attackerUid = 'bootstrap_attacker';
  const db = testEnv.authenticatedContext(attackerUid).firestore();
  const batch = db.batch();
  batch.set(db.doc(`registered_pharmacists/${attackerUid}`), {
    uid: attackerUid,
    email: 'attacker@example.com',
    displayName: 'Attacker',
    branchId: 'FOREIGN-BRANCH',
    branchName: 'Foreign Pharmacy',
    role: 'Branch Manager',
    isApproved: true,
    isSystemAdmin: false,
    isSuspended: false,
  });
  batch.set(db.doc(`registered_pharmacists/${attackerUid}/branch_access/FOREIGN-BRANCH`), {
    branchId: 'FOREIGN-BRANCH',
    uid: attackerUid,
    role: 'Branch Manager',
    isApproved: true,
    isPrimary: true,
    grantedBy: attackerUid,
  });

  await assertFails(batch.commit());
});
