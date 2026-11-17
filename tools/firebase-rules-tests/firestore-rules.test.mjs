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
