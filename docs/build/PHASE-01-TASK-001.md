# HADER-P01-T001 — Cloud build recovery

Baseline: 41408804bb4c103d3a615c05a9e74ef91488dfe5, main.
Original workflow run: 47358620126 (FAIL). Job 145129767352.
Root cause: setup-android@v3 invoked cmdline-tools/16.0/bin/sdkmanager tools after licenses were accepted; obsolete tools package unavailable, exit 1. Compilation and tests were skipped.

## Changes
Use preinstalled SDK on ubuntu-24.04, verify environment, accept licenses and install only platform 35 and build-tools 35.0.0 if missing. Gradle 8.9 provisioned by gradle/actions/setup-gradle@v4 (no wrapper fabricated), Temurin Java 17. Keep Kotlin 2.0.21, AGP 8.7.3, compile/target 35, min 26, package com.hader.attendance, version 0.1.0/code 1.
Enable generated BuildConfig and JUnit 4.13.2; two real debug build contract tests. Validate XML counts, compile Kotlin, process manifest, assemble, lint, inspect APK badging, verify debug signature and calculate SHA-256 and size. Upload APK and QA reports. No attendance features or personal data added.

## Results
Recovery commit: this document's containing commit (see Git history).
Recovery workflow and test results: PENDING until actual run verified.
APK: HADER-V0.1.0-debug.apk, artifact HADER-V0.1.0-debug; existence, size and hash pending verification.
Device installation/launch: PENDING user test. Debug signing only; no production signing key. Pinned Gradle version and runner OS improve repeatability, but runner image, action tags and ephemeral debug keys do not guarantee byte-identical APKs.
