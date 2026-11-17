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

test('branch staff can update inventory prescription classification without gaining prescription-record access', async () => {
  const branchId = 'branch-rules-test';
  await env.withSecurityRulesDisabled(async (context) => {
    const admin = context.firestore();
    await admin.doc('registered_pharmacists/pharmacist-1').set({ uid: 'pharmacist-1', branchId, role: 'Pharmacist', isApproved: true, isSuspended: false });
    await admin.doc('registered_pharmacists/cashier-1').set({ uid: 'cashier-1', branchId, role: 'Cashier', isApproved: true, isSuspended: false });
    await admin.doc('branches/' + branchId).set({ id: branchId, createdBy: 'owner-1', isActive: true });
    await admin.doc('branch_inventory/branch-rules-test_item-1').set({
      branchId, globalId: 'item-1', entityType: 'INVENTORY_ITEM', name: 'Test medicine', stockQuantity: 0,
    });
  });
  const db = env.authenticatedContext('pharmacist-1').firestore();
  await assertSucceeds(updateDoc(doc(db, 'branch_inventory/branch-rules-test_item-1'), {
    prescriptionStatus: 'PRESCRIPTION_REQUIRED',
  }));
  const cashierDb = env.authenticatedContext('cashier-1').firestore();
  // Non-pharmacists may preserve/reset an item to the conservative state so
  // legacy sync payloads remain safe, but cannot declare it prescription-free.
  await assertSucceeds(updateDoc(doc(cashierDb, 'branch_inventory/branch-rules-test_item-1'), {
    prescriptionStatus: 'UNCLASSIFIED',
  }));
  await assertFails(updateDoc(doc(cashierDb, 'branch_inventory/branch-rules-test_item-1'), {
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
  await assertFails(setDoc(doc(cashierDb, 'branch_inventory/branch-rules-test_item-2'), {
    branchId, globalId: 'item-2', entityType: 'INVENTORY_ITEM', name: 'Second test medicine', stockQuantity: 0,
    prescriptionStatus: 'NON_PRESCRIPTION',
  }));
  await assertFails(getDoc(doc(db, 'prescription_reviews/review-1')));
});
