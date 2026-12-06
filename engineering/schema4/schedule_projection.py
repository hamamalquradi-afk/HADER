#!/usr/bin/env python3
"""Executable draft of the normalized Schema 4 legacy scheduling backfill.

Host and synthetic fixtures only. This exercises a subset of Schema 4, not
a registered Room Migration. No application database is opened.
"""
import hashlib
import json
import unicodedata
import unittest

from staging_rehearsal import COPY_ORDER, capture, seed
from synthetic_preflight import preflight
from verify_room_v3 import exported_v3


# Each statement is executed separately so the outer transaction covers DDL
# and DML. sqlite3.executescript would implicitly commit an open transaction.
DDL = (
    """CREATE TABLE Subjects (
        id TEXT NOT NULL PRIMARY KEY, termId TEXT NOT NULL, name TEXT NOT NULL,
        active INTEGER NOT NULL, membershipMode TEXT NOT NULL,
        FOREIGN KEY(termId) REFERENCES AcademicTerms(id))""",
    "CREATE INDEX index_Subjects_termId ON Subjects(termId)",
    "CREATE UNIQUE INDEX index_Subjects_termId_name ON Subjects(termId, name)",
    """CREATE TABLE Lectures (
        id TEXT NOT NULL PRIMARY KEY, scheduleId TEXT NOT NULL, subjectId TEXT,
        date TEXT NOT NULL, startMinute INTEGER NOT NULL, endMinute INTEGER NOT NULL,
        status TEXT NOT NULL, logicalId TEXT NOT NULL, eventType TEXT NOT NULL,
        title TEXT, subjectLabelSnapshot TEXT,
        FOREIGN KEY(scheduleId) REFERENCES WeeklySchedules(id),
        FOREIGN KEY(subjectId) REFERENCES Subjects(id))""",
    "CREATE INDEX index_Lectures_scheduleId_date_startMinute ON Lectures(scheduleId, date, startMinute)",
    "CREATE INDEX index_Lectures_subjectId ON Lectures(subjectId)",
    "CREATE UNIQUE INDEX index_Lectures_scheduleId_logicalId ON Lectures(scheduleId, logicalId)",
    """CREATE TABLE SubjectTeachers (
        subjectId TEXT NOT NULL, teacherId TEXT NOT NULL, validFrom INTEGER NOT NULL,
        validUntil INTEGER, origin TEXT NOT NULL,
        PRIMARY KEY(subjectId, teacherId, validFrom),
        FOREIGN KEY(subjectId) REFERENCES Subjects(id), FOREIGN KEY(teacherId) REFERENCES Teachers(id))""",
    "CREATE INDEX index_SubjectTeachers_teacherId_validUntil ON SubjectTeachers(teacherId, validUntil)",
    "CREATE INDEX index_SubjectTeachers_subjectId_validUntil ON SubjectTeachers(subjectId, validUntil)",
    """CREATE TABLE Rooms (
        id TEXT NOT NULL PRIMARY KEY, groupId TEXT NOT NULL, label TEXT NOT NULL,
        labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL,
        FOREIGN KEY(groupId) REFERENCES StudyGroups(id))""",
    "CREATE INDEX index_Rooms_groupId ON Rooms(groupId)",
    "CREATE UNIQUE INDEX index_Rooms_groupId_labelKey ON Rooms(groupId, labelKey)",
    # Needed so assignments have the intended FK. Membership rows are deliberately
    # outside this subset; no historical subgroup or audience is inferred.
    """CREATE TABLE Subgroups (
        id TEXT NOT NULL PRIMARY KEY, termId TEXT NOT NULL, label TEXT NOT NULL,
        labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL,
        FOREIGN KEY(termId) REFERENCES AcademicTerms(id))""",
    "CREATE INDEX index_Subgroups_termId ON Subgroups(termId)",
    "CREATE UNIQUE INDEX index_Subgroups_termId_labelKey ON Subgroups(termId, labelKey)",
    """CREATE TABLE LectureAssignments (
        id TEXT NOT NULL PRIMARY KEY, lectureId TEXT NOT NULL, teacherId TEXT,
        roomId TEXT, subgroupId TEXT, teacherLabelSnapshot TEXT, roomLabelSnapshot TEXT,
        subgroupLabelSnapshot TEXT,
        FOREIGN KEY(lectureId) REFERENCES Lectures(id), FOREIGN KEY(teacherId) REFERENCES Teachers(id),
        FOREIGN KEY(roomId) REFERENCES Rooms(id), FOREIGN KEY(subgroupId) REFERENCES Subgroups(id))""",
    "CREATE INDEX index_LectureAssignments_lectureId ON LectureAssignments(lectureId)",
    "CREATE INDEX index_LectureAssignments_teacherId ON LectureAssignments(teacherId)",
    "CREATE INDEX index_LectureAssignments_roomId ON LectureAssignments(roomId)",
    "CREATE INDEX index_LectureAssignments_subgroupId ON LectureAssignments(subgroupId)",
)
UNCHANGED = ("Delegations", "AttendanceSessions", "AttendanceRecords")


def room_key(raw):
    label = unicodedata.normalize("NFC", raw.strip())
    if len(label) > 100:
        raise ValueError("Legacy room label exceeds the migration limit")
    return label


def room_id(group, key):
    # Unambiguous serialization: a delimiter in user data cannot change tuple boundaries.
    packed = json.dumps([group, key], ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return "legacy-room-" + hashlib.sha256(packed).hexdigest()


def rows(db, sql, args=()):
    return db.execute(sql, args).fetchall()


def normalize_subset(db, *, inject_failure=False):
    if db.in_transaction or db.execute("PRAGMA foreign_keys").fetchone() != (1,):
        raise ValueError("Requires an independent transaction with foreign keys on")
    db.execute("BEGIN IMMEDIATE")
    try:
        if preflight(db):
            raise ValueError("Legacy preflight rejected unsafe data")
        replay = {
            table: rows(db, "SELECT sql FROM main.sqlite_master WHERE tbl_name=? AND sql IS NOT NULL "
                        "ORDER BY CASE type WHEN 'table' THEN 0 ELSE 1 END, name", (table,))
            for table in UNCHANGED
        }
        for table in COPY_ORDER:
            db.execute(f"CREATE TEMP TABLE old_{table} AS SELECT * FROM main.{table}")
        for table in reversed(COPY_ORDER):
            db.execute(f"DROP TABLE main.{table}")
        for statement in DDL:
            db.execute(statement)
        db.execute("ALTER TABLE StudyGroups ADD COLUMN program TEXT")
        db.execute("ALTER TABLE StudyGroups ADD COLUMN level TEXT")
        db.execute("ALTER TABLE WeeklySchedules ADD COLUMN approvedAt INTEGER")
        db.execute("CREATE INDEX index_WeeklySchedules_baseScheduleId ON WeeklySchedules(baseScheduleId)")
        db.execute("""INSERT INTO Subjects(id,termId,name,active,membershipMode)
                      SELECT id,termId,name,active,'UNVERIFIED' FROM temp.old_Subjects""")
        db.execute("""INSERT INTO SubjectTeachers(subjectId,teacherId,validFrom,validUntil,origin)
                      SELECT id,teacherId,0,NULL,'LEGACY_UNKNOWN' FROM temp.old_Subjects""")
        db.execute("""INSERT INTO Lectures(id,scheduleId,subjectId,date,startMinute,endMinute,
                                          status,logicalId,eventType,title,subjectLabelSnapshot)
                      SELECT l.id,l.scheduleId,l.subjectId,l.date,l.startMinute,l.endMinute,
                             l.status,l.logicalId,'LECTURE',NULL,s.name
                      FROM temp.old_Lectures l JOIN temp.old_Subjects s ON s.id=l.subjectId""")
        for table in UNCHANGED:
            for (statement,) in replay[table]:
                db.execute(statement)
            db.execute(f"INSERT INTO main.{table} SELECT * FROM temp.old_{table}")
        if inject_failure:
            raise RuntimeError("Injected failure after legacy tables were rewritten")
        rooms = {}
        for lecture, teacher, group, raw, teacher_label in rows(db, """
                SELECT l.id,l.teacherId,term.groupId,l.room,t.name
                FROM temp.old_Lectures l JOIN Teachers t ON t.id=l.teacherId
                JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms term ON term.id=w.termId
                ORDER BY l.id"""):
            key = room_key(raw)
            rid = None
            if key:
                identity = (group,key)
                if identity not in rooms:
                    rooms[identity] = room_id(group,key)
                    # Zero records unknown historical creation time, not a real date.
                    db.execute("INSERT INTO Rooms VALUES (?,?,?,?,1,0)", (rooms[identity],group,key,key))
                rid = rooms[identity]
            db.execute("INSERT INTO LectureAssignments VALUES (?,?,?,?,?,?,?,NULL)",
                       ("legacy-assignment-"+lecture,lecture,teacher,rid,None,teacher_label,raw if key else None))
        for table in UNCHANGED:
            if rows(db, f"SELECT * FROM main.{table} ORDER BY id") != rows(db, f"SELECT * FROM temp.old_{table} ORDER BY id"):
                raise AssertionError("Unchanged rows differ")
        for table, columns in (
            ("Subjects","id,termId,name,active"),
            ("Lectures","id,scheduleId,subjectId,date,startMinute,endMinute,status,logicalId"),
        ):
            if rows(db, f"SELECT {columns} FROM main.{table} ORDER BY id") != rows(db, f"SELECT {columns} FROM temp.old_{table} ORDER BY id"):
                raise AssertionError("Legacy projection differs")
        for mapping, baseline in (
            ("SELECT subjectId,teacherId FROM SubjectTeachers ORDER BY subjectId",
             "SELECT id,teacherId FROM temp.old_Subjects ORDER BY id"),
            ("SELECT lectureId,teacherId FROM LectureAssignments ORDER BY lectureId",
             "SELECT id,teacherId FROM temp.old_Lectures ORDER BY id"),
        ):
            if rows(db,mapping) != rows(db,baseline):
                raise AssertionError("Teacher association differs")
        if rows(db,"PRAGMA foreign_key_check") or rows(db,"PRAGMA integrity_check") != [("ok",)]:
            raise AssertionError("Invalid reconstructed database")
        for table in COPY_ORDER:
            db.execute(f"DROP TABLE temp.old_{table}")
        db.commit()
    except BaseException:
        db.rollback()
        raise


class ScheduleProjection(unittest.TestCase):
    def setUp(self):
        self.db = exported_v3()
        self.addCleanup(self.db.close)
        seed(self.db)

    def test_legacy_teacher_and_lecture_override_preserved(self):
        db = self.db
        normalize_subset(db)
        self.assertEqual(rows(db,"SELECT id,membershipMode FROM Subjects"), [("subject","UNVERIFIED")])
        self.assertEqual(rows(db,"SELECT subjectId,teacherId,validFrom,validUntil,origin FROM SubjectTeachers"),
                         [("subject","teacher1",0,None,"LEGACY_UNKNOWN")])
        self.assertEqual(rows(db,"SELECT lectureId,teacherId,subgroupId,roomLabelSnapshot FROM LectureAssignments ORDER BY lectureId"),
                         [("l1","teacher1",None,None),("l2","teacher2",None," قاعة ١ ")])
        self.assertEqual(rows(db,"SELECT labelKey FROM Rooms"), [("قاعة ١",)])
        self.assertEqual(rows(db,"SELECT id,logicalId FROM Lectures ORDER BY id"), [("l1","slot"),("l2","slot")])
        self.assertEqual(rows(db,"SELECT DISTINCT approvedAt FROM WeeklySchedules"), [(None,)])
        self.assertEqual(rows(db,"SELECT universityId FROM Students"), [("00017",)])
        self.assertEqual(rows(db,"SELECT id,sessionId,status FROM AttendanceRecords"), [("r","ss","PRESENT")])
        self.assertEqual(rows(db,"PRAGMA foreign_keys"), [(1,)])

    def test_room_key_merges_only_exact_canonical_equivalents(self):
        db = self.db
        for lecture,value in (("l1","  Salle é "),("l2","Salle e\u0301")):
            db.execute("UPDATE Lectures SET room=? WHERE id=?", (value,lecture))
        normalize_subset(db)
        self.assertEqual(rows(db,"SELECT labelKey FROM Rooms"), [("Salle é",)])
        self.assertEqual(len(set(rows(db,"SELECT roomId FROM LectureAssignments"))),1)
        self.assertNotEqual(room_key("Salle É"),room_key("Salle é"))
        self.assertNotEqual(room_id("g1","Salle é"),room_id("g2","Salle é"))

    def test_rollback_after_drop_restores_exact_schema_and_data(self):
        before = capture(self.db)
        with self.assertRaisesRegex(RuntimeError,"after legacy tables"):
            normalize_subset(self.db,inject_failure=True)
        self.assertEqual(capture(self.db),before)
        self.assertEqual(rows(self.db,"SELECT name FROM sqlite_temp_master"),[])
        self.assertFalse(self.db.in_transaction)

    def test_overlong_legacy_room_fails_without_data_loss(self):
        db = self.db
        db.execute("UPDATE Lectures SET room=? WHERE id='l2'",("أ"*101,))
        before = capture(db)
        with self.assertRaisesRegex(ValueError,"room label"):
            normalize_subset(db)
        self.assertEqual(capture(db),before)


if __name__ == "__main__":
    unittest.main()
