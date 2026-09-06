# Operational datastore status

The shared backend boundary is now prepared for the real operational datastore layer.

Implemented:
- Provider-neutral `OperationalPersistence` contract.
- Server-only PostgreSQL JDBC dependency.
- Explicit Firestore/PostgreSQL environment configuration.
- Fail-closed behavior when operational persistence is not configured.
- Tests for configuration completeness and PostgreSQL driver availability.

Not yet implemented:
- Firestore server credentials/client wiring.
- PostgreSQL schema/migrations.
- Android domain-to-database mappings.
- Operational workspace HTTP endpoints.

Those items require verified parity with the Android operational repository and Firestore schema; they must not be invented from the Web contracts alone.
