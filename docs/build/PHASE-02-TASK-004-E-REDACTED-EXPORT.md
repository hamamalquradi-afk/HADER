# T004-E — redacted committed-import summary export

Task: HADER-P02-T004-E-REDACTED-EXPORT-20261207  
Authorization: HADER-GOV-DOT-001 / Owner V2.0  
Package: com.hader.attendance | Version: 0.2.1 | Room schema: 4  
Implementation branch: continuation/t004-e-student-projection (existing draft PR #10)

## Scope

This checkpoint implements only the owner-authorized redacted committed-import summary CSV export from the existing import-history screen. It does not accept T004-E or Phase 02 and does not authorize Phase 03.

## Export contract

The native ACTION_CREATE_DOCUMENT picker is launched only after the owner explicitly taps the export action. The chosen document receives UTF-8 CSV with exactly these columns:

- type
- format
- day (local calendar date only; no precise timestamp)
- total_count
- selected_count
- saved_count
- rejected_count

Type and format are mapped to fixed allowlisted values; unknown values become `other`. Only batches whose status is `COMMITTED` are exported. The file never contains names, roster/candidate/student/teacher IDs, actor/group/batch IDs, term/schedule/target keys, source or plan digests, profile versions, paths, grades, signatures, raw errors, import items, or source documents.

## Authorization and lifecycle

- The screen and both Administration export methods enforce current owner identity.
- The picker request captures route plus actor/group scope in Activity memory only.
- A canceled result is ignored and writes nothing.
- Missing URI, missing scope after Activity recreation, changed route/actor, or a busy callback fails closed.
- The owner/group scope is checked on callback return and rechecked transactionally immediately before writing.
- No destination is opened before explicit picker selection. A null/inaccessible output stream fails without writing CSV bytes.
- No URI permission, export preview, URI, or scope is persisted in Bundle, database, or preferences.

## Preserved constraints

No Room entity, DAO, schema, migration, signing key, workflow, manifest permission, package ID, version, dependency, network permission, or database content change. Native Android SAF and existing APIs only. Existing 8,000,000-byte APK ceiling remains unchanged.

## Verification

Focused synthetic JVM tests and the existing Schema 4 persistence instrumentation test cover redaction, committed-only filtering, current destination selection, cancellation, lost/stale scope, owner/group revalidation, and exclusion of identifying values.

Build/JVM/Lint/API 26/API 35 execution for this new commit is pending until the existing PR #10 workflow reports against its exact new HEAD. No prior run is treated as evidence for this change.
