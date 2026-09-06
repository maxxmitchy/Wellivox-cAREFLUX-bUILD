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
7. Concrete collection/table mappings are introduced only after the existing Android operational models and repository schema have been verified.

## Current implementation status

The backend now has:

- a provider-neutral operational persistence interface;
- server-only PostgreSQL configuration and JDBC driver support;
- a fail-closed unconfigured implementation;
- configuration completeness tests.

This phase does **not** claim that PostgreSQL or Firestore operational reads are already wired into the HTTP API. The next phase is schema parity against the existing Android operational repositories, followed by the first real workspace vertical.
