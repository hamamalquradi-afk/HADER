#!/usr/bin/env bash
set -euo pipefail
mkdir -p draft-qa
# Only the explicit synthetic performance marker, never the full device log.
adb logcat -d -s 'HADER_QA:I' '*:S' | grep -E 'synthetic500 preview_ms=[0-9]+ filters40_ms=[0-9]+ atomic_commit_ms=[0-9]+$' | tee draft-qa/synthetic500-performance.txt
test "$(wc -l < draft-qa/synthetic500-performance.txt)" -eq 1

adb logcat -d -s 'HADER_QA:I' '*:S' | grep -E 'candidate500 save_ms=[0-9]+ reopen_retrieve_ms=[0-9]+ search_ms=[0-9]+ promotion_ms=[0-9]+$' | tee draft-qa/candidate500-performance.txt
test "$(wc -l < draft-qa/candidate500-performance.txt)" -eq 1

adb logcat -d -s 'HADER_QA:I' '*:S' | grep -E 'subject500 preview_ms=[0-9]+ save_ms=[0-9]+ duplicate_ms=[0-9]+ reopen_ms=[0-9]+ link_ms=[0-9]+$' | tee draft-qa/subject500-performance.txt
test "$(wc -l < draft-qa/subject500-performance.txt)" -eq 1

adb logcat -d -s 'HADER_QA:I' '*:S' | grep -E 'subject_scope500 promotion_ms=[0-9]+ second_membership_ms=[0-9]+$' | tee draft-qa/subject-scope500-performance.txt
test "$(wc -l < draft-qa/subject-scope500-performance.txt)" -eq 1
