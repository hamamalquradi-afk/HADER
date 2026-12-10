package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Historical DDL fixture, no owner files. Each supported starting version is
 * opened through Room's real migration chain, not through a destructive fallback. */
@RunWith(AndroidJUnit4::class)
class SchemaFourMigrationTest {
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 @Test fun migrateV1()=migrate(1)
 @Test fun migrateV2()=migrate(2)
 @Test fun migrateV3()=migrate(3)
 @Test fun migrateV4PreservesMembershipImportAndIdentity()=migrate(4)
 private fun migrate(version:Int){
  val name="hader-schema4-qa-"+java.util.UUID.randomUUID()+".db"
  val key=DeviceIdentity();val publicBefore=key.publicKey;val message="synthetic-schema4"
  try{
   context.openOrCreateDatabase(name,android.content.Context.MODE_PRIVATE,null).use{old->
    old.setForeignKeyConstraintsEnabled(true)
    InstrumentationRegistry.getInstrumentation().context.assets.open("schema-v1.sql").bufferedReader().use{it.readLines()}.filter{it.isNotBlank()&&!it.startsWith("--")}.forEach{old.execSQL(it)}
    old.execSQL("INSERT INTO Roles VALUES('OWNER'),('STUDENT'),('TEACHER')")
    old.execSQL("INSERT INTO Permissions VALUES('SCHEDULES')")
    old.execSQL("INSERT INTO StudyGroups VALUES('g','QA',?,1)",arrayOf(publicBefore))
    old.execSQL("INSERT INTO Users VALUES('u','g','Owner','OWNER',?,1,1)",arrayOf(publicBefore))
    old.execSQL("INSERT INTO Users VALUES('s','g','Student','STUDENT',NULL,1,1),('t','g','Teacher','TEACHER',NULL,1,1)")
    old.execSQL("INSERT INTO Students VALUES('st','s','g','طالب نموذج','00007',1)")
    old.execSQL("INSERT INTO Teachers VALUES('teach','t','g','Teacher',1)")
    old.execSQL("INSERT INTO AcademicTerms VALUES('term','g','Term','ACTIVE',1)")
    old.execSQL("INSERT INTO Subjects VALUES('sub','term','teach','Subject',1)")
    old.execSQL("INSERT INTO Delegations VALUES('grant','u','SCHEDULES','sub',1,1)")
    old.execSQL("INSERT INTO WeeklySchedules VALUES('week','term','2026-12-05',1,'APPROVED','u',1)")
    old.execSQL("INSERT INTO Lectures VALUES('lec','week','sub','teach','2026-12-05',480,540,'001','SCHEDULED')")
    old.execSQL("INSERT INTO AttendanceSessions VALUES('session','lec',1,'CLOSED')")
    old.execSQL("INSERT INTO AttendanceRecords VALUES('record','session','st','PRESENT',1)")
    old.execSQL("INSERT INTO DeviceBindings VALUES('bind','u',?,1,1)",arrayOf(publicBefore))
    old.execSQL("INSERT INTO AuditLogs VALUES('audit','u','QA','st','',1)")
    if(version>=2){
     old.execSQL("ALTER TABLE DeviceBindings ADD COLUMN active INTEGER NOT NULL DEFAULT 1")
     old.execSQL("CREATE TABLE IF NOT EXISTS DeviceRevocations (id TEXT NOT NULL,userId TEXT NOT NULL,revokedKey TEXT NOT NULL,revision INTEGER NOT NULL,reason TEXT NOT NULL,signedNotice TEXT NOT NULL,createdAt INTEGER NOT NULL,PRIMARY KEY(id),FOREIGN KEY(userId) REFERENCES Users(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
     old.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_DeviceRevocations_userId_revision ON DeviceRevocations(userId,revision)")
    }
    if(version>=3){
     old.execSQL("ALTER TABLE WeeklySchedules ADD COLUMN baseScheduleId TEXT")
     old.execSQL("ALTER TABLE Lectures ADD COLUMN logicalId TEXT NOT NULL DEFAULT ''")
     old.execSQL("UPDATE Lectures SET logicalId='logical-legacy'")
    }
    old.version=minOf(version,3)
   }
   if(version==4){
    // Build a real historical V4 file via the unchanged 3->4 migration, with
    // the exact Room identity hash exported by the verified V4 build.
    val helper=androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
     androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
      .callback(object:androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4){
       override fun onConfigure(db:androidx.sqlite.db.SupportSQLiteDatabase){db.setForeignKeyConstraintsEnabled(true)}
       override fun onCreate(db:androidx.sqlite.db.SupportSQLiteDatabase){error("Historical file missing")}
       override fun onUpgrade(db:androidx.sqlite.db.SupportSQLiteDatabase,oldVersion:Int,newVersion:Int){
        require(oldVersion==3&&newVersion==4)
        HaderDatabase.MIGRATION_3_4.migrate(db)
        db.execSQL("INSERT INTO SubjectMemberships VALUES('st','sub',10,20,'CARRYOVER'),('st','sub',20,NULL,'REGULAR')")
        db.execSQL("INSERT INTO ImportBatches VALUES('batch','g','u','STUDENTS','csv','"+"a".repeat(64)+"','structured-v1','group',NULL,NULL,NULL,1,1,1,0,'COMMITTED',1,2)")
        db.execSQL("INSERT INTO ImportItems VALUES('item','batch',NULL,2,NULL,'LINKED',NULL,NULL,NULL,'st',NULL,NULL,NULL,NULL,NULL,NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table VALUES(42,'3236579fca64baf43efd8d6c6ab30eb5')")
       }
      }).build())
    try{assertEquals(4,helper.writableDatabase.version)}finally{helper.close()}
   }
   val b=Room.databaseBuilder(context,HaderDatabase::class.java,name).addMigrations(HaderDatabase.MIGRATION_1_2,HaderDatabase.MIGRATION_2_3,HaderDatabase.MIGRATION_3_4,HaderDatabase.MIGRATION_4_5).addCallback(SchemaFour.CALLBACK).build()
   try{
    val d=b.dao();val svc=Administration(b,key)
    assertEquals("u",svc.actor()!!.id);assertEquals("00007",svc.students().single().universityId)
    assertEquals("UNVERIFIED",d.subject("sub")!!.membershipMode)
    assertEquals("teach",d.subjectTeachers("sub").single().teacherId)
    assertEquals("LEGACY_UNKNOWN",d.subjectTeachers("sub").single().origin)
    assertEquals("001",d.lectureAssignments("lec").single().roomLabelSnapshot)
    assertEquals(if(version>=3)"logical-legacy" else "lec",d.lecture("lec")!!.logicalId)
    assertEquals("APPROVED",d.schedule("week")!!.status);assertNull(d.schedule("week")!!.approvedAt)
    val oldSchedule=d.schedule("week")!!;val oldLecture=d.lecture("lec")!!
    val oldAssignment=d.lectureAssignments("lec").single()
    assertEquals("Subject",oldLecture.subjectLabelSnapshot)
    assertEquals("Teacher",oldAssignment.teacherLabelSnapshot)
    svc.updateSubject("sub","teach","Renamed subject",true)
    svc.updateTeacher("teach","Renamed teacher")
    assertEquals(oldSchedule,d.schedule("week"));assertNull(d.schedule("week")!!.approvedAt)
    assertEquals(oldLecture,d.lecture("lec"))
    assertEquals(oldAssignment,d.lectureAssignments("lec").single())
    assertEquals(0,d.freezeLectureSubject("lec","week","Invalid"))
    assertEquals(0,d.freezeAssignmentLabels(oldAssignment.id,"lec","Invalid","Invalid"))
    // Exercise the new copy guard and approval on a genuinely migrated legacy projection.
    val draft=svc.reviseApproved("week")
    val copied=d.lectures(draft.id).single()
    assertNotEquals(oldLecture.id,copied.id)
    assertEquals(oldLecture.logicalId,copied.logicalId)
    assertNull(d.schedule(draft.id)!!.approvedAt)
    svc.approve(draft.id)
    assertNotNull(d.schedule(draft.id)!!.approvedAt)
    assertEquals("APPROVED",d.schedule(draft.id)!!.status)
    assertEquals("Renamed subject",d.lecture(copied.id)!!.subjectLabelSnapshot)
    assertEquals("Renamed teacher",d.lectureAssignments(copied.id).single().teacherLabelSnapshot)
    assertEquals(oldAssignment.roomId,d.lectureAssignments(copied.id).single().roomId)
    assertEquals("001",d.lectureAssignments(copied.id).single().roomLabelSnapshot)
    assertEquals(oldSchedule.copy(status="SUPERSEDED"),d.schedule("week"))
    assertNull(d.schedule("week")!!.approvedAt)
    assertEquals(oldLecture,d.lecture("lec"))
    assertEquals(oldAssignment,d.lectureAssignments("lec").single())
    assertEquals("sub",d.delegations("u").single().subjectId)
    val raw=b.openHelper.writableDatabase
    raw.query("SELECT sessionId,studentId,status FROM AttendanceRecords WHERE id='record'").use{assertTrue(it.moveToFirst());assertEquals("session",it.getString(0));assertEquals("st",it.getString(1));assertEquals("PRESENT",it.getString(2))}
    raw.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
    assertEquals(5,raw.version)
    assertEquals(StudentEligibility.GROUP_REGULAR,d.student("st")!!.enrollmentScope)
    assertEquals("s",d.student("st")!!.userId);assertEquals("bind",d.binding("u")!!.id)
    assertEquals(publicBefore,d.binding("u")!!.publicKey)
    assertTrue(d.audit("g",0).any{it.id=="audit"})
    if(version==4){
     val members=d.membershipHistory("sub")
     assertEquals(listOf(10L,20L),members.map{it.validFrom})
     assertEquals(20L,members.first().validUntil);assertNull(members.last().validUntil)
     assertEquals("batch",d.importBatches("g").single().id)
     assertEquals("st",d.importItems("batch").single().studentId)
    }else assertTrue(d.importBatches("g").isEmpty())
    assertEquals(publicBefore,DeviceIdentity().publicKey);assertTrue(DeviceIdentity.verify(publicBefore,message,key.sign(message)))
   }finally{b.close()}
  }finally{context.deleteDatabase(name)}
 }
 @Test fun freshDatabaseMirrorsLegacyWrites(){
  val b=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(b,DeviceIdentity());svc.createGroup("QA","Owner")
   val term=svc.createTerm("Term");val t=svc.addTeacher("Teacher");val sub=svc.addSubject(term.id,t.id,"Subject")
   assertEquals(t.id,b.dao().subjectTeachers(sub.id).single().teacherId)
   val week=java.time.LocalDate.of(2026,12,5);val s=svc.newSchedule(term.id,week,false)
   svc.putLecture(s.id,null,sub.id,week,480,540,"001","SCHEDULED")
   val l=svc.lectures(s.id).single();assertEquals("001",b.dao().lectureAssignments(l.id).single().roomLabelSnapshot)
   svc.putLecture(s.id,l.id,sub.id,week,480,540,"002","SCHEDULED")
   assertEquals("002",b.dao().lectureAssignments(l.id).single().roomLabelSnapshot)
  }finally{b.close()}
 }
}
