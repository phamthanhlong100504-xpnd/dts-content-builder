# Card06 — Content Builder preset source, versions and publication

This is a candidate source contract. Owner Check, explicit V8 migration and actual HTTP acceptance are still required. Practice PRESET sessions and frontend/browser acceptance are subsequent stages; this patch does not enable them.

## Source and invariants

Portable source: `data/simulations/dts-simulation-120-video-v1/simulation-exam-sets.json`. Normalized LF SHA256 `3af2ee063103eaafd4020e80edda39bb3f1bcd934726712bb8b8b3ea5bc655d2`; source version `dts-simulation-presets-15-v1`. Fifteen ordered sets, ten unique source scenario IDs each, chapter quota2–1–2–1–2–2, union120, maximum50, passing35. The server loads and validates the frozen resource; a client cannot supply a replacement list, score, actor or scenario order.

Source IDs map through `simulation-scenarios.json` id→scenario_number, then the exact current PUBLISHED simulation bank resolves environment-specific scenario/video UUIDs. The full bank snapshot must equal the verified portable content/scoring/assets/bindings. Snapshot order is the source array order; no shuffle occurs. UUIDs for set and version are generated in this database, not shared UUID constants from a fixture.

Import always creates/reuses the complete15-set immutable edition atomically. It verifies all120 distinct video assets with existing Media metadata, private-object Range and SHA verification before inserting any new drafts. It does not upload/move/delete any object. Repeating an identical complete import returns the existing versions and audit, including archived entries; it never reactivates them. A changed current bank/bindings produces a new immutable version per stable set identity.

Each version snapshots source SHA, source set/code/title/display order, bankVersion/bank manifest/scoringVersion, policy10/50/35 and the ordered ten full bank scenarios. `manifestSha256` fingerprints this version content. PostgreSQL stores normalized items with position1–10, unique scenario and bank foreign keys. No existing theory/bank/guide table is altered by V8.

## Admin API

Native base `/api/v1/content-builder/simulation-presets`; anticipated existing Gateway base `/api/content-builder/v1/simulation-presets` is to be confirmed with actual runtime. Success is a raw DTO/list, not a Practice ApiResponse envelope. All successes send no-store.

| Method | Suffix | Permission | Result |
| --- | --- | --- | --- |
| GET | `/source` | ROLE_ADMIN + simulation-scenarios:read | Source metadata and15 source definitions |
| GET | empty | ROLE_ADMIN + simulation-scenarios:read | Up to500 versions, grouped by display order/latest creation |
| GET | `/versions/{versionId}` | ROLE_ADMIN + simulation-scenarios:read | Any retained draft/publication/archive version |
| POST | `/imports` | ROLE_ADMIN + simulation-scenarios:create |15 versions, DRAFT if new; exact body below |
| POST | `/versions/{versionId}/publish` | ROLE_ADMIN + simulation-scenarios:publish | Version PUBLISHED; verifies its10 videos first |
| POST | `/versions/{versionId}/archive` | ROLE_ADMIN + simulation-scenarios:publish | Published version ARCHIVED; repeated archive preserves audit |

Import body contains only `bankVersion` and `sourceSha256` read from verified source/current bank. Values are matched again by the server. Media verification forwards the Admin's existing access JWT to configured Media; `media:read` and existing private-media management access are needed. No Identity permission migration is added by this patch.

```json
{"bankVersion":"dts-simulation-120-card01-v1","sourceSha256":"3af2ee063103eaafd4020e80edda39bb3f1bcd934726712bb8b8b3ea5bc655d2"}
```

Publication replaces only the same set's previous current version, archiving it and preserving its snapshot/publication audit. This archive and new publication are one transaction. Multiple sets can be published independently; a partial publication lists only the successful eligible sets. Repeating an already PUBLISHED request returns the original row; it does not rewrite audit or make an older version current. ARCHIVED cannot be republished; create a new version through a new verified source/bank edition instead.

Reconcile GET after an uncertain write response; do not blindly issue a new import/publication. Ordinary signed learners are denied even with manually assigned simulation-scenarios action grants because management also requires ROLE_ADMIN. Subjects and permissions are checked in the service as well as controller.

## Service-only source for Practice

Native base `/api/v1/content-builder/internal/simulation-presets`:

- GET `/current` → `{bankVersion,bankManifestSha256,items:Version[]}` for current bank, only PUBLISHED and current presets, displayOrder ascending. It can contain0–15 items.
- GET `/{presetVersionId}` → that currently eligible published version. Archived/draft/noncurrent-bank entries are404. Admin's normal version route can still inspect them for history.

These routes require the existing dedicated `X-DTS-Simulation-Source-Token` verified by SimulationSourceAccess, or signed ROLE_ADMIN + simulation-scenarios:read. An ordinary learner access JWT in either Authorization or that service header does not expose these full scenario/scoring snapshots. Practice must project safe learner list/preparation and verify ownership/session state in its later implementation. Browser clients never construct service tokens or call this full source directly.

Version shape:

```
Version { presetSetId, presetVersionId, snapshot, manifestSha256,
          status, current, createdBy, createdAt,
          publishedBy, publishedAt, archivedBy, archivedAt }
snapshot { sourceVersion, sourceSha256, sourceSetId, code, title, displayOrder,
           bankVersion, bankManifestSha256, scoringVersion,
           totalScenarios:10, maxTotalScore:50, passingScore:35,
           scenarios: [10 ordered SimulationBankModel.Scenario] }
```

The version response is private admin/service content. Practice must retain its own session/result/review snapshot so an archived preset or a new current bank cannot rewrite historical attempts.

## Errors and migration

Errors use `{status,error,message,traceId}` with no-store. 400 invalid fields/UUID;401 invalid/missing user JWT on management;403 missing Admin/action or service source access;404 missing/not-eligible version;409 source/current-bank/state conflict or nonREADY resource;503 unavailable Media/database;500 sanitized unexpected failure. Existing authentication errors retain their shared response shape. Do not expose raw JDBC messages, signing keys, tokens or signed URLs.

V8 adds only `simulation_preset_sets`, `simulation_preset_versions`, `simulation_preset_items` and their three guards/indexes. DRAFT→PUBLISHED→ARCHIVED, snapshot/audit immutability, ten positions/quota and exact bank scenario snapshot are guarded in PostgreSQL as well as application. Tools inspect both baseline1+V6+V7 and fullV2–V7 history, validate old checksums and scope resolution to reviewedV6/V7/V8; only pendingV8 may execute. No baseline/repair/clean, older replay or application startup is performed by the migration tool.

The candidate expects331 existing tests plus86 new tests across five classes (total417/23 classes). Check runs on an external source copy with isolated PostgreSQL containers. A passing Check is required before Apply; read-only DbCheck is required before DbMigrate. Runtime import/publication and Practice PRESET integration remain separate and are not claimed from Check alone.
