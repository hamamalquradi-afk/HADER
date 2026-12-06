"""Patch only the historical QA source in a disposable CI checkout, never the baseline APK."""
from pathlib import Path
import subprocess
p=Path("historical-seed")
assert subprocess.check_output(["git","-C",str(p),"rev-parse","HEAD"],text=True).strip()=="1de248cfcf3a4b48a7f8a086e67e8d865e028b2e"
f=p/"app/src/stableUpdateTest/java/com/hader/attendance/StableUpdateQaTest.kt"
s=f.read_text()
old="assertEquals(1,versionCode(context))"
assert s.count(old)==1
s=s.replace(old,"assertEquals(2,versionCode(context))")
old="   val expected=snapshot(db,svc,key)"
assert s.count(old)==1
s=s.replace(old,"""   val historyLecture=svc.lectures(schedule.id).single()
   val historyStudent=svc.students().first{it.universityId=="00001"}
   val raw=db.openHelper.writableDatabase
   raw.execSQL("INSERT INTO AttendanceSessions(id,lectureId,createdAt,status) VALUES('qa-history-session',?,1,'CLOSED')",arrayOf(historyLecture.id))
   raw.execSQL("INSERT INTO AttendanceRecords(id,sessionId,studentId,status,createdAt) VALUES('qa-history-record','qa-history-session',?,'PRESENT',1)",arrayOf(historyStudent.id))
   val expected=snapshot(db,svc,key)""")
f.write_text(s)
