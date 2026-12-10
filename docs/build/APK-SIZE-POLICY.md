# HADER — Mandatory application size policy

Adopted by HADER-P01-T002 (2026-12-04). Applies to all remaining approved work in the four-phase project; does not authorize Phase 02.

- Native Android and Kotlin; use Native Views rather than heavy UI engines.
- Prefer Android platform capabilities; keep third-party libraries to the minimum required.
- Do not bundle unnecessary fonts, large images or other bulky resources. Prefer Vector Drawables where suitable.
- Use Android PdfDocument for future PDF export.
- Enable R8 code shrinking and resource shrinking for final Release, with required keep rules and regression tests.
- Measure actual APK size in bytes and MB at each phase and compare with previous phase (absolute and percentage delta); distinguish Debug/Release and compare like for like.
- Measure installed size on a real device, separating application size from user data/cache when available. Do not estimate a measured installed size.
- Review dependency additions and size impact; no unnecessary dependencies.
- Preserve approved functionality, security and stability. Do not remove essential features to hit a size target.
- Avoid premature optimizations that jeopardize the current debug build.

## Owner amendment — 2026-12-09 (effective immediately)
The owner explicitly removes the 8,000,000-byte APK acceptance ceiling and authorizes additional necessary, maintained dependencies when they improve delivery, quality or stability. No replacement numerical APK ceiling is imposed. Historical size targets and caps below describe past decisions only, not current gates. Continue byte/MB/MiB measurement, variant/signature distinction, dependency/ABI impact review, and installed-size reporting on real devices. Preserve nonempty APK, integrity, signing, functional, security, accuracy, offline, data, input-file and memory/resource limits. Size review remains a reporting and engineering-review requirement; size alone does not block acceptance. Debug and release sizes are not directly comparable.

## Baseline measurement
| Phase | Version | Variant | APK bytes | MB | Installed size | Evidence |
| --- | --- | --- | ---: | ---: | --- | --- |
| 01 | 0.1.0 | Debug | 814145 | 0.814145 | 836 KB app; 0.94 MB total (user report 2026-12-04) | Run 47360024562 / Artifact 15855381154 |
| 02 (intermediate) | 0.2.0 | Debug | 2049818 | 2.049818 | PENDING | Run 47364786622 / Artifact 15857355163; superseded candidate |
| 02 (acceptance candidate) | 0.2.0 | Debug | 2083210 | 2.083210 | PENDING device test | Run 47366668096 / Artifact 15857826113 |

Phase 02 acceptance candidate increased by 1269065 bytes (1.269065 MB, 155.877%) versus Phase 01. This is a Debug build comparison, not a prediction for the feature-complete Release. Room runtime is the only new direct production dependency; compiler and test dependencies are build/test-only. No large images/fonts, heavy UI engine or XLSX library. Installed size pending physical measurement; no R8/resource shrinking until final Release.

## T002 size review
Baseline APK 2083210 bytes; compressed DEX 2052718 bytes, resources 2385, other entries 19597; remaining bytes are container/signature overhead. No new runtime dependencies. T002 candidate size and delta PENDING until verified APK from retry run 47514451588. Do not substitute the ZIP size or earlier candidate measurement.

T002 verified TEST-ONLY APK: 2090330 bytes (2.090330 MB), run 47514451588 artifact 15930720600, +7120 bytes/+0.34178% vs T001; DEX compressed +7119 bytes, resources unchanged 2385 bytes. No added runtime dependencies. Installed size pending physical device test.

## T003 stable signing infrastructure
Reference T002 APK 2090330 bytes. No production runtime dependencies/resources or Kotlin application source changes; test harness is conditionally compiled into instrumentation APK only. Default delivery versionCode remains 2; internal baseline 1 for actual update QA only. New stable APK size/delta PENDING owner setup, signing, dual-API update QA and artifact upload; certificate/ZIP signing overhead may differ from ephemeral key. Do not claim unchanged size without measurement.

T003 verified STABLE-TEST APK: 2095700 bytes (2.095700 MB), +5370 bytes (+0.2569%) versus T002 2090330 bytes. Run 47547314544 / artifact 15944003399. No new runtime libraries; signing overhead/build variation; installed size pending device measurement.

## T004 Build #13 measurement
Verified TEST-ONLY APK 2,106,482 bytes (2.106482 MB), run 47576607891 artifact 15956424295, no size increase vs #12, no new production dependency. Isolated PDF probe #5 5,796,984 bytes (not integrated app), run 47577030331. Size cap 8MB unchanged. New source #14/#15 APK measurements pending. Installed size still pending phone test.

## T004 Build #14 measurement
Verified TEST-ONLY APK 2,117,234 bytes (2.117234 MB), run47579878514 artifact15958346594, +10,752 bytes/+0.5104% vs #13. No new runtime dependency. PDF #6 probe 5,796,984 bytes, not integrated. #15 actual size pending. Installed size pending.

## T004 Build #16 measurement
Verified TEST-ONLY APK 2,142,358 bytes (2.142358 MB), run47581631966 artifact15958818416, +25,124 bytes/+1.18664% vs #14. 91/91 tests, no new runtime dependency. Isolated PDF probe unchanged historical measurement 5,796,984 bytes, not integrated. 8MB cap unchanged. Installed size and stable historical upgrade remain pending.

## Schema4 Build #18
Actual TEST-ONLY APK 2,169,262 bytes, run47650644960, artifact15988562019. +26,904 bytes vs 2,142,358 reference, no runtime dependency added. Budget unchanged. #19/#20 final measurements pending.

## V0.2.1 signed field candidate — Build21
Actual signed APK 2,181,716 bytes, original artifact15990528741, SHA256 3cd773556b9d8543e0e2c04e986f1dd8f561e93925f80df8f652fe5a76c503dc. Within 8,000,000-byte cap. Original historical update API26/35 successful, physical QA pending. Later source builds22/23 failed, 24/25 pending; no measured new APK. No new engine dependency.

## T004 Build #25 — verified prior baseline
Run47658170188 (source cc9628b0a912db2bd0ceee68ab1af2bcad205102), TEST-ONLY APK actual 2,216,118 bytes per build log, artifact15991302717. Below 8,000,000 bytes by 5,783,882. Not the new schedule-history branch; its measured APK size is pending. No comparison of installed size or stable signing to TEST-ONLY; installed size still pending.

## SIMPLE FIRST verified V6 candidate — 2026-12-10
Run 48403326315, source 170f6c89b68955d080215897787016ac8f937ece: TEST-ONLY debug 2,422,338 bytes (2.422338 MB; 2.3101 MiB), SHA256 e4dd82e7a1f410e01b048a025d43e1d807d488c1d07d7f42f7faaa1ee5cb0a2e. +8,560 bytes versus prior verified 2,413,778-byte TEST-ONLY candidate (+0.3546%). Direct production dependency remains Room runtime 2.7.2; compiler and test dependencies not runtime. No PDF/OCR dependency or model in production. No numerical size cap. Signed candidate, actual APK component measurements and installed app/data/cache remain pending; do not equate the debug measurement to stable delivery.
