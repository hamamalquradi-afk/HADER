# T004-E full regression checkpoint — 2026-12-08
Owner V2.0 / HADER-GOV-DOT-001. Draft PR10, not phase acceptance. Parent cf92b75ad14dd9f882039dcef6c828654d90b3c5.

## Verified prior evidence (same production code)
Run 48111092653, job 147635998907 completed success 2026-12-08T16:55:48Z. Original log: 50 tests API35, 0 failures/errors/skips, Java17.0.21.1/Gradle8.9. Debug APK 2236218 bytes, SHA256 2d3be8a5b8261aac921a3a1e377cd6615efc4d20c894686bea4ae47e062090bd. Package com.hader.attendance code3 version0.2.1 SDK26/35. Report artifact 16189423731 not expired at review, digest sha256:7ab53e358d026d047f5f17d5ceeb2bd48f9791b484cfe559b940ee2b1b8c4592. Old run 47899922985 remains queued, no jobs at previous inspection, superseded in scope but not cancelled (no cancellation operation in connector). No old evidence deleted.

## New verification-only work
Add test built from actual generated Arabic workbook, verify blank, editable selection, duplicates, invalid IDs, stale actor/group, rollback through injected history constraint, explicit commit, source digest, student links, audit and repeated import. Existing API35 workflow reruns because new test added; not an unjustified identical-suite rerun. Raise required instrumentation floor to 51 and require new case. Add read-only same-repository PR10-only API26 workflow using already pinned actions/toolchain, full debug and instrumentation APK builds, all JVM tests (floor 67), lint zero errors, package/size/signature inspection, complete Android26 suite. Reports only, no signing secrets or stable APK publication. All new results pending until observed.

## Traceability CR-007/010 (conservative, source review; VERIFIED refers to cited prior exact scope, not future integrated acceptance)
| Requirement | State | Evidence / remaining |
|---|---|---|
| Source row and allowlisted fields for structured student CSV/XLSX | IMPLEMENTED_VERIFIED | API35 50/50, projection tests |
| Source page/cell/type and confidence across PDF/OCR | BLOCKED | T004-B/C extraction dependencies |
| Proposed mapping and resolution across kinds | PARTIAL | StudentReview, CatalogReview; no full generic mapping/confidence |
| Review filters, bulk inclusion/exclusion, edit/resolution | PARTIAL | selectValid, clearSelection, edit, toggle; review filters and generalized mapping missing |
| Preview counts and explicit final confirmation | IMPLEMENTED_VERIFIED | NativeUiAcceptanceTest structured flows |
| No retained raw roster/grades/signatures/paths | IMPLEMENTED_VERIFIED | projection and persistence tests, structured scope |
| Temporary source storage across PDF/images | BLOCKED | extraction dependencies |
| Minimal batch UUID, actor/group, target, digest, profile, counts, time, linked records | IMPLEMENTED_VERIFIED | structured ImportBatch and ImportItems, history persistence |
| Permission/current-state transaction recheck and stale rejection | IMPLEMENTED_VERIFIED | structured tests; new Arabic roundtrip pending |
| Atomic selected-row commit / rollback | IMPLEMENTED_VERIFIED | earlier rollback test; Arabic new test pending |
| Cancel without DB write | IMPLEMENTED_VERIFIED | structured preview cancel; native XLSX create-document cancel not fully reverified |
| Idempotence and explicit cross-group/week reuse | PARTIAL | scoped plan uniqueness + duplicate validation; full cross-target confirmation unverified |
| Immutable metadata audit for confirm/link/update/reject | PARTIAL | committed batch + create audits; full reject/link/update lifecycle not complete |
| CSV template | IMPLEMENTED_VERIFIED | previous structured tests |
| Arabic XLSX template and leading-zero parser | IMPLEMENTED_VERIFIED | API35 template authorization; host file evidence; full generated workbook DB roundtrip now pending |
| Printable PDF instructions/reference template | NOT_IMPLEMENTED | Android PdfDocument export independent of PDF extraction |
| Redacted summary via explicit destination | IMPLEMENTED_UNVERIFIED | earlier native API26 save; intermittent provider; API35 service tests not native save |
| Redacted errors export | NOT_IMPLEMENTED | needs review scope + allowlisted error schema |
| Verified unique IDs before Student/User promotion | IMPLEMENTED_VERIFIED | student review and transaction tests |
| Missing ID stays editable draft, no enrollment | IMPLEMENTED_VERIFIED | temporary review only; durable unresolved draft not implemented |
| Explicit duplicate resolution, equal name different ID, original spelling | PARTIAL | no auto merge, literal IDs; generalized resolution pending |
| Main/carried sections and authorized subject membership | BLOCKED | OCR/layout and authoritative membership workflow |
| Out-of-order/missing/duplicate/summary pages | BLOCKED | PDF/OCR extraction; structured projection excludes grade-only rows |
| Ignore grades/signatures and no grade-based active inference | IMPLEMENTED_VERIFIED | CSV/XLSX projection |
| Teacher identity disambiguation; subject term/assignment | PARTIAL | catalog review exists, full multi-assignment depends T004-D |
| Program/level/group/term owner-only imports | NOT_IMPLEMENTED | no generalized importer |
| Deputy nonprivileged proposals, explicit owner grants | NOT_IMPLEMENTED | existing manual enrollment preserved, no imported proposals |
| Unsupported generic lists preview-only | PARTIAL | supported catalog kinds restricted; unified generic preview missing |

## Native SAF / integration
Prior cold XLSX zero-byte result unresolved; CSV provider ANR is separate evidence. No production picker change. Need actual cold/warm DocumentsUI save/cancel, byte comparison and lifecycle/scope diagnostics, API26/35. PR7 is older standalone migration rehearsal based on 5a7b4e369c2bab17a07d473b4aad70112ab52181, while main already contains additive Schema4 foundation (build18). Do not merge rehearsal blindly. PR9 base current main; overlaps Administration, database, MainActivity, PhaseTwoAndroidTest with PR10. Need isolated integration and full migration, historical schedule and regression validation; no merge here.

## First new regression attempt and correction
Run 48134192263 / job 147718121822 failed compileDebugAndroidTestKotlin at new test line 100: nullable ImportItem.sourceRow cannot be sorted as Comparable. Artifact 16199514859 retained as failed-run evidence. Correct assertion with requireNotNull for every source row before sorting; no ignored rows or weakened check. Explicit pipefail on API26 report gate prevents tee from masking verifier failure. No production change. API26 instrumentation was skipped by the failed build; do not record as passed. Retest warranted by compiler diagnostic.
