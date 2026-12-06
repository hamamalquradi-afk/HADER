#!/usr/bin/env python3
"""Host-only, read-only Schema 3 migration preflight prototype.

Run with no arguments to exercise synthetic fixtures in RAM. This is a QA
reference for T004-D, not production Room code, a migration, or a data tool.
Only finding codes and counts are emitted; never print source values.
"""
import collections
import datetime
import sqlite3
import unittest

CHECKS = {
    "DUPLICATE_LOGICAL_SLOT": """
        SELECT count(*) FROM (
            SELECT scheduleId, logicalId FROM Lectures
            GROUP BY scheduleId, logicalId HAVING count(*) > 1)""",
    "EMPTY_LOGICAL_SLOT": "SELECT count(*) FROM Lectures WHERE trim(logicalId) = ''",
    "INVALID_INTERVAL": """
        SELECT count(*) FROM Lectures
        WHERE startMinute < 0 OR endMinute > 1440 OR startMinute >= endMinute""",
    "SUBJECT_TEACHER_GROUP": """
        SELECT count(*) FROM Subjects s JOIN AcademicTerms t ON t.id=s.termId
        JOIN Teachers a ON a.id=s.teacherId WHERE t.groupId <> a.groupId""",
    "LECTURE_SCOPE": """
        SELECT count(*) FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId
        JOIN AcademicTerms t ON t.id=w.termId JOIN Subjects s ON s.id=l.subjectId
        JOIN Teachers a ON a.id=l.teacherId
        WHERE w.termId <> s.termId OR t.groupId <> a.groupId""",
    "DELEGATION_SCOPE": """
        SELECT count(*) FROM Delegations d JOIN Users u ON u.id=d.userId
        JOIN Subjects s ON s.id=d.subjectId JOIN AcademicTerms t ON t.id=s.termId
        WHERE u.groupId <> t.groupId""",
    "ATTENDANCE_SCOPE": """
        SELECT count(*) FROM AttendanceRecords r
        JOIN Students s ON s.id=r.studentId JOIN AttendanceSessions a ON a.id=r.sessionId
        JOIN Lectures l ON l.id=a.lectureId JOIN WeeklySchedules w ON w.id=l.scheduleId
        JOIN AcademicTerms t ON t.id=w.termId WHERE s.groupId <> t.groupId""",
}

def local_date(text):
    parsed = datetime.date.fromisoformat(text)
    if parsed.isoformat() != text:
        raise ValueError("noncanonical date")
    return parsed

def preflight(db):
    """Return only finding codes/counts. Query-only; transaction owned by caller."""
    findings = collections.Counter()
    if db.execute("PRAGMA user_version").fetchone()[0] != 3:
        return {"UNEXPECTED_SCHEMA_VERSION": 1}
    if any(row != ("ok",) for row in db.execute("PRAGMA integrity_check")):
        return {"INTEGRITY_CHECK_FAILED": 1}
    if db.execute("PRAGMA foreign_key_check").fetchone() is not None:
        findings["FOREIGN_KEY_VIOLATION"] = 1
    for name, sql in CHECKS.items():
        n = db.execute(sql).fetchone()[0]
        if n:
            findings[name] = n
    for (week,) in db.execute("SELECT weekStart FROM WeeklySchedules"):
        try:
            if local_date(week).weekday() != 5:
                raise ValueError("not Saturday")
        except (TypeError, ValueError):
            findings["INVALID_SATURDAY_WEEK"] += 1
    for day, week in db.execute(
        "SELECT l.date,w.weekStart FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId"
    ):
        try:
            if not 0 <= (local_date(day) - local_date(week)).days < 7:
                raise ValueError("out of week")
        except (TypeError, ValueError):
            findings["LECTURE_OUTSIDE_WEEK"] += 1
    return dict(sorted(findings.items()))

SCHEMA = """
PRAGMA user_version = 3;
PRAGMA foreign_keys = ON;
CREATE TABLE AcademicTerms (id TEXT PRIMARY KEY, groupId TEXT NOT NULL);
CREATE TABLE Teachers (id TEXT PRIMARY KEY, groupId TEXT NOT NULL);
CREATE TABLE Subjects (id TEXT PRIMARY KEY, termId TEXT NOT NULL REFERENCES AcademicTerms, teacherId TEXT NOT NULL REFERENCES Teachers);
CREATE TABLE WeeklySchedules (id TEXT PRIMARY KEY, termId TEXT NOT NULL REFERENCES AcademicTerms, weekStart TEXT NOT NULL);
CREATE TABLE Lectures (id TEXT PRIMARY KEY, scheduleId TEXT NOT NULL REFERENCES WeeklySchedules, subjectId TEXT NOT NULL REFERENCES Subjects, teacherId TEXT NOT NULL REFERENCES Teachers, date TEXT NOT NULL, startMinute INTEGER NOT NULL, endMinute INTEGER NOT NULL, logicalId TEXT NOT NULL);
CREATE TABLE Users (id TEXT PRIMARY KEY, groupId TEXT NOT NULL);
CREATE TABLE Delegations (userId TEXT NOT NULL REFERENCES Users, subjectId TEXT REFERENCES Subjects);
CREATE TABLE Students (id TEXT PRIMARY KEY, groupId TEXT NOT NULL, universityId TEXT NOT NULL);
CREATE TABLE AttendanceSessions (id TEXT PRIMARY KEY, lectureId TEXT NOT NULL REFERENCES Lectures);
CREATE TABLE AttendanceRecords (sessionId TEXT NOT NULL REFERENCES AttendanceSessions, studentId TEXT NOT NULL REFERENCES Students);
INSERT INTO AcademicTerms VALUES ('term-a','group-a'),('term-b','group-b');
INSERT INTO Teachers VALUES ('teacher-a','group-a'),('teacher-b','group-b');
INSERT INTO Subjects VALUES ('subject-a','term-a','teacher-a'),('subject-b','term-b','teacher-b');
INSERT INTO WeeklySchedules VALUES ('schedule1','term-a','2026-12-05'),('schedule2','term-a','2026-12-05');
INSERT INTO Lectures VALUES
 ('lecture1','schedule1','subject-a','teacher-a','2026-12-05',480,540,'logical-a'),
 ('lecture2','schedule2','subject-a','teacher-a','2026-12-06',520,580,'logical-a');
INSERT INTO Users VALUES ('owner-a','group-a'),('owner-b','group-b');
INSERT INTO Delegations VALUES ('owner-a','subject-a'),('owner-a',NULL);
INSERT INTO Students VALUES ('student-a','group-a','00007'),('student-b','group-b','00008');
INSERT INTO AttendanceSessions VALUES ('session-a','lecture1');
INSERT INTO AttendanceRecords VALUES ('session-a','student-a');
"""

class SyntheticPreflightTest(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript(SCHEMA)

    def check(self):
        self.db.execute("PRAGMA query_only=ON")
        before = self.db.total_changes
        findings = preflight(self.db)
        self.assertEqual(before, self.db.total_changes)
        return findings

    def test_valid_revisions_and_leading_zeros(self):
        self.assertEqual(self.check(), {})
        self.assertEqual(self.db.execute("SELECT universityId FROM Students ORDER BY id").fetchone()[0], "00007")

    def test_duplicate_in_one_schedule(self):
        self.db.execute("UPDATE Lectures SET scheduleId='schedule1' WHERE id='lecture2'")
        self.assertEqual(self.check(), {"DUPLICATE_LOGICAL_SLOT": 1})

    def test_cross_group_references_with_valid_foreign_keys(self):
        self.db.execute("UPDATE Subjects SET teacherId='teacher-b' WHERE id='subject-a'")
        self.db.execute("UPDATE Lectures SET teacherId='teacher-b' WHERE id='lecture1'")
        self.db.execute("UPDATE Delegations SET userId='owner-b'")
        self.db.execute("UPDATE AttendanceRecords SET studentId='student-b'")
        self.assertEqual(self.check(), {"ATTENDANCE_SCOPE": 1, "DELEGATION_SCOPE": 1, "LECTURE_SCOPE": 1, "SUBJECT_TEACHER_GROUP": 1})

    def test_malformed_dates_and_invalid_time(self):
        self.db.execute("UPDATE WeeklySchedules SET weekStart='2026-12-06' WHERE id='schedule1'")
        self.db.execute("UPDATE Lectures SET date='2026-02-30',endMinute=200 WHERE id='lecture1'")
        self.assertEqual(self.check(), {"INVALID_INTERVAL": 1, "INVALID_SATURDAY_WEEK": 1, "LECTURE_OUTSIDE_WEEK": 1})

    def test_existing_foreign_key_violation(self):
        # Synthetic corruption only, before running the read-only check.
        self.db.execute("PRAGMA foreign_keys=OFF")
        self.db.execute("INSERT INTO AttendanceRecords VALUES ('session-a','missing')")
        self.assertEqual(self.check(), {"FOREIGN_KEY_VIOLATION": 1})

    def test_wrong_schema_is_rejected_before_queries(self):
        self.db.execute("PRAGMA user_version=2")
        self.assertEqual(self.check(), {"UNEXPECTED_SCHEMA_VERSION": 1})

if __name__ == "__main__":
    unittest.main()
