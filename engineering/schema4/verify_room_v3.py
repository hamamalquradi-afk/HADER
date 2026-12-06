#!/usr/bin/env python3
"""Audit legacy test migration DDL against the exact generated Room schema.

room-v3.json: Android CI 47590781659, artifact 15962568470, commit
8fd0f8cf5f0954a3daea452e10906b30e2b7677e. Schema DDL only, no user data.
This check does not stand in for Room checks on Android or migrate to v4.
"""
import hashlib
import json
from pathlib import Path
import re
import sqlite3
import unittest

from staging_rehearsal import capture, historical_v3, rehearse, seed

SNAPSHOT = Path(__file__).with_name("room-v3.json")
EXPECTED_SHA256 = "f51c4aa0c87747fe37bf15c40f923b45c97f293f0e34560528af3ebc5548a9c9"
IDENTIFIER = re.compile(r"[A-Za-z_][A-Za-z0-9_]*\Z")


def exported_v3():
    payload = SNAPSHOT.read_bytes()
    if hashlib.sha256(payload).hexdigest() != EXPECTED_SHA256:
        raise ValueError("Unexpected Room v3 export hash")
    database = json.loads(payload)["database"]
    if database["version"] != 3 or len(database["entities"]) != 18:
        raise ValueError("Unexpected Room v3 export contract")
    db = sqlite3.connect(":memory:", isolation_level=None)
    try:
        db.execute("PRAGMA foreign_keys = ON")
        for item in database["entities"]:
            table = item["tableName"]
            if not IDENTIFIER.fullmatch(table):
                raise ValueError("Unexpected table identifier")
            for definition in [item, *item.get("indices", ())]:
                db.execute(definition["createSql"].replace("${TABLE_NAME}", table))
        for query in database["setupQueries"]:
            db.execute(query)
        db.execute("PRAGMA user_version = 3")
        return db
    except BaseException:
        db.close()
        raise


def describe_tables(db):
    tables = {
        name for (name,) in db.execute("SELECT name FROM sqlite_master WHERE type='table'")
        if name != "room_master_table"
    }
    result = {}
    for table in tables:
        assert IDENTIFIER.fullmatch(table), table
        columns = db.execute(f'PRAGMA table_info("{table}")').fetchall()
        # PRAGMA numeric FK/index ordering depends on declaration order,
        # which is not a schema constraint. Retain composite column order.
        fk = {}
        for i, seq, *rest in db.execute(f'PRAGMA foreign_key_list("{table}")'):
            fk.setdefault(i, []).append((seq, *rest))
        indices = {}
        for _, index, unique, origin, partial in db.execute(f'PRAGMA index_list("{table}")'):
            assert IDENTIFIER.fullmatch(index), index
            indices[index] = (unique, origin, partial, db.execute(f'PRAGMA index_xinfo("{index}")').fetchall())
        result[table] = {
            "columns": columns,
            "foreign_keys": sorted(tuple(sorted(v)) for v in fk.values()),
            "indices": indices,
        }
    return result


class ExportedRoomV3Test(unittest.TestCase):
    def setUp(self):
        self.db = exported_v3()
        self.addCleanup(self.db.close)

    def test_all_18_tables_match_legacy_upgrade_structure(self):
        legacy = historical_v3()
        self.addCleanup(legacy.close)
        expected = describe_tables(self.db)
        actual = describe_tables(legacy)
        self.assertEqual(len(expected), 18)
        self.assertEqual(expected.keys(), actual.keys())
        for table in sorted(expected):
            with self.subTest(table=table):
                self.assertEqual(expected[table], actual[table])

    def test_generated_v3_copy_preserves_rows_and_room_identity(self):
        seed(self.db)
        before = capture(self.db)
        rehearse(self.db)
        self.assertEqual(capture(self.db), before)
        self.assertEqual(self.db.execute("PRAGMA foreign_key_check").fetchall(), [])

    def test_generated_v3_rollback_preserves_exact_sql_and_rows(self):
        seed(self.db)
        before = capture(self.db)
        with self.assertRaisesRegex(RuntimeError, "after transactional DDL"):
            rehearse(self.db, inject_after_drop=True)
        self.assertEqual(capture(self.db), before)
        self.assertEqual(self.db.execute("SELECT name FROM sqlite_temp_master").fetchall(), [])
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone(), (3,))


if __name__ == "__main__":
    unittest.main()
