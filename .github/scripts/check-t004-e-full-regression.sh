#!/usr/bin/env bash
set -euo pipefail
mkdir -p draft-qa
bash .github/scripts/gradle-retry-429.sh --no-daemon --console=plain :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
python3 - <<'PY' | tee draft-qa/jvm-lint-summary.json
import json
from pathlib import Path
from xml.etree import ElementTree as ET
reports=sorted(Path("app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
assert reports, "No JVM XML"
counts=dict.fromkeys(("tests","failures","errors","skipped"),0)
seen=set()
for path in reports:
    suite=ET.parse(path).getroot()
    assert suite.tag=="testsuite"
    cases=suite.findall("testcase")
    assert int(suite.attrib["tests"])==len(cases)
    for key in counts:
        counts[key]+=int(suite.get(key,"0"))
    for case in cases:
        identity=(case.get("classname"),case.get("name"))
        assert all(identity) and identity not in seen
        seen.add(identity)
        assert not any(case.find(n) is not None for n in ("failure","error","skipped"))
assert counts["tests"]>=122 and not any(counts[k] for k in ("failures","errors","skipped"))
assert ("com.hader.attendance.StudentXlsxTemplateTest","anExplicitTextRowKeepsTheLeadingZerosWithRealImporter") in seen
assert ("com.hader.attendance.RedactedImportErrorsTest","formulaPrefixesAndArbitraryCsvPayloadCannotCrossAllowlist") in seen
assert ("com.hader.attendance.RedactedImportErrorsTest","verifiedWriterRejectsShortOrChangedOutputAndNeverOpensOnDeniedPreparation") in seen
assert ("com.hader.attendance.ImportReviewDisplayTest","fiveHundredSyntheticRowsRemainStableAcrossFilters") in seen
assert ("com.hader.attendance.ImportReviewDisplayTest","visibleBulkNeverChangesHiddenSelectionsOrSelectsHiddenDuplicate") in seen
assert ("com.hader.attendance.StudentColumnMappingTest","mappedXlsxUsesActualSelectedColumnsAndPreservesTextId") in seen
assert ("com.hader.attendance.CatalogColumnMappingTest","mappedXlsxSkipsUnselectedNumericGradeAndPreservesSourceRow") in seen
assert ("com.hader.attendance.CatalogColumnMappingTest","timetableArabicDatesAndTimesNormalizeWithoutChangingRoomAndNames") in seen
assert ("com.hader.attendance.CandidateRulesTest","verifiedIdentityIsNotInferredAndSearchPreservesOriginalDigits") in seen
assert ("com.hader.attendance.SubjectCandidateRulesTest","explicitDraftSelectionKeepsOriginalRowsAndIds") in seen
assert ("com.hader.attendance.StudentEligibilityTest","subjectOnlyRequiresCurrentExplicitMembershipEvenForAllGroup") in seen
assert ("com.hader.attendance.ImportSourceGuardTest","contentAndMetadataMustAgree") in seen
assert ("com.hader.attendance.ImportSourceGuardTest","binaryAndUnsupportedSourcesNeverReachStructuredParser") in seen
assert ("com.hader.attendance.ImportSourceGuardTest","sniffingPreservesEveryByteAndLeadingZeroes") in seen
assert ("com.hader.attendance.ImportSourceGuardTest","zeroProgressStreamIsRejected") in seen
assert ("com.hader.attendance.AttendanceRulesTest","thirtyMinuteBoundaryAndRollback") in seen
# Count alone cannot demonstrate that unrelated test growth retained these release checks.
required_v3 = {
    ("com.hader.attendance.StudentPdfSaveTest", "ownershipPayloadIsNeverCreatedWhenDestinationCannotOpen"),
    ("com.hader.attendance.StudentPdfSaveTest", "committedOwnershipDocumentRejectsProviderThatSilentlyKeepsOnlyPrefix"),
    ("com.hader.attendance.QrExchangeTest", "realQrRoundTripKeepsExactCaseAndPunctuationAtMaximumLength"),
    ("com.hader.attendance.QrExchangeTest", "realQrDecoderRejectsTruncatedAndBlankFrames"),
    ("com.hader.attendance.ArabicRosterOrderTest", "mixedArabicRosterMatchesPreviousComparator"),
    ("com.hader.attendance.ArabicRosterOrderTest", "equivalentNamesUseIdentifierAndPreserveStableTies"),
    ("com.hader.attendance.ArabicRosterOrderTest", "sourceFieldsAreComputedOncePerRow"),
    ("com.hader.attendance.ArabicRosterOrderTest", "searchKeepsArabicNormalizationAndIdentifierBehavior"),
    ("com.hader.attendance.BleCallbackGateTest", "staleCallbackDoesNotEnqueueOrRequest"),
    ("com.hader.attendance.BleCallbackGateTest", "queuedCallbackChecksSessionAgain"),
    ("com.hader.attendance.BleCallbackGateTest", "dropsOnlyRejectionRacingWithClose"),
    ("com.hader.attendance.BleCallbackGateTest", "rejectedAndUnavailableGattRequestsFailOnce"),
    ("com.hader.attendance.BleCallbackGateTest", "failureFromClosedSessionDoesNotReport"),
    ("com.hader.attendance.OwnershipCancellationTest", "exactRetryIsDurableAndDoesNotAffectDifferentOffers"),
    ("com.hader.attendance.OwnershipCancellationTest", "recipientPersistsExactNoticeBeforeReturningAndFailsClosedOnDamage"),
    ("com.hader.attendance.OwnershipCancellationTest", "wrongAuthorityAndMalformedWireAreRejected"),
    ("com.hader.attendance.OwnershipCancellationTest", "restoredPreparationCannotCommitAndFrozenGroupCannotIssueCancellation"),
    ("com.hader.attendance.OwnershipFinalizationFileTest", "preservesExactBytesAcrossReadsAndRepeatedExport"),
    ("com.hader.attendance.OwnershipFinalizationFileTest", "rejectsAlternateFramingNonAsciiAndOversize"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "freezeSurvivesRetryAndDoesNotAffectAnotherGroup"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "freezeBindsTransferRevisionAndExactDataState"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "corruptedMarkerDeniesAuthorityAndCannotBeOverwritten"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "postRenameSyncFailureDeniesAuthorityAndSupportsRetry"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "frozenGroupCannotChangeDatabaseSelector"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "invalidSignerOrScopeCannotWriteFreeze"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "preparedActivationResumesOnlyAfterItsExactFreeze"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "freezeForDifferentActivationCannotReleaseStagedToken"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "wrongReceiptOrSuccessorCannotReplaceStagedRecord"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "invalidTokenOrSyncDoesNotExportOrEraseFreeze"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "discardIsDurableAndStaleScopeCannotFreezeReplacement"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "discoverPreparationReturnsOnlyScopedSignedUnfrozenState"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "discardCannotEraseRecoveryAfterFreezeEvenIfMarkerIsCorrupt"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "interruptedDiscardCanRetryAndDoesNotFreeze"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "committedAttestationRecoversExactPairOnlyAfterDurableFreeze"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "startupRecognizesOnlyTheAuthenticatedCommittedSender"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "scopedSenderReadbackOnlyReleasesExactCommittedBytes"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "commitRejectsExpiryWhileStagingAndLeavesOwnerUnfrozen"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "committedMarkerCannotSwapProofEvenForSameActivation"),
    ("com.hader.attendance.OwnershipFreezeStoreTest", "failedSyncNeverReportsCommitButCanResumeExactBytesAfterRetry"),
    ("com.hader.attendance.OwnershipPeerTrustTest", "actualEcSignaturesRoundTripAfterOfferExpires"),
    ("com.hader.attendance.OwnershipPeerTrustTest", "thirdPartyCannotSubstituteAKeyOrSignForTheSuccessor"),
    ("com.hader.attendance.OwnershipPeerTrustTest", "noticeRequiresExactPinnedOldKeyLocalGroupAndCommittedTransfer"),
    ("com.hader.attendance.OwnershipPeerTrustTest", "noTrustNoticeFromAnOfferThatExpiredBeforeCommitOrNamesTheOldKey"),
    ("com.hader.attendance.OwnershipPeerTrustTest", "documentRejectsTrailingGarbageTruncationAndOversize"),
    ("com.hader.attendance.OwnershipRecipientSelectionTest", "retriesAfterSelectorWriteWithoutMaterializingOrSelectingAgain"),
    ("com.hader.attendance.OwnershipRecipientSelectionTest", "changedPriorAfterPreparationPreventsSelectorWrite"),
    ("com.hader.attendance.OwnershipSnapshotWireTest", "selectedFileReaderRejectsEmptyAndNonProgressingProviders"),
    ("com.hader.attendance.OwnershipSnapshotWireTest", "selectedFileReaderCapsAnUnboundedProvider"),
    ("com.hader.attendance.OwnershipSnapshotWireTest", "usesRecipientKeyAndRoundTripsBinaryData"),
    ("com.hader.attendance.OwnershipSnapshotWireTest", "rejectsTamperingWrongOwnerAndAnotherReceipt"),
    ("com.hader.attendance.OwnershipSnapshotWireTest", "refusesLegacyAndOversizedSnapshots"),
}
missing = required_v3 - seen
assert not missing, f"Missing V3.0 JVM regression cases: {sorted(missing)}"
lint=ET.parse("app/build/reports/lint-results-debug.xml").getroot()
assert lint.tag=="issues"
issues=lint.findall("issue")
errors=sum(i.get("severity") in ("Error","Fatal") for i in issues)
warnings=sum(i.get("severity")=="Warning" for i in issues)
assert not errors
print(json.dumps({"jvm":counts,"required_v3_jvm_cases":len(required_v3),"lint":{"errors":errors,"warnings":warnings}},indent=2))
PY
python3 - <<'PY'
import json
from pathlib import Path
p=Path("app/schemas/com.hader.attendance.HaderDatabase/5.json")
schema=json.loads(p.read_text())["database"]
assert schema["version"]==5 and schema["identityHash"]!="3236579fca64baf43efd8d6c6ab30eb5"
students=next(x for x in schema["entities"] if x["tableName"]=="Students")
assert any(x["columnName"]=="enrollmentScope" and x["affinity"]=="TEXT" and x["notNull"] for x in students["fields"])
assert "DEFAULT 'GROUP_REGULAR'" in students["createSql"]
print("Generated Room Schema 5 verified:",schema["identityHash"])
PY
apk=app/build/outputs/apk/debug/app-debug.apk
testapk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
test -s "$apk"
test -s "$testapk"

tools="$ANDROID_HOME/build-tools/35.0.0"
"$tools/aapt" dump badging "$apk" > draft-qa/apk-badging.txt
grep -F "package: name='com.hader.attendance' versionCode='4' versionName='1.0.0'" draft-qa/apk-badging.txt
grep -Fx "sdkVersion:'26'" draft-qa/apk-badging.txt
grep -Fx "targetSdkVersion:'35'" draft-qa/apk-badging.txt
if grep -Fq 'android.permission.INTERNET' draft-qa/apk-badging.txt; then exit 1; fi
"$tools/apksigner" verify --verbose "$apk" > draft-qa/debug-signature.txt
sha256sum "$apk" "$testapk" | tee draft-qa/apk-sha256.txt
stat -c '%s %n' "$apk" "$testapk" | tee draft-qa/apk-size.txt
