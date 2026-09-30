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

## Required Firestore branch identity

The inventory authority does not use `branchId` as a fake pharmacy identity.

Each `branches/{branchId}` document must eventually contain either:

- `pharmacyId`, or
- `organizationId`

The value must represent the pharmacy/organization that owns the branch.

Branches without an explicit pharmacy/organization identity are excluded from authoritative professional availability until they are migrated.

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
