package com.hader.attendance

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** Additive, non-destructive foundation. No old table is dropped or rewritten.
 * Advanced relationship writes remain gated until all service and wire consumers
 * are upgraded. Legacy fields are the current single-assignment source of truth.
 */
internal object SchemaFour {
 private val tables=listOf(
  "CREATE TABLE IF NOT EXISTS Subgroups (id TEXT NOT NULL, termId TEXT NOT NULL, label TEXT NOT NULL, labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id), FOREIGN KEY(termId) REFERENCES AcademicTerms(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_Subgroups_termId ON Subgroups(termId)",
  "CREATE UNIQUE INDEX IF NOT EXISTS index_Subgroups_termId_labelKey ON Subgroups(termId,labelKey)",
  "CREATE TABLE IF NOT EXISTS StudentSubgroups (studentId TEXT NOT NULL, subgroupId TEXT NOT NULL, validFrom INTEGER NOT NULL, validUntil INTEGER, PRIMARY KEY(studentId,subgroupId,validFrom), FOREIGN KEY(studentId) REFERENCES Students(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(subgroupId) REFERENCES Subgroups(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_StudentSubgroups_subgroupId_validUntil ON StudentSubgroups(subgroupId,validUntil)",
  "CREATE INDEX IF NOT EXISTS index_StudentSubgroups_studentId_validUntil ON StudentSubgroups(studentId,validUntil)",
  "CREATE TABLE IF NOT EXISTS SubjectMemberships (studentId TEXT NOT NULL, subjectId TEXT NOT NULL, validFrom INTEGER NOT NULL, validUntil INTEGER, enrollmentType TEXT NOT NULL, PRIMARY KEY(studentId,subjectId,validFrom), FOREIGN KEY(studentId) REFERENCES Students(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(subjectId) REFERENCES Subjects(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_SubjectMemberships_subjectId_validUntil ON SubjectMemberships(subjectId,validUntil)",
  "CREATE INDEX IF NOT EXISTS index_SubjectMemberships_studentId_validUntil ON SubjectMemberships(studentId,validUntil)",
  "CREATE TABLE IF NOT EXISTS SubjectTeachers (subjectId TEXT NOT NULL, teacherId TEXT NOT NULL, validFrom INTEGER NOT NULL, validUntil INTEGER, origin TEXT NOT NULL, PRIMARY KEY(subjectId,teacherId,validFrom), FOREIGN KEY(subjectId) REFERENCES Subjects(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(teacherId) REFERENCES Teachers(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_SubjectTeachers_teacherId_validUntil ON SubjectTeachers(teacherId,validUntil)",
  "CREATE INDEX IF NOT EXISTS index_SubjectTeachers_subjectId_validUntil ON SubjectTeachers(subjectId,validUntil)",
  "CREATE TABLE IF NOT EXISTS Rooms (id TEXT NOT NULL, groupId TEXT NOT NULL, label TEXT NOT NULL, labelKey TEXT NOT NULL, active INTEGER NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(id), FOREIGN KEY(groupId) REFERENCES StudyGroups(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_Rooms_groupId ON Rooms(groupId)",
  "CREATE UNIQUE INDEX IF NOT EXISTS index_Rooms_groupId_labelKey ON Rooms(groupId,labelKey)",
  "CREATE TABLE IF NOT EXISTS LectureAssignments (id TEXT NOT NULL, lectureId TEXT NOT NULL, teacherId TEXT, roomId TEXT, subgroupId TEXT, teacherLabelSnapshot TEXT, roomLabelSnapshot TEXT, subgroupLabelSnapshot TEXT, PRIMARY KEY(id), FOREIGN KEY(lectureId) REFERENCES Lectures(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(teacherId) REFERENCES Teachers(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(roomId) REFERENCES Rooms(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(subgroupId) REFERENCES Subgroups(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_LectureAssignments_lectureId ON LectureAssignments(lectureId)",
  "CREATE INDEX IF NOT EXISTS index_LectureAssignments_teacherId ON LectureAssignments(teacherId)",
  "CREATE INDEX IF NOT EXISTS index_LectureAssignments_roomId ON LectureAssignments(roomId)",
  "CREATE INDEX IF NOT EXISTS index_LectureAssignments_subgroupId ON LectureAssignments(subgroupId)",
  "CREATE TABLE IF NOT EXISTS ImportBatches (id TEXT NOT NULL, groupId TEXT NOT NULL, actorId TEXT NOT NULL, kind TEXT NOT NULL, format TEXT NOT NULL, sourceSha256 TEXT NOT NULL, profileVersion TEXT NOT NULL, targetKey TEXT NOT NULL, termId TEXT, scheduleId TEXT, planSha256 TEXT, totalCount INTEGER NOT NULL, selectedCount INTEGER NOT NULL, savedCount INTEGER NOT NULL, rejectedCount INTEGER NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL, confirmedAt INTEGER, PRIMARY KEY(id), FOREIGN KEY(groupId) REFERENCES StudyGroups(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(actorId) REFERENCES Users(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(termId) REFERENCES AcademicTerms(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(scheduleId) REFERENCES WeeklySchedules(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_ImportBatches_groupId_createdAt ON ImportBatches(groupId,createdAt)",
  "CREATE INDEX IF NOT EXISTS index_ImportBatches_actorId ON ImportBatches(actorId)",
  "CREATE INDEX IF NOT EXISTS index_ImportBatches_termId ON ImportBatches(termId)",
  "CREATE INDEX IF NOT EXISTS index_ImportBatches_scheduleId ON ImportBatches(scheduleId)",
  "CREATE UNIQUE INDEX IF NOT EXISTS index_ImportBatches_groupId_kind_targetKey_planSha256 ON ImportBatches(groupId,kind,targetKey,planSha256)",
  "CREATE TABLE IF NOT EXISTS ImportItems (id TEXT NOT NULL, batchId TEXT NOT NULL, sourcePage INTEGER, sourceRow INTEGER, sourceCell TEXT, resolution TEXT NOT NULL, reasonCode TEXT, candidateName TEXT, candidateNumber TEXT, studentId TEXT, teacherId TEXT, subjectId TEXT, lectureId TEXT, subgroupId TEXT, termId TEXT, userId TEXT, PRIMARY KEY(id), FOREIGN KEY(batchId) REFERENCES ImportBatches(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(studentId) REFERENCES Students(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(teacherId) REFERENCES Teachers(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(subjectId) REFERENCES Subjects(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(lectureId) REFERENCES Lectures(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(subgroupId) REFERENCES Subgroups(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(termId) REFERENCES AcademicTerms(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(userId) REFERENCES Users(id) ON UPDATE NO ACTION ON DELETE NO ACTION)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_batchId ON ImportItems(batchId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_studentId ON ImportItems(studentId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_teacherId ON ImportItems(teacherId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_subjectId ON ImportItems(subjectId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_lectureId ON ImportItems(lectureId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_subgroupId ON ImportItems(subgroupId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_termId ON ImportItems(termId)",
  "CREATE INDEX IF NOT EXISTS index_ImportItems_userId ON ImportItems(userId)"
 )
 private fun zero(db:SupportSQLiteDatabase,query:String,message:String){
  db.query(query).use{require(!it.moveToFirst()){message}}
 }
 private fun count(db:SupportSQLiteDatabase,table:String):Long=db.query("SELECT COUNT(*) FROM "+table).use{it.moveToFirst();it.getLong(0)}
 private val roomInsert="INSERT OR IGNORE INTO Rooms(id,groupId,label,labelKey,active,createdAt) SELECT lower(hex(randomblob(16))),t.groupId,trim(l.room),trim(l.room),1,0 FROM Lectures l JOIN WeeklySchedules s ON s.id=l.scheduleId JOIN AcademicTerms t ON t.id=s.termId WHERE trim(l.room)<>''"
 private fun assignment(select:String)="INSERT INTO LectureAssignments(id,lectureId,teacherId,roomId,subgroupId,teacherLabelSnapshot,roomLabelSnapshot,subgroupLabelSnapshot) "+select
 fun migrate(db:SupportSQLiteDatabase){
  zero(db,"PRAGMA foreign_key_check","Legacy FK integrity failed")
  zero(db,"SELECT 1 FROM Subjects s JOIN AcademicTerms t ON t.id=s.termId JOIN Teachers a ON a.id=s.teacherId WHERE t.groupId<>a.groupId LIMIT 1","Legacy subject group mismatch")
  zero(db,"SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN Subjects s ON s.id=l.subjectId JOIN AcademicTerms t ON t.id=w.termId JOIN Teachers a ON a.id=l.teacherId WHERE s.termId<>w.termId OR t.groupId<>a.groupId LIMIT 1","Legacy lecture scope mismatch")
  val counts=listOf("StudyGroups","Users","Students","Teachers","AcademicTerms","Subjects","Delegations","WeeklySchedules","Lectures","AttendanceSessions","AttendanceRecords","DeviceBindings","AuditLogs","EnrollmentChallenges","OwnershipTransfers","DeviceRevocations","Roles","Permissions").associateWith{count(db,it)}
  db.execSQL("ALTER TABLE StudyGroups ADD COLUMN program TEXT")
  db.execSQL("ALTER TABLE StudyGroups ADD COLUMN level TEXT")
  db.execSQL("ALTER TABLE Subjects ADD COLUMN membershipMode TEXT NOT NULL DEFAULT 'UNVERIFIED'")
  db.execSQL("ALTER TABLE WeeklySchedules ADD COLUMN approvedAt INTEGER")
  db.execSQL("ALTER TABLE Lectures ADD COLUMN eventType TEXT NOT NULL DEFAULT 'LECTURE'")
  db.execSQL("ALTER TABLE Lectures ADD COLUMN title TEXT")
  db.execSQL("ALTER TABLE Lectures ADD COLUMN subjectLabelSnapshot TEXT")
  tables.forEach{db.execSQL(it)}
  db.execSQL("INSERT INTO SubjectTeachers(subjectId,teacherId,validFrom,validUntil,origin) SELECT id,teacherId,0,NULL,'LEGACY_UNKNOWN' FROM Subjects")
  db.execSQL(roomInsert)
  db.execSQL(assignment("SELECT l.id,l.id,l.teacherId,r.id,NULL,a.name,l.room,NULL FROM Lectures l JOIN Teachers a ON a.id=l.teacherId JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms t ON t.id=w.termId LEFT JOIN Rooms r ON r.groupId=t.groupId AND r.labelKey=trim(l.room)"))
  db.execSQL("UPDATE Lectures SET subjectLabelSnapshot=(SELECT name FROM Subjects WHERE Subjects.id=Lectures.subjectId)")
  require(count(db,"SubjectTeachers")==counts.getValue("Subjects"))
  require(count(db,"LectureAssignments")==counts.getValue("Lectures"))
  counts.forEach{(t,n)->require(count(db,t)==n){"Legacy row count changed: "+t}}
  zero(db,"PRAGMA foreign_key_check","Migrated FK integrity failed")
  install(db)
 }
 private val clock="CAST(strftime('%s','now') AS INTEGER)*1000"
 private fun install(db:SupportSQLiteDatabase)=emitTriggers{db.execSQL(it)}
 internal fun emitTriggers(emit:(String)->Unit){
  // Compatibility mirroring only. Do not expose multi-assignment mutation yet.
  // Use a monotone timestamp on successive primary-teacher changes.
  emit("CREATE TRIGGER IF NOT EXISTS hader_subject_teacher_insert AFTER INSERT ON Subjects BEGIN INSERT INTO SubjectTeachers VALUES(NEW.id,NEW.teacherId,0,NULL,'PRIMARY_COMPAT'); END")
  emit("CREATE TRIGGER IF NOT EXISTS hader_subject_teacher_change AFTER UPDATE OF teacherId ON Subjects WHEN OLD.teacherId<>NEW.teacherId BEGIN UPDATE SubjectTeachers SET validUntil=max(validFrom+1,$clock) WHERE subjectId=OLD.id AND teacherId=OLD.teacherId AND validUntil IS NULL; INSERT INTO SubjectTeachers SELECT NEW.id,NEW.teacherId,max($clock,coalesce(max(validUntil),0)),NULL,'PRIMARY_COMPAT' FROM SubjectTeachers WHERE subjectId=NEW.id; END")
  emitLectureMirrors(emit)
  // Guard cross-group insert/update and invalid effective periods on new joins.
  val guards=listOf(
   Triple("StudentSubgroups","NEW.validFrom<0 OR (NEW.validUntil IS NOT NULL AND NEW.validUntil<=NEW.validFrom) OR NOT EXISTS(SELECT 1 FROM Students s JOIN Subgroups b ON b.id=NEW.subgroupId JOIN AcademicTerms t ON t.id=b.termId WHERE s.id=NEW.studentId AND s.groupId=t.groupId)","student subgroup"),
   Triple("SubjectMemberships","NEW.validFrom<0 OR (NEW.validUntil IS NOT NULL AND NEW.validUntil<=NEW.validFrom) OR NEW.enrollmentType NOT IN ('REGULAR','CARRYOVER') OR NOT EXISTS(SELECT 1 FROM Students s JOIN Subjects b ON b.id=NEW.subjectId JOIN AcademicTerms t ON t.id=b.termId WHERE s.id=NEW.studentId AND s.groupId=t.groupId)","subject membership"),
   Triple("SubjectTeachers","NEW.validFrom<0 OR (NEW.validUntil IS NOT NULL AND NEW.validUntil<=NEW.validFrom) OR NEW.origin NOT IN ('LEGACY_UNKNOWN','PRIMARY_COMPAT','CONFIRMED') OR NOT EXISTS(SELECT 1 FROM Teachers a JOIN Subjects b ON b.id=NEW.subjectId JOIN AcademicTerms t ON t.id=b.termId WHERE a.id=NEW.teacherId AND a.groupId=t.groupId)","subject teacher"),
   Triple("LectureAssignments","NOT EXISTS(SELECT 1 FROM Lectures l JOIN WeeklySchedules w ON w.id=l.scheduleId JOIN AcademicTerms t ON t.id=w.termId WHERE l.id=NEW.lectureId AND (NEW.teacherId IS NULL OR EXISTS(SELECT 1 FROM Teachers a WHERE a.id=NEW.teacherId AND a.groupId=t.groupId)) AND (NEW.roomId IS NULL OR EXISTS(SELECT 1 FROM Rooms r WHERE r.id=NEW.roomId AND r.groupId=t.groupId)) AND (NEW.subgroupId IS NULL OR EXISTS(SELECT 1 FROM Subgroups b WHERE b.id=NEW.subgroupId AND b.termId=t.id)))","lecture assignment")
  )
  for((table,predicate,label) in guards)for(op in listOf("INSERT","UPDATE")){
   emit("CREATE TRIGGER IF NOT EXISTS hader_guard_"+table+"_"+op+" BEFORE "+op+" ON "+table+" WHEN "+predicate+" BEGIN SELECT RAISE(ABORT,'Invalid "+label+"'); END")
  }
 }
 private fun installLectureMirrors(db:SupportSQLiteDatabase)=emitLectureMirrors{db.execSQL(it)}
 private fun emitLectureMirrors(emit:(String)->Unit){
  val room="INSERT INTO Rooms SELECT lower(hex(randomblob(16))),t.groupId,trim(NEW.room),trim(NEW.room),1,$clock FROM WeeklySchedules w JOIN AcademicTerms t ON t.id=w.termId WHERE w.id=NEW.scheduleId AND trim(NEW.room)<>'' AND NOT EXISTS(SELECT 1 FROM Rooms existing WHERE existing.groupId=t.groupId AND existing.labelKey=trim(NEW.room))"
  val newAssignment=assignment("SELECT NEW.id,NEW.id,NEW.teacherId,r.id,NULL,a.name,NEW.room,NULL FROM Teachers a JOIN WeeklySchedules w ON w.id=NEW.scheduleId JOIN AcademicTerms t ON t.id=w.termId LEFT JOIN Rooms r ON r.groupId=t.groupId AND r.labelKey=trim(NEW.room) WHERE a.id=NEW.teacherId")
  emit("CREATE TRIGGER IF NOT EXISTS hader_lecture_assignment_insert AFTER INSERT ON Lectures BEGIN $room; $newAssignment; UPDATE Lectures SET subjectLabelSnapshot=(SELECT name FROM Subjects WHERE id=NEW.subjectId) WHERE id=NEW.id AND subjectLabelSnapshot IS NULL; END")
  emit("CREATE TRIGGER IF NOT EXISTS hader_lecture_assignment_update AFTER UPDATE OF teacherId,room,subjectId ON Lectures WHEN OLD.teacherId<>NEW.teacherId OR OLD.room<>NEW.room OR OLD.subjectId<>NEW.subjectId BEGIN SELECT CASE WHEN (SELECT COUNT(*) FROM LectureAssignments WHERE lectureId=OLD.id)<>1 OR EXISTS(SELECT 1 FROM LectureAssignments WHERE lectureId=OLD.id AND (id<>OLD.id OR subgroupId IS NOT NULL)) THEN RAISE(ABORT,'Advanced assignment cannot be changed by legacy editor') END; DELETE FROM LectureAssignments WHERE id=OLD.id; $room; $newAssignment; UPDATE Lectures SET subjectLabelSnapshot=(SELECT name FROM Subjects WHERE id=NEW.subjectId) WHERE id=NEW.id; END")
 }
 /** Schema4 was already delivered. Upgrade its triggers atomically on open without
  * touching rows or changing the Room identity hash. An outer INSERT OR ABORT
  * overrides an inner INSERT OR IGNORE inside a SQLite trigger. */
 private fun repairLectureMirrors(db:SupportSQLiteDatabase){
  val names=listOf("hader_lecture_assignment_insert","hader_lecture_assignment_update")
  val stale=names.any{name->
   db.query("SELECT sql FROM sqlite_master WHERE type='trigger' AND name=?",arrayOf(name)).use{!it.moveToFirst()||!it.getString(0).contains("NOT EXISTS(SELECT 1 FROM Rooms existing")}
  }
  if(!stale)return
  db.beginTransaction()
  try{
   names.forEach{db.execSQL("DROP TRIGGER IF EXISTS "+it)}
   installLectureMirrors(db)
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }
 private fun periodGuards(db:SupportSQLiteDatabase)=emitPeriodGuards{db.execSQL(it)}
 internal fun emitPeriodGuards(emit:(String)->Unit){
  for((table,left,right) in listOf(Triple("StudentSubgroups","studentId","subgroupId"),Triple("SubjectMemberships","studentId","subjectId"),Triple("SubjectTeachers","subjectId","teacherId"))){
   for(op in listOf("INSERT","UPDATE")){
    val self=if(op=="UPDATE")" AND NOT (p."+left+"=OLD."+left+" AND p."+right+"=OLD."+right+" AND p.validFrom=OLD.validFrom)" else ""
    val overlap="EXISTS(SELECT 1 FROM "+table+" p WHERE p."+left+"=NEW."+left+" AND p."+right+"=NEW."+right+self+" AND (p.validUntil IS NULL OR NEW.validFrom<p.validUntil) AND (NEW.validUntil IS NULL OR p.validFrom<NEW.validUntil))"
    emit("CREATE TRIGGER IF NOT EXISTS hader_period_"+table+"_"+op+" BEFORE "+op+" ON "+table+" WHEN "+overlap+" BEGIN SELECT RAISE(ABORT,'Overlapping membership period'); END")
   }
  }
 }
 val CALLBACK=object:RoomDatabase.Callback(){
  override fun onCreate(db:SupportSQLiteDatabase){super.onCreate(db);install(db);periodGuards(db);SchemaFive.install(db)}
  override fun onOpen(db:SupportSQLiteDatabase){super.onOpen(db);repairLectureMirrors(db);periodGuards(db);SchemaFive.install(db)}
 }
}
