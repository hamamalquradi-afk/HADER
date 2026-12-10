import json
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

REQUIRED = {
    ("com.hader.attendance.SubjectCandidateAndroidTest","explicitSubjectMappingPreservesContextAndNamesWithoutIds"),
    ("com.hader.attendance.PhaseTwoAndroidTest","subjectOnlyPromotionScopeEligibilityAndLegacyWireFailClosed"),
    ("com.hader.attendance.PhaseTwoAndroidTest","subjectOnlyCannotBePromotedByWrongActorOrAcrossTerm"),
    ("com.hader.attendance.SchemaFourMigrationTest","migrateV4PreservesMembershipImportAndIdentity"),
    ("com.hader.attendance.PhaseTwoAndroidTest","subjectCandidatesExplicitSelectionAndCrossSourceIdentity"),
    ("com.hader.attendance.PhaseTwoAndroidTest","subjectCandidateRollbackAndMembershipPreservation"),
    ("com.hader.attendance.PhaseTwoAndroidTest","subjectCandidateScopePermissionsAndStaleTerm"),
    ("com.hader.attendance.SubjectCandidateAndroidTest","subjectContextPersistsAcrossReopenAndMeasures500Rows"),
    ("com.hader.attendance.PhaseTwoAndroidTest","mixedCandidatesAndStudentsCommitTogetherWithoutCreatingUnresolvedAccounts"),
    ("com.hader.attendance.PhaseTwoAndroidTest","candidatePromotionLinkRejectionAndStaleSnapshotAreAtomic"),
    ("com.hader.attendance.PhaseTwoAndroidTest","candidateActorGroupIsolationAndUnauthorizedWrites"),
    ("com.hader.attendance.PersistentCandidateAndroidTest","fiveHundredCandidatesPersistAcrossDatabaseReopenAndMeasureOperations"),
    ("com.hader.attendance.PhaseTwoAndroidTest","mappedCatalogCreatesOnlyAfterConfirmationAndKeepsScheduleDraft"),
    ("com.hader.attendance.PhaseTwoAndroidTest","mappedCatalogRechecksPermissionsAndRollsBackOnHistoryFailure"),
    ("com.hader.attendance.PhaseTwoAndroidTest","measuredMappedRoster500PreviewFilterAndAtomicCommit"),
    ("com.hader.attendance.StudentColumnMappingAndroidTest","explicitMappingRechecksScopeAndNameOnlyCannotCommit"),
    ("com.hader.attendance.RedactedImportErrorsAndroidTest",
     "authorizedStudentAndCatalogErrorsAreReadOnlyAndStaleScopesFail"),
    ("com.hader.attendance.NativeUiAcceptanceTest", "firstLaunchCreateGroupAndStudent"),
    ("com.hader.attendance.StudentPdfTemplateAndroidTest",
     "blankArabicPdfRendersA4AndContainsNoAccountData"),
    ("com.hader.attendance.StudentArabicTemplateRoundTripAndroidTest",
     "generatedArabicTemplateRequiresExplicitAtomicCommitAndPreservesHistory"),
    ("com.hader.attendance.StudentImportHistoryPersistenceAndroidTest",
     "confirmedRosterHistoryAndAuditSurviveTwoDiskReopens"),
    ("com.hader.attendance.StudentImportAtomicRollbackAndroidTest",
     "failureDuringHistoryLinkRollsBackAccountsStudentsAndAudit"),
}
COUNT_KEYS = ("tests", "failures", "errors", "skipped")


def verify(path):
    reports = sorted(Path(path).rglob("TEST-*.xml"))
    if not reports:
        raise ValueError("No Android instrumentation XML reports")
    counts = dict.fromkeys(COUNT_KEYS, 0)
    observed = set()
    for report in reports:
        suite = ET.parse(report).getroot()
        if suite.tag != "testsuite":
            raise ValueError("Unexpected XML root")
        cases = suite.findall("testcase")
        declared = {key: int(suite.attrib.get(key, "0")) for key in COUNT_KEYS}
        for key, num in declared.items():
            counts[key] += num
        if min(declared.values()) < 0 or declared["tests"] != len(cases):
            raise ValueError("Instrumentation XML count mismatch")
        for case in cases:
            identity = (case.get("classname"), case.get("name"))
            if not all(identity) or identity in observed:
                raise ValueError("Missing or duplicate instrumentation case identity")
            if any(case.find(node) is not None for node in ("failure", "error", "skipped")):
                raise ValueError(f"Unsuccessful instrumentation test: {identity}")
            observed.add(identity)
    if counts["tests"] < 69 or any(counts[key] for key in COUNT_KEYS[1:]):
        raise ValueError("Instrumentation floor or failure/skip gate not met")
    missing = REQUIRED - observed
    if missing:
        raise ValueError(f"Required draft cases absent: {sorted(missing)}")
    return {"xml_files": len(reports), **counts, "required_cases": sorted(REQUIRED)}


if __name__ == "__main__":
    print(json.dumps(verify(sys.argv[1]), indent=2))
