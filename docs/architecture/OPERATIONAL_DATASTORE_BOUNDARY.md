# CAREFLUX operational datastore boundary

CAREFLUX has one operational domain shared by Android and Web.

```text
Android ─┐
         ├── CAREFLUX authoritative backend ──┬── Firestore
Web ─────┘                                    └── PostgreSQL
```

## Rules

1. Clients do not connect directly to PostgreSQL.
2. The backend owns datastore credentials and connection lifecycle.
3. Firestore and PostgreSQL are implementation details behind `OperationalPersistence`.
4. Workspace context and permissions are authoritative backend reads.
5. An unconfigured datastore must fail closed; it must not return demo, cached, or fabricated operational data.
6. The trusted messaging persistence store remains separate from operational persistence.
7. Concrete collection/table mappings are introduced only after the existing Android domain models and Firestore repository schema have been verified.

## Current implementation status

The repository now contains the provider-neutral persistence interface, server-side PostgreSQL driver/configuration, and a fail-closed implementation. It does **not** yet claim that PostgreSQL or Firestore operational reads are wired into the HTTP API.

That distinction is intentional: the next implementation step is schema parity against the existing Android operational repositories before exposing the first real workspace vertical.
