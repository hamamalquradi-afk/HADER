# Phase 02 / T004-E — Recoverable document picker result

Candidate based on draft [PR #10](https://github.com/hamamalquradi-afk/HADER/pull/10) at `babfd8e87fab603b090c8dfc01a04e24d2661497`. Phase 02 V0.2.1 remains **not accepted**. There are no production dependency, schema, permission, signing, version or server changes.

## Behavior

Bind each student/catalog picker request to the live navigation route and actor. Consume its in-memory scope once. A canceled selection remains silent. An authorized, current result reads the selected document and offers the same review as before. A restored, superseded, busy, or incomplete successful result cannot read the document and instead asks the user to reopen the picker. No picker state or file is persisted and nothing is written before explicit review and confirmation. Existing service-level validation and authorization remain required.

## Verification

- Host: 51 unfiltered JVM tests, zero failed or skipped (including four tests for picker scope and retry); debug Lint zero errors, four warnings. Debug APK 2,219,246 bytes, SHA-256 `e35a942f8ab68a77a0221f3ec5dc75352e386a75eb06240fcb6105b8c57ccdb7`.
- Actual stock Android 8 (API 26) **software emulator**, disposable install and synthetic CSV: the real DocumentsUI picker delivered the selected file. The review preserved `00042` and initially selected zero rows. Explicit selection and confirmation stored exactly one row; the roster retained `00042`. AndroidJUnitRunner 1/1, log SHA-256 `b7b4593412adf3cd266cb8f8dece0ddea2f5f76970908d919adc709c7a277f9c`.
- Separate API 26 lifecycle contract: recreated the Activity, injected a test-only stale result, and verified retry feedback, no preview, and zero students. AndroidJUnitRunner 1/1, log SHA-256 `e2e61fb8cde8c3c940b62c54f4c3bc6f938c4aec1f4dc7c0a5c6a64d68b7fc77`. The controlled callback was not a system picker result, and no production test hook was added.
- Actual picker plus pending Activity recreation: attempt did not meet the environment precondition of observing the original Activity destroyed before the system delivered its result. Retain as unresolved, not PASS. No official CI for this branch checkpoint, no API 35 result or stable-signed phone evidence, and no merge.

Integration boundary: dry Git merge-tree with exact draft #9 produced no textual conflicts; combined application tests were not run. Draft #7 still has the same pre-existing textual conflicts in Administration and EnrollmentCatalog as before this patch. No branches were merged or altered by this comparison.
