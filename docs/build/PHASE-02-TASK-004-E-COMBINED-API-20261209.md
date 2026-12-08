# T004-E combined export and schedule regression (2026-12-09)

Verification branch only. HADER-GOV-DOT-001; Phase 02, V0.2.1/Schema 4.
Parents: the exact PR #10 export head d0cc667127ed20e7b485ae5dd2a81335b78859c8 and PR #9 scheduling head 783ca036da0fc39509badbfd75dc4dbe666304f2. Merge base is main 70d7ffc45e553ab8c875f7868eebee6566782a3a. Prior test-enabled integration 096ac9c8416337d3610210456dc997801758c819 and its history are unchanged; they cannot validate this newer tree.

The automatically merged app/test changes preserve the current PDF and redacted CSV exports and add the reviewed schedule-history, migration and rollback tests. This branch-only workflow uses Java 17, Gradle 8.9, API 26 and 35, read-only repository permissions, synthetic QA, and no release signing. In addition to the existing regression thresholds, require at least 79 JVM tests once and at least 57 Android executions with the four explicit PR #9 cases on each emulator. Preserve actual native PDF/CSV checks; raw CSV exports are not uploaded. There is no merge to main, phase acceptance, field-test claim, or application release.
