# CAREFLUX Shared Operational Backend

CAREFLUX has one operational truth shared by Android and Web. Android is the execution surface; Web is the management and investigation surface.

## Boundary

```text
Android ─┐
         ├── CAREFLUX authoritative API ──┬── Firestore
Web ─────┘                               └── PostgreSQL
```

Clients must not implement a second inventory engine, second sync engine, or privileged direct datastore access.

## Current implementation state

The existing backend service is still the trusted messaging service and its durable messaging persistence remains file-backed. The new `AuthoritativeWorkspaceBackend` contract is therefore an architectural boundary, not a claim that the operational Firestore/PostgreSQL implementation already exists.

The next implementation stages should:

1. define the shared operational DTOs from the existing Android domain objects;
2. introduce Firestore and PostgreSQL data-source adapters behind the backend boundary;
3. establish tenant and branch authorization before reads;
4. expose authenticated workspace endpoints consumed by Web;
5. preserve Android offline-first Room behavior and its existing sync/outbox invariants;
6. add integration tests for parity between Android and Web reads.

## Non-negotiables

- Backend is authoritative.
- Organization and branch isolation is enforced server-side.
- Firebase Auth may establish identity, but Firebase client persistence is not operational authority.
- Sync state is explicit; never infer it from network reachability.
- Mutating workflows require explicit action contracts, authorization, idempotency and auditability.
- Messaging approval and delivery controls remain separate from workspace read contracts.
