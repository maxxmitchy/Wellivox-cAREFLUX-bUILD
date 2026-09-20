#!/usr/bin/env node

/**
 * CAREFLUX FIRESTORE WIPE
 *
 * Permanently deletes every document in every top-level Firestore
 * collection, including documents in nested subcollections.
 *
 * Does NOT delete Firebase Authentication users or Storage files.
 *
 * Credentials:
 *   GOOGLE_APPLICATION_CREDENTIALS=/absolute/path/service-account.json
 *
 * Run from the repository root:
 *   npm run firebase:wipe
 */

const admin = require("firebase-admin");
const readline = require("readline");

function ask(question) {
  const rl = readline.createInterface({
    input: process.stdin,
    output: process.stdout,
  });

  return new Promise((resolve) => {
    rl.question(question, (answer) => {
      rl.close();
      resolve(answer);
    });
  });
}

try {
  admin.initializeApp();
} catch (error) {
  console.error("Could not initialize Firebase Admin SDK.");
  console.error(error.message || error);
  process.exit(1);
}

const db = admin.firestore();

async function deleteCollection(collectionRef, batchSize = 400) {
  while (true) {
    const snapshot = await collectionRef.limit(batchSize).get();

    if (snapshot.empty) return 0;

    const batch = db.batch();

    for (const doc of snapshot.docs) {
      batch.delete(doc.ref);
    }

    await batch.commit();
    console.log(`  Deleted ${snapshot.size} document(s) from ${collectionRef.path}`);
  }
}

async function deleteDocumentTree(docRef) {
  const subcollections = await docRef.listCollections();

  for (const subcollection of subcollections) {
    const documents = await subcollection.get();

    for (const document of documents.docs) {
      await deleteDocumentTree(document.ref);
    }

    await deleteCollection(subcollection);
  }

  await docRef.delete();
}

async function wipeFirestore() {
  console.log("\n==============================================");
  console.log("        CAREFLUX FIRESTORE WIPE");
  console.log("==============================================\n");

  const projectId = admin.app().options.projectId || process.env.GCLOUD_PROJECT;
  console.log(`Firebase project: ${projectId || "unknown"}\n`);

  const collections = await db.listCollections();

  if (collections.length === 0) {
    console.log("Firestore is already empty.");
    return;
  }

  console.log("Top-level collections found:");
  for (const collection of collections) {
    console.log(`  - ${collection.id}`);
  }

  console.log("\nTHIS IS DESTRUCTIVE.");
  console.log("All Firestore documents will be permanently deleted.");
  console.log("Firebase Auth users and Storage files will NOT be deleted.");
  console.log("The Firebase project itself will NOT be deleted.\n");

  const confirmation = await ask(
    'Type exactly "WIPE CAREFLUX FIRESTORE" to continue: '
  );

  if (confirmation.trim() !== "WIPE CAREFLUX FIRESTORE") {
    console.log("\nCancelled. No data was deleted.");
    return;
  }

  console.log("\nStarting wipe...\n");

  for (const collection of collections) {
    console.log(`Processing: ${collection.id}`);

    const documents = await collection.get();

    for (const document of documents.docs) {
      await deleteDocumentTree(document.ref);
    }

    await deleteCollection(collection);
    console.log(`Finished: ${collection.id}\n`);
  }

  console.log("==============================================");
  console.log("        FIRESTORE WIPE COMPLETE");
  console.log("==============================================\n");
}

wipeFirestore().catch((error) => {
  console.error("\nFirestore wipe failed:");
  console.error(error);
  process.exitCode = 1;
});
