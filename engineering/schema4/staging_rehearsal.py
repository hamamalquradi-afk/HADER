#!/usr/bin/env python3
"""Rehearse the Schema 4 copy order against real legacy DDL, in RAM only.

The target here is still Schema 3 (identical projections). This is not
a Room migration and cannot open a database supplied by a caller.
"""
from pathlib import Path
import re
import sqlite3
import unittest

from synthetic_preflight import preflight

ROOT = Path(__file__).resolve().parents[2]
ASSET = ROOT / "app/src/androidTest/assets/schema-v1.sql"
ROOM = ROOT / "app/src/main/java/com/hader/attendance/HaderDatabase.kt"
COPY_ORDER = ("Subjects", "Delegations", "Lectures", "AttendanceSessions", "AttendanceRecords")


def historical_v3():
    db = sqlite3.connect(":memory:", isolation_level=None)
    db.execute("PRAGMA foreign_keys = ON")
    for statement in ASSET.read_text(encoding="utf-8").splitlines():
        if statement and not statement.startswith("--"):
            db.execute(statement)
    source = ROOM.read_text(encoding="utf-8")
    for old, new, next_declaration, count in ((1, 2, "val MIGRATION_2_3", 3), (2, 3, "fun open", 3)):
        start = source.index(f"val MIGRATION_{old}_{new}=")
        end = source.index(next_declaration, start)
        statements = re.findall(r'db\.execSQL\("([^"\\]+)"\)', source[start:end])
        if len(statements) != count:
            raise AssertionError("Historical migration source changed; review the fixture.")
        for statement in statements:
            db.execute(statement)
    db.execute("PRAGMA user_version = 3")
    return db


def seed(db):
    statements = [
        "INSERT INTO StudyGroups VALUES ('g', 'مجموعة اختبار', 'synthetic', 1)",
        "INSERT INTO Roles VALUES ('STUDENT'), ('TEACHER')",
        "INSERT INTO Permissions VALUES ('ATTEND')",
        "INSERT INTO Users VALUES ('student','g','طالب','STUDENT','synthetic-s',1,1)",
        "INSERT INTO Users VALUES ('t1','g','أول','TEACHER',NULL,1,1), ('t2','g','ثان','TEACHER',NULL,1,1)",
        "INSERT INTO Students VALUES ('s','student','g','طالب','00017',1)",
        "INSERT INTO Teachers VALUES ('teacher1','t1','g','أول',1), ('teacher2','t2','g','ثان',1)",
        "INSERT INTO AcademicTerms VALUES ('term','g','فصل','ACTIVE',1)",
        "INSERT INTO Subjects VALUES ('subject','term','teacher1','مادة',1)",
        "INSERT INTO Delegations VALUES ('d1','t1','ATTEND','subject',1,2), ('d2','t2','ATTEND',NULL,1,2)",
        "INSERT INTO WeeklySchedules VALUES ('w1','term','2026-12-05',1,'SUPERSEDED','t1',2,NULL), ('w2','term','2026-12-05',2,'APPROVED','t1',3,'w1')",
        "INSERT INTO Lectures VALUES ('l1','w1','subject','teacher1','2026-12-05',540,600,'','SCHEDULED','slot'), ('l2','w2','subject','teacher2','2026-12-05',540,600,' قاعة ١ ','MAKEUP','slot')",
        "INSERT INTO AttendanceSessions VALUES ('ss','l2',3,'CLOSED')",
        "INSERT INTO AttendanceRecords VALUES ('r','ss','s','PRESENT',4)",
        "INSERT INTO DeviceBindings VALUES ('device','student','public-fixture',2,5,1)",
        "INSERT INTO DeviceRevocations VALUES ('rev','student','expired-public-fixture',1,'synthetic','notice',4)",
    ]
    for statement in statements:
        db.execute(statement)


def capture(db):
    schema = db.execute("SELECT type,name,sql FROM sqlite_master ORDER BY type,name").fetchall()
    records = {
        name: db.execute(f'SELECT * FROM "{name}" ORDER BY rowid').fetchall()
        for kind, name, _ in schema if kind == "table"
    }
    return schema, records


def rehearse(db, inject_after_drop=False):
    if db.execute("PRAGMA foreign_keys").fetchone() != (1,):
        raise ValueError("Foreign keys must stay enabled.")
    db.execute("BEGIN IMMEDIATE")
    try:
        if preflight(db):
            raise ValueError("Preflight did not pass.")
        definitions = {
            name: db.execute(
                "SELECT sql FROM main.sqlite_master WHERE tbl_name=? AND sql IS NOT NULL "
                "ORDER BY CASE type WHEN 'table' THEN 0 ELSE 1 END, name", (name,)
            ).fetchall() for name in COPY_ORDER
        }
        for name in COPY_ORDER:
            db.execute(f"CREATE TEMP TABLE stage_{name} AS SELECT * FROM main.{name}")
        for name in reversed(COPY_ORDER):
            db.execute(f"DROP TABLE main.{name}")
        if inject_after_drop:
            raise RuntimeError("Injected failure after transactional DDL")
        for name in COPY_ORDER:
            for (statement,) in definitions[name]:
                db.execute(statement)
            db.execute(f"INSERT INTO main.{name} SELECT * FROM temp.stage_{name} ORDER BY rowid")
            actual = db.execute(f"SELECT * FROM main.{name} ORDER BY id").fetchall()
            staged = db.execute(f"SELECT * FROM temp.stage_{name} ORDER BY id").fetchall()
            if actual != staged:
                raise AssertionError(f"Copy mismatch in {name}")
        if preflight(db):
            raise AssertionError("Post-copy checks failed.")
        for name in COPY_ORDER:
            db.execute(f"DROP TABLE temp.stage_{name}")
        db.commit()
    except BaseException:
        db.rollback()
        raise


class StagingTest(unittest.TestCase):
    def setUp(self):
        self.db = historical_v3()
        self.addCleanup(self.db.close)

    def check_clean(self):
        self.assertEqual(self.db.execute("PRAGMA foreign_keys").fetchone(), (1,))
        self.assertEqual(self.db.execute("SELECT name FROM sqlite_temp_master").fetchall(), [])
        self.assertFalse(self.db.in_transaction)

    def test_empty_baseline(self):
        before = capture(self.db)
        rehearse(self.db)
        self.assertEqual(capture(self.db), before)
        self.check_clean()

    def test_fk_order_preserves_records_and_indexes(self):
        seed(self.db)
        before = capture(self.db)
        rehearse(self.db)
        self.assertEqual(capture(self.db), before)
        self.check_clean()

    def test_failure_after_drop_rolls_back_schema_and_records(self):
        seed(self.db)
        before = capture(self.db)
        with self.assertRaisesRegex(RuntimeError, "after transactional DDL"):
            rehearse(self.db, inject_after_drop=True)
        self.assertEqual(capture(self.db), before)
        self.check_clean()
        rehearse(self.db)
        self.assertEqual(capture(self.db), before)

    def test_bad_legacy_data_leaves_baseline_untouched(self):
        seed(self.db)
        self.db.execute("UPDATE Lectures SET date='2026-12-13' WHERE id='l1'")
        before = capture(self.db)
        with self.assertRaisesRegex(ValueError, "Preflight"):
            rehearse(self.db)
        self.assertEqual(capture(self.db), before)
        self.check_clean()


if __name__ == "__main__":
    unittest.main()
