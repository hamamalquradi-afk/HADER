"""Require the draft regression gates and the four PR #9 scheduling cases."""
import json
import runpy
import sys
from pathlib import Path

base = runpy.run_path(str(Path(__file__).with_name("verify-t004-e-draft-results.py")))
base["REQUIRED"].update({
    ("com.hader.attendance.PhaseTwoAndroidTest", "bothCopyPathsRejectAdvancedSourceWithoutPartialDraft"),
    ("com.hader.attendance.PhaseTwoAndroidTest", "approvalRollbackWhenSecondAssignmentIsInvalid"),
    ("com.hader.attendance.PhaseTwoAndroidTest", "approvalFreezesSubjectLabelsAndTimeAcrossRevisions"),
    ("com.hader.attendance.ScheduleApprovalPersistenceAndroidTest",
     "approvedLabelsAndFirstApprovalSurviveTwoDatabaseReopens"),
})
if __name__ == "__main__":
    summary = base["verify"](sys.argv[1])
    if summary["tests"] < 57:
        raise ValueError("Combined PR #9/#10 regression requires at least 57 Android cases")
    print(json.dumps(summary, indent=2))
