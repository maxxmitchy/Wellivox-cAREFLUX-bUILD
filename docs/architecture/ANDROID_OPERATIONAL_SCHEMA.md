# Android operational schema baseline

The Android Room database is the first verified local representation of the CAREFLUX operational domain. The current database declares entities including organizations, users, user-branch access, customers, customer-branches, customer medications, clinical interventions, inventory items, inventory batches, inventory ledger entries, operations tasks, suppliers, purchase orders, purchase order lines, purchase receipts, notifications, sales, payments, sync outbox records, outbound messaging logs, and audit logs.

## Cross-device identity

The verified Android models use cross-device identifiers such as `globalId`, `branchId`, `originatingUserUid`, `clientTransactionId`, and `version` on relevant entities. Local Room integer primary keys are local persistence details and must not become the shared identity used by Web, Firestore, or PostgreSQL.

## Tenancy

Branch context is explicit on operational records introduced by the Android migrations. The shared backend must enforce organization/branch authorization server-side; it must never infer tenant access from a client-supplied branch alone.

## Sync

Android already models a durable `sync_outbox` with branch, entity, operation, payload, transaction identity, retry state, and originating-user lineage. The shared backend must preserve this lineage and idempotency model rather than introduce a second independent Web sync engine.

## Storage status

This document is a verified schema baseline, not a claim that the current backend already has Firestore or PostgreSQL operational adapters. The next implementation phase should map these verified entities and identity fields into the shared persistence layer, then expose read contracts incrementally.
