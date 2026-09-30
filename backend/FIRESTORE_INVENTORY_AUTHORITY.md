# Firestore inventory authority

The professional workflow currently uses Cloud Firestore as the authoritative inventory source. PostgreSQL is intentionally not required.

## Runtime credentials

The backend uses the Firebase Admin Java SDK and Application Default Credentials (ADC).

For a non-Google-hosted development server, set:

```powershell
$env:GOOGLE_APPLICATION_CREDENTIALS="C:\path\to\careflux-firebase-admin.json"
```

Optionally set the Firebase project explicitly:

```powershell
$env:CAREFLUX_FIREBASE_PROJECT_ID="your-firebase-project-id"
```

Do not commit the service-account JSON file or place it in the Android application.

Google-hosted environments can use their attached service identity instead of a service-account file.

## Required Firestore pharmacy and branch identity

The inventory authority does not use `branchId` as a fake pharmacy identity.

Each `branches/{branchId}` document must contain an explicit `pharmacyId`.

The corresponding `pharmacies/{pharmacyId}` document is the pharmacy resource. A pharmacy may own multiple branches; the branch code remains only the branch identity.

`organizationId` remains a transitional compatibility field for any older integration that already has an authoritative organization identity, but new branch creation must use `pharmacyId`.

Branches without an explicit pharmacy identity are excluded from authoritative professional availability until they are migrated.

### Legacy migration

The repository includes an idempotent migration task:

```bash
GOOGLE_APPLICATION_CREDENTIALS=/home/user/.config/careflux/careflux-firebase-admin.json \
CAREFLUX_FIREBASE_PROJECT_ID=your-project-id \
./gradlew :backend:migrateFirestorePharmacyIdentity
```

The default is a dry run. Apply the migration only after reviewing the planned branch-to-pharmacy mappings:

```bash
CAREFLUX_PHARMACY_IDENTITY_MIGRATION=APPLY \
GOOGLE_APPLICATION_CREDENTIALS=/home/user/.config/careflux/careflux-firebase-admin.json \
CAREFLUX_FIREBASE_PROJECT_ID=your-project-id \
./gradlew :backend:migrateFirestorePharmacyIdentity
```

The migration creates the pharmacy document and branch binding together in an atomic Firestore batch.

## Inventory source

The provider reads:

- `branches`
- `branch_inventory`

Within `branch_inventory`:

- normal inventory documents are the product/inventory aggregate;
- batch documents have `entityType == "INVENTORY_BATCH"`;
- batches must have a stable `globalId`;
- batches are matched to their parent using `inventoryItemGlobalId` with the legacy numeric `inventoryItemId` as compatibility fallback.

Availability is calculated from ACTIVE, non-expired batches with positive stock and is capped by the parent inventory aggregate stock.

## Future PostgreSQL migration

The professional workflow depends only on `PharmacyAvailabilityProvider`.

The current implementation is:

`ProfessionalWorkflowService -> FirestorePharmacyAvailabilityProvider -> Firebase Admin -> Firestore`

A future PostgreSQL implementation can replace the provider without changing the professional workflow contract.
