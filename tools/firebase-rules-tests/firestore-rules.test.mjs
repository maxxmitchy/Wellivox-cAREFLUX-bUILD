import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import { initializeTestEnvironment, assertFails, assertSucceeds } from '@firebase/rules-unit-testing';
import { doc, getDoc, setDoc, updateDoc } from 'firebase/firestore';
import { getBytes, ref, uploadBytes } from 'firebase/storage';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const [firestoreRules, storageRules] = await Promise.all([
  readFile(path.join(root, 'firestore.rules'), 'utf8'),
  readFile(path.join(root, 'storage.rules'), 'utf8'),
]);
const env = await initializeTestEnvironment({
  projectId: 'demo-careflux-prescription-rules',
  firestore: { rules: firestoreRules },
  storage: { rules: storageRules },
});
after(async () => env.cleanup());

const classificationIsolationRules = `rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    function classificationAllowed() {
      return request.resource.data.get('prescriptionStatus', 'UNCLASSIFIED') == 'UNCLASSIFIED' ||
        ('role' in request.auth.token) && request.auth.token.role == 'Pharmacist';
    }
    match /branch_inventory/{docId} {
      allow create, update: if request.auth != null && classificationAllowed();
    }
  }
}`
const isolationEnv = await initializeTestEnvironment({
  projectId: 'demo-careflux-classification-isolation',
  firestore: { rules: classificationIsolationRules },
});
after(async () => isolationEnv.cleanup());

const profileClassificationRules = `rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    function profileExists() {
      return exists(/databases/$(database)/documents/registered_pharmacists/$(request.auth.uid));
    }
    function getProfile() {
      return get(/databases/$(database)/documents/registered_pharmacists/$(request.auth.uid)).data;
    }
    function updateClassificationAllowed(profile) {
      let branchId = profile.branchId;
      let classificationChanged =
        request.resource.data.diff(resource.data).affectedKeys().hasAny(['prescriptionStatus']);
      return classificationChanged
        ? (
            branchId != null &&
            resource.data.branchId == branchId &&
            request.resource.data.branchId == resource.data.branchId &&
            (
              request.resource.data.get('prescriptionStatus', 'UNCLASSIFIED') == 'UNCLASSIFIED' ||
              (('role' in profile) && profile.role == 'Pharmacist')
            ) &&
            !request.resource.data.diff(resource.data).affectedKeys().hasAny([
              'rescueHandoffTransferId',
              'rescueHandoffListingId',
              'rescueHandoffSourceBatchGlobalId',
              'rescueSaleEventId',
              'rescueListingId'
            ])
          )
        : false;
    }
    match /registered_pharmacists/{uid} {
      allow read: if request.auth != null && request.auth.uid == uid;
    }
    match /branch_inventory/{docId} {
      allow update: if request.auth != null && profileExists() &&
        updateClassificationAllowed(getProfile());
    }
  }
}`;
const profileIsolationEnv = await initializeTestEnvironment({
  projectId: 'demo-careflux-profile-classification',
  firestore: { rules: profileClassificationRules },
});
after(async () => profileIsolationEnv.cleanup());

test('profile-backed classification predicate denies cashier without evaluator errors', async () => {
  const uid = 'profile-cashier-update';
  const branchId = 'profile-branch-update';
  const path = 'branch_inventory/profile-item-update';
  await profileIsolationEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc('registered_pharmacists/' + uid).set({
      uid, branchId, role: 'Cashier', isApproved: true, isSuspended: false,
    });
    await db.doc(path).set({
      branchId, globalId: 'profile-item', entityType: 'INVENTORY_ITEM',
      name: 'Profile isolation medicine', stockQuantity: 0,
      prescriptionStatus: 'UNCLASSIFIED',
    });
  });
  const db = profileIsolationEnv.authenticatedContext(uid).firestore();
  await assertFails(updateDoc(doc(db, path), {
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});

const predicateMatrixRules = `rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    function profile() {
      return get(/databases/$(database)/documents/profiles/$(request.auth.uid)).data;
    }
    match /matrix/{docId} {
      // A: direct resulting-field read, no helpers or map methods.
      allow update: if request.auth != null &&
        request.resource.data.prescriptionStatus == 'UNCLASSIFIED';
    }
    match /matrix_get/{docId} {
      // B: Map.get with a default, isolated from role/profile checks.
      allow update: if request.auth != null &&
        request.resource.data.get('prescriptionStatus', 'UNCLASSIFIED') == 'UNCLASSIFIED';
    }
    match /matrix_token/{docId} {
      // C: role token access, isolated from document field reads.
      allow update: if request.auth != null &&
        request.auth.token.role == 'Pharmacist';
    }
    match /matrix_profile/{docId} {
      // D: profile document fetch and field access only.
      allow update: if request.auth != null &&
        profile().role == 'Pharmacist';
    }
    match /matrix_diff/{docId} {
      // E: affectedKeys diff plus a resulting-value restriction; the diff alone only detects change.
      allow update: if request.auth != null &&
        request.resource.data.diff(resource.data).affectedKeys().hasAny(['prescriptionStatus']) &&
        request.resource.data.prescriptionStatus == 'UNCLASSIFIED';
    }
    match /matrix_true/{docId} {
      // F: baseline update rule; verifies request and document setup independently.
      allow update: if request.auth != null && true;
    }
    match /matrix_resource/{docId} {
      // G: read the persisted document field only.
      allow update: if request.auth != null &&
        resource.data.prescriptionStatus == 'UNCLASSIFIED';
    }
    match /matrix_keys/{docId} {
      // H: inspect resulting map keys without reading a field value.
      allow update: if request.auth != null &&
        request.resource.data.keys().hasAny(['prescriptionStatus']);
    }
    match /matrix_get_no_default/{docId} {
      // I: Map.get without a default.
      allow update: if request.auth != null &&
        request.resource.data.get('prescriptionStatus') == 'UNCLASSIFIED';
    }
    match /profiles/{uid} {
      allow read: if request.auth != null && request.auth.uid == uid;
    }
  }
}`;
const predicateMatrixEnv = await initializeTestEnvironment({
  projectId: 'demo-careflux-predicate-matrix',
  firestore: { rules: predicateMatrixRules },
});
after(async () => predicateMatrixEnv.cleanup());

test('predicate matrix: direct resulting-field read denies cashier cleanly', async () => {
  await runMatrixDeniedCase('matrix', 'direct');
});
test('predicate matrix: Map.get default denies cashier cleanly', async () => {
  await runMatrixDeniedCase('matrix_get', 'get');
});
test('predicate matrix: role token access denies cashier cleanly', async () => {
  await runMatrixDeniedCase('matrix_token', 'token');
});
test('predicate matrix: profile fetch and field access denies cashier cleanly', async () => {
  await runMatrixDeniedCase('matrix_profile', 'profile');
});
test('predicate matrix: diff affectedKeys denies cashier cleanly', async () => {
  await runMatrixDeniedCase('matrix_diff', 'diff');
});

test('predicate matrix: authenticated baseline update succeeds', async () => {
  await runMatrixAllowedCase('matrix_true', 'baseline');
});
test('predicate matrix: persisted resource field read denies changed value cleanly', async () => {
  await runMatrixDeniedCase('matrix_resource', 'resource', 'NON_PRESCRIPTION');
});
test('predicate matrix: resulting map keys check denies nothing and succeeds', async () => {
  await runMatrixAllowedCase('matrix_keys', 'keys');
});
test('predicate matrix: Map.get without default denies changed value cleanly', async () => {
  await runMatrixDeniedCase('matrix_get_no_default', 'get-no-default');
});

async function runMatrixAllowedCase(collection, suffix) {
  const uid = 'matrix-cashier-' + suffix;
  const path = collection + '/item-' + suffix;
  await predicateMatrixEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(path).set({
      branchId: 'matrix-branch', prescriptionStatus: persistedPrescriptionStatus,
      globalId: 'matrix-item', stockQuantity: 0,
    });
  });
  const db = predicateMatrixEnv.authenticatedContext(uid, { role: 'Cashier' }).firestore();
  await assertSucceeds(updateDoc(doc(db, path), { stockQuantity: 1 }));
}

async function runMatrixDeniedCase(collection, suffix, persistedPrescriptionStatus = 'UNCLASSIFIED') {
  const uid = 'matrix-cashier-' + suffix;
  const path = collection + '/item-' + suffix;
  await predicateMatrixEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(path).set({
      branchId: 'matrix-branch', prescriptionStatus: 'UNCLASSIFIED',
      globalId: 'matrix-item', stockQuantity: 0,
    });
    await db.doc('profiles/' + uid).set({ role: 'Cashier', branchId: 'matrix-branch' });
  });
  const db = predicateMatrixEnv.authenticatedContext(uid, { role: 'Cashier' }).firestore();
  await assertFails(updateDoc(doc(db, path), { prescriptionStatus: 'NON_PRESCRIPTION' }));
}

async function seedIsolationCase(suffix) {
  const branchId = 'isolated-branch-' + suffix;
  const uid = 'isolated-cashier-' + suffix;
  const inventoryPath = 'branch_inventory/' + branchId + '_item';
  await isolationEnv.withSecurityRulesDisabled(async (context) => {
    await context.firestore().doc(inventoryPath).set({
      branchId, globalId: 'item', entityType: 'INVENTORY_ITEM',
      name: 'Isolation test medicine', stockQuantity: 0,
      prescriptionStatus: 'UNCLASSIFIED',
    });
  });
  return { branchId, uid, inventoryPath };
}

test('isolated classification policy denies cashier update without evaluation errors', async () => {
  const { uid, inventoryPath } = await seedIsolationCase('update');
  const db = isolationEnv.authenticatedContext(uid, { role: 'Cashier' }).firestore();
  await assertFails(updateDoc(doc(db, inventoryPath), {
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});

test('isolated classification policy denies cashier create without evaluation errors', async () => {
  const { branchId, uid } = await seedIsolationCase('create');
  const db = isolationEnv.authenticatedContext(uid, { role: 'Cashier' }).firestore();
  await assertFails(setDoc(doc(db, 'branch_inventory/' + branchId + '_new'), {
    branchId, globalId: 'new', entityType: 'INVENTORY_ITEM',
    name: 'New isolation medicine', stockQuantity: 0,
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});

test('isolated classification policy permits pharmacist classification', async () => {
  const branchId = 'isolated-branch-pharmacist';
  const uid = 'isolated-pharmacist';
  const inventoryPath = 'branch_inventory/' + branchId + '_item';
  await isolationEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc('registered_pharmacists/' + uid).set({
      uid, branchId, role: 'Pharmacist',
    });
    await db.doc(inventoryPath).set({
      branchId, globalId: 'item', entityType: 'INVENTORY_ITEM',
      name: 'Isolation pharmacist medicine', stockQuantity: 0,
      prescriptionStatus: 'UNCLASSIFIED',
    });
  });
  const db = isolationEnv.authenticatedContext(uid, { role: 'Pharmacist' }).firestore();
  await assertSucceeds(updateDoc(doc(db, inventoryPath), {
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});

test('prescription Firestore records are inaccessible to authenticated clients', async () => {
  const db = env.authenticatedContext('pharmacist-1').firestore();
  const deniedPaths = [
    'prescription_upload_intents/upload-1',
    'prescription_reviews/review-1',
    'branch_prescription_reviews/review-1',
    'prescription_verification_codes/review-1',
    'prescription_active_review_bindings/binding-1',
    'prescription_review_audit/event-1',
    'customer_profiles/customer-1/prescription_reviews/review-1',
  ];
  for (const pathName of deniedPaths) {
    await assertFails(getDoc(doc(db, pathName)), 'read should be denied: ' + pathName);
    await assertFails(setDoc(doc(db, pathName), { clientWrite: true }), 'write should be denied: ' + pathName);
  }
});

test('prescription files are inaccessible through Firebase Storage client SDK', async () => {
  const storage = env.authenticatedContext('customer-1').storage();
  const file = ref(storage, 'customer-prescriptions/customer-1/branch-1/upload-1');
  await assertFails(uploadBytes(file, new Uint8Array([1, 2, 3]), { contentType: 'application/pdf' }));
  await assertFails(getBytes(file));
});

async function seedClassificationCase(suffix) {
  const branchId = 'branch-rules-' + suffix;
  const pharmacistUid = 'pharmacist-' + suffix;
  const cashierUid = 'cashier-' + suffix;
  const itemId = 'item-' + suffix;
  const inventoryPath = 'branch_inventory/' + branchId + '_' + itemId;
  await env.withSecurityRulesDisabled(async (context) => {
    const admin = context.firestore();
    await admin.doc('registered_pharmacists/' + pharmacistUid).set({
      uid: pharmacistUid, branchId, role: 'Pharmacist', isApproved: true, isSuspended: false,
    });
    await admin.doc('registered_pharmacists/' + cashierUid).set({
      uid: cashierUid, branchId, role: 'Cashier', isApproved: true, isSuspended: false,
    });
    await admin.doc('branches/' + branchId).set({ id: branchId, createdBy: 'owner-' + suffix, isActive: true });
    await admin.doc(inventoryPath).set({
      branchId, globalId: itemId, entityType: 'INVENTORY_ITEM', name: 'Test medicine', stockQuantity: 0,
    });
  });
  return { branchId, pharmacistUid, cashierUid, itemId, inventoryPath };
}

test('pharmacist can set PRESCRIPTION_REQUIRED classification', async () => {
  const { pharmacistUid, inventoryPath } = await seedClassificationCase('pharmacist');
  const db = env.authenticatedContext(pharmacistUid).firestore();
  await assertSucceeds(updateDoc(doc(db, inventoryPath), {
    prescriptionStatus: 'PRESCRIPTION_REQUIRED',
  }));
});

test('cashier can reset inventory classification to UNCLASSIFIED', async () => {
  const { cashierUid, inventoryPath } = await seedClassificationCase('cashier-reset');
  const db = env.authenticatedContext(cashierUid).firestore();
  await assertSucceeds(updateDoc(doc(db, inventoryPath), {
    prescriptionStatus: 'UNCLASSIFIED',
  }));
});

test('cashier cannot set NON_PRESCRIPTION classification', async () => {
  const { cashierUid, inventoryPath } = await seedClassificationCase('cashier-set');
  const db = env.authenticatedContext(cashierUid).firestore();
  await assertFails(updateDoc(doc(db, inventoryPath), {
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});

test('cashier cannot create inventory already classified as NON_PRESCRIPTION', async () => {
  const { branchId, cashierUid, itemId } = await seedClassificationCase('cashier-create');
  const db = env.authenticatedContext(cashierUid).firestore();
  await assertFails(setDoc(doc(db, 'branch_inventory/' + branchId + '_' + itemId + '-new'), {
    branchId, globalId: itemId + '-new', entityType: 'INVENTORY_ITEM',
    name: 'Second test medicine', stockQuantity: 0, prescriptionStatus: 'NON_PRESCRIPTION',
  }));
});
