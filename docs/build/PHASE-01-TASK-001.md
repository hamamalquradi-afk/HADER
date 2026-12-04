# HADER-P01-T001 — Cloud build recovery
Updated by HADER-P01-T002 on 2026-12-04.

## References and root cause
- Baseline: 41408804bb4c103d3a615c05a9e74ef91488dfe5 (main).
- Original run: [47358620126](https://github.com/hamamalquradi-afk/HADER/actions/runs/47358620126), FAIL; job 145129767352.
- Root cause: setup-android@v3 invoked cmdline-tools/16.0/bin/sdkmanager tools after licenses were accepted. Obsolete tools package unavailable; exit 1. Compilation and tests were skipped.
- Recovery commit: 8c2dc6d18988b701e964df01dea3a8486f934166.
- Recovery run: [47360024562](https://github.com/hamamalquradi-afk/HADER/actions/runs/47360024562), completed SUCCESS; job 145134751651, built from recovery commit above.

## Changes and build configuration
Use preinstalled SDK on ubuntu-24.04; verify environment, accept licenses and install only platform 35 and build-tools 35.0.0 if missing. ANDROID_HOME and ANDROID_SDK_ROOT both /usr/local/lib/android/sdk. sdkmanager from cmdline-tools/latest/bin. Gradle 8.9 provisioned by gradle/actions/setup-gradle@v4 (no wrapper fabricated), Temurin Java 17. Kotlin 2.0.21, AGP 8.7.3, compile/target 35, min 26, package com.hader.attendance, version 0.1.0/code 1.
Enabled generated BuildConfig and JUnit 4.13.2; two real debug build contract tests. Validate XML counts, compile Kotlin, process manifest, assemble, lint, inspect APK badging, verify debug signature and calculate SHA-256 and size. Upload APK and QA reports. No attendance features or personal data added.

## Actual CI results
PASS: environment, Java, Gradle, SDK setup/validation and licenses, Kotlin compilation, Manifest validation, assembleDebug, testDebugUnitTest, XML result validation, lintDebug, APK metadata, APK signature, APK artifact upload, QA artifact upload, overall workflow.
JUnit XML from downloaded QA archive: 2 tests, 2 passed, 0 failures, 0 errors, 0 skipped; applicationIdentityMatchesBaseline and debugBuildUsesDebugConfiguration both passed.
Lint report: 0 errors, 3 warnings (OldTargetApi, DataExtractionRules, MissingApplicationIcon). Retain required target SDK; explicitly address backup policy and app icon in appropriate approved work. No lint suppression.
QA artifact: [15855635966](https://github.com/hamamalquradi-afk/HADER/actions/runs/47360024562/artifacts/15855635966).

## APK verification and delivery
- Artifact: HADER-V0.1.0-debug, [15855381154](https://github.com/hamamalquradi-afk/HADER/actions/runs/47360024562/artifacts/15855381154), expiration 2027-03-04 15:00:37 UTC.
- APK: HADER-V0.1.0-debug.apk, 814145 bytes (0.814145 MB, approximately 0.7764 MiB). First measured size baseline; see device acceptance below.
- APK SHA-256: bf30311e97bf7486b6d075b25c6b685d16d2334be6c311565b7c5829dd76b9d7.
- Artifact ZIP: 808468 bytes, SHA-256 9e575d52b60972c2ef16efd2405c303c0997950885b1fe19a414e37a8919ff1b (distinct from APK hash).
- Both downloaded ZIPs passed CRC checks and matched GitHub artifact digests; extracted APK passed ZIP CRC checks, contains AndroidManifest.xml and classes.dex, size and recomputed SHA-256 match CI.
- aapt: application ID com.hader.attendance; versionName 0.1.0; versionCode 1; minSdk 26; targetSdk 35; compileSdk 35; MainActivity launchable; debuggable. Badging label is empty despite Arabic label in source manifest; verify actual launcher label on device.
- apksigner CI result: Verifies, v2 true, one signer, RSA 2048, C=US, O=Android, CN=Android Debug. Certificate SHA-256 aad1d6478cbca78826747cd2f20e5e751011aad8513da5a85e64aef9b6a1c957. This is not a production signing key.

## Status and limits
PHASE_01_PASS. Device acceptance confirmed by user report; see below. This is only an Android scaffold, not a functional attendance system. Phase 02 authorized by HADER-P02-T001. Four phases total.
Pinned Gradle and runner OS improve repeatability but runner image updates, action tags and ephemeral debug keys do not guarantee byte-identical APKs; new debug keys may require uninstall before installing another debug build. No production signing keys or real student records committed.
T002 is a documentation-only update; use [skip ci] on this push to avoid rerunning the verified build. The APK is from the recovery commit, not the documentation commit. Size policy: [APK-SIZE-POLICY.md](APK-SIZE-POLICY.md).

## Device acceptance (user report, 2026-12-04)
Download, installation, launcher name, launch, correct version, offline launch and reopening all PASS. APK 814145 bytes; app 836 KB; data 40.96 KB; cache 61.44 KB; total 0.94 MB. User reports screenshots reviewed. No CI rerun needed. PHASE_01_PASS.
