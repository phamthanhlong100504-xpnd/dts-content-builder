# Scoped Content Builder V8 migration

Run only through the reviewed kit `Run-DtsPresetContent.ps1` after a passing full417-test candidate and source Apply/Verify. The runner verifies identical current source and compiled candidate, all23 actual Gradle XML classes (no failures/errors/skips), pinnedV6/V7/V8 migration SHA and the exact database/container/port before Java runs.

DbCheck uses an explicitly read-only connection, validates history/checksums and hashes every existing non-preset public table's rows/schema. DbMigrate additionally requires its matching successful DbCheck receipt. Only pendingV8 is eligible. A dedicated advisory lock serializes tool inspections and preset writes; Flyway handles its normal history lock as well.

Accepted prehistory is baseline1+V6+V7 or fullV2–V7; optionallyV8 already applied for idempotent check/retry. Missing/failed/altered history, unknown migrations, untracked partial preset schema or wrong database stop without repair. Existing theory/bank/guide rows, table definitions and old full history rows must remain unchanged.

Credentials are read from the uniquely identified existing local PostgreSQL container at5435, database `content-builder`, passed in a private child environment and removed afterwards. Do not paste passwords, environment dumps or application configuration into chat. Logs expose only tool-owned guard messages and result JSON. No Spring application/ORM starts, no source/Git/service modifications, no baseline/repair/clean.

This tool does not import or publish presets and does not accept UI/Practice. Those steps follow a successful guarded migration.
