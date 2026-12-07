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

### Exact API 35 source verification

- Verified source commit: `32a8409b1ad2a11246f037d7dea7c185b7750462`.
- Existing scoped workflow: [run 47867116811](https://github.com/hamamalquradi-afk/HADER/actions/runs/47867116811), completed **SUCCESS** against that exact commit.
- Toolchain: Java 17, Gradle 8.9, Android 15 emulator (API 35).
- Command: `gradle --no-daemon --console=plain :app:connectedDebugAndroidTest`.
- Result: **48/48 instrumentation tests passed**, 0 failures, 0 errors, 0 skipped. This includes the synthetic redaction and owner/group revalidation assertions in `StudentImportHistoryPersistenceAndroidTest`, plus selected-destination, cancellation and lost/stale-scope tests in `ImportSummaryExportAndroidTest`.
- Debug APK: `2,224,122` bytes; SHA-256 `d174d35a21cbb02a2c124b33b1b6309972a6a957dd3e31f61bc99015bd4c8264`.
- APK contract checks passed: application ID `com.hader.attendance`, version `0.2.1` / code 3, min SDK 26, target SDK 35, no INTERNET permission, and below the 8,000,000-byte ceiling.
- Synthetic QA artifact: `HADER-T004E-API35-debug-QA-reports`, artifact ID `16081608099`.

### Remaining verification limits

The scoped workflow runs connected Android instrumentation; it does not run `testDebugUnitTest` or Android Lint. The focused JVM test source is committed but the JVM suite and Lint remain unexecuted. No API 26 run, physical-device run, production signing, stable release, PR merge, or phase acceptance is claimed.

The first attempt, run `47866047288`, failed at Kotlin compilation because public Administration methods exposed internal `ImportScope`. The two methods were changed to `internal`; the exact corrected source commit above then passed the complete API 35 workflow. The canceled intermediate run `47865737402` is not acceptance evidence.
