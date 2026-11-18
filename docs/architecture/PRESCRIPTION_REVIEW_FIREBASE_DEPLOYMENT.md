# Prescription review Firebase deployment and verification

## Runtime trust boundary

The Android app never writes prescription review records or accesses prescription files through the Firebase client SDK. It calls the Consumer API with a freshly refreshed Firebase ID token and the selected branch ID. The Consumer API uses Firebase Admin credentials for Firestore and short-lived V4 signed Cloud Storage URLs for upload/read.

Set these Consumer API environment variables in the deployed service:

- `FIREBASE_PROJECT_ID`: the Firebase project ID.
- `FIREBASE_STORAGE_BUCKET`: the exact private Cloud Storage bucket name for that project (do not guess between legacy `.appspot.com` and newer `.firebasestorage.app` bucket names).
- `PRESCRIPTION_CODE_PEPPER`: a randomly generated secret of at least 32 characters, stored in Secret Manager and injected into the API service. Generate it with `openssl rand -hex 32`. Never commit it or store it in Firestore. Eight-digit codes are HMAC-SHA256 hashed with this secret; plain SHA-256 is not sufficient for low-entropy codes.

The API's service account must have least-privilege Firestore access to the workflow collections and Storage object create/get/delete permissions for the `customer-prescriptions/` prefix. When running on Cloud Run with ADC, also grant the runtime service account permission to sign blobs (typically `roles/iam.serviceAccountTokenCreator` on that same service account) and ensure the IAM Service Account Credentials API is enabled; V4 signed URLs must be tested from the deployed runtime identity, not only from a developer key. Do not grant public bucket access or create public object ACLs. Signed upload URLs are create-only (generation-match zero); signed read URLs are pinned to the verified object generation and expire after five minutes.

## Deploying the rules

From the repository root, after confirming the selected Firebase project:

```bash
firebase deploy --only firestore:rules,firestore:indexes,storage --project <FIREBASE_PROJECT_ID>
```

The rules deny Firebase client access to prescription records and documents. The API's Admin SDK is not governed by Firebase client rules. Existing branch-scoped access to `branch_inventory` remains in place for the inventory `prescriptionStatus` classification field.

## Local rules-emulator regression

The isolated test harness lives in `tools/firebase-rules-tests` and does not alter the Android Gradle build:

```bash
npm --prefix tools/firebase-rules-tests install
firebase emulators:exec --only firestore,storage --project demo-careflux-prescription-rules "npm --prefix tools/firebase-rules-tests test"
```

It asserts that authenticated Firebase clients cannot read/write any prescription workflow collection or upload/read prescription objects, an authorised branch pharmacist can update the inventory classification, and a cashier cannot set prescription-required or non-prescription status (but may safely reset a legacy value to `UNCLASSIFIED`). The test uses a demo project ID and does not touch production data.

## Retention is a release gate

Short-lived upload intents and verification-code documents already carry Firestore `deleteAt` timestamps. Prescription review records, audit events and the uploaded source document are clinical/pharmacy records; they must not be deleted using an arbitrary default duration.

The ephemeral collections can use their fixed code-defined TTLs (24 hours for upload intents; seven days after verification-code expiry) once reviewed for the deployment project:

```bash
gcloud firestore fields ttls update deleteAt --collection-group=prescription_upload_intents --enable-ttl --project <FIREBASE_PROJECT_ID>
gcloud firestore fields ttls update deleteAt --collection-group=prescription_verification_codes --enable-ttl --project <FIREBASE_PROJECT_ID>
```

Do not enable TTL on review, customer-history or audit collections until the approved retention schedule has been implemented in their `deleteAt` values. Before production enablement, obtain the pharmacy's approved retention schedule and configure:

1. Firestore TTL for the approved `deleteAt` fields/collection groups where automatic deletion is appropriate.
2. A Cloud Storage lifecycle rule scoped only to `customer-prescriptions/` with the same approved retention duration, or an equivalent controlled deletion job.
3. A documented legal hold/exception process and an audit trail for authorised deletion.

Do not enable a bucket-wide lifecycle rule. Do not set a guessed retention period. Until the retention schedule and lifecycle policy are approved and deployed, production rollout remains blocked even though the review workflow code is present.
