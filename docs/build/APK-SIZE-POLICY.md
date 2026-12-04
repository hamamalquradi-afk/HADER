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

## Engineering targets (estimates, not guarantees)
Final Release APK: 3–8 MB; installed app: 8–20 MB. Seek the smallest feasible footprint without compromising requirements. Debug and release sizes are not directly comparable.

## Baseline measurement
| Phase | Version | Variant | APK bytes | MB | Installed size | Evidence |
| --- | --- | --- | ---: | ---: | --- | --- |
| 01 | 0.1.0 | Debug | 814145 | 0.814145 | 836 KB app; 0.94 MB total (user report 2026-12-04) | Run 47360024562 / Artifact 15855381154 |
| 02 (intermediate) | 0.2.0 | Debug | 2049818 | 2.049818 | PENDING | Run 47364786622 / Artifact 15857355163; superseded candidate |
| 02 (acceptance candidate) | 0.2.0 | Debug | PENDING CI | PENDING | PENDING | HADER-P02-T001 hardening |

No earlier APK exists to compare. This is the initial size baseline, not a prediction for the final feature-complete release. No runtime code, dependencies or optimization settings changed in T002.
