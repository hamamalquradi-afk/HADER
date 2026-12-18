package com.hader.attendance

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** Compiled into the instrumentation APK only on explicit STABLE-TEST CI.
 *  Runs against two separately built and signed app APKs, never user data.
 */
@RunWith(AndroidJUnit4::class)
class StableUpdateQaTest {
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 private val snapshotFile get()=File(context.filesDir,"hader-stable-update-qa.json")
 @Suppress("DEPRECATION")
 private fun versionCode(c:Context)=c.packageManager.getPackageInfo(c.packageName,0).versionCode
 private fun integrity(db:HaderDatabase) {
  db.openHelper.readableDatabase.query("PRAGMA integrity_check").use{c->assertTrue(c.moveToFirst());assertEquals("ok",c.getString(0))}
  db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use{c->assertFalse(c.moveToFirst())}
  assertEquals(5,db.openHelper.readableDatabase.version)
 }
 private fun snapshot(db:HaderDatabase,svc:Administration,key:DeviceIdentity):JSONObject {
  val owner=requireNotNull(svc.actor())
  assertEquals(Rules.OWNER,owner.role)
  assertEquals("HADER QA synthetic group",svc.groupName())
  val d=db.dao()
  val binding=requireNotNull(d.binding(owner.id))
  assertTrue(binding.active);assertEquals(key.publicKey,binding.publicKey)
  val students=svc.students()
  assertEquals(setOf("00001","00002"),students.map{it.universityId}.toSet())
  assertTrue(students.all{it.enrollmentScope==StudentEligibility.GROUP_REGULAR})
  val teacher=svc.teachers().single()
  val term=svc.terms().single()
  val subject=svc.subjects(term.id).single()
  val schedule=svc.schedules(term.id).single()
  val lecture=svc.lectures(schedule.id).single()
  assertEquals("APPROVED",schedule.status);assertEquals("SCHEDULED",lecture.status)
  val deputy=svc.admins().single()
  val grants=d.delegations(deputy.id)
  assertEquals(setOf("STUDENTS","SCHEDULES"),grants.map{it.permissionId}.toSet())
  assertTrue(grants.all{it.active&&it.subjectId==null})
  val logs=svc.auditLogs()
  assertTrue(logs.any{it.operation=="APPROVE_SCHEDULE"})
  assertTrue(logs.any{it.operation=="GRANT_DEPUTY"})
  integrity(db)
  return JSONObject().apply{
   put("owner",owner.id);put("group",owner.groupId);put("ownerName",owner.name)
   put("signKey",key.publicKey);put("encryptionKey",key.encryptionKey);put("binding",binding.id);put("bindingRevision",binding.revision)
   put("students",students.sortedBy{it.universityId}.joinToString("|"){it.id+":"+it.userId+":"+it.universityId+":"+it.name+":"+it.active})
   put("teacher",teacher.id);put("term",term.id);put("subject",subject.id)
   put("schedule",schedule.id);put("lecture",lecture.id);put("logicalLecture",lecture.logicalId)
   put("lectureData",listOf(lecture.teacherId,lecture.subjectId,lecture.date,lecture.startMinute.toString(),lecture.endMinute.toString(),lecture.room,lecture.status).joinToString("|"))
   put("deputy",deputy.id);put("grants",grants.map{it.id+":"+it.permissionId}.sorted().joinToString("|"))
   put("audit",logs.map{it.id+":"+it.operation+":"+it.targetId}.sorted().joinToString("|"))
  }
 }
 @Test fun verify(){assertEquals(4,versionCode(context));verifyRetained()}
 @Test fun verifyIntermediate(){assertEquals(3,versionCode(context));verifyRetained()}
 private fun verifyRetained(){
  assertTrue("Private seed must survive install -r",snapshotFile.isFile)
  val expected=JSONObject(snapshotFile.readText(Charsets.UTF_8))
  val key=DeviceIdentity()
  val db=HaderDatabase.open(context)
  try{
   val svc=Administration(db,key)
   val actual=snapshot(db,svc,key)
   actual.keys().forEach{n->assertEquals("Retained "+n,expected.get(n).toString(),actual.get(n).toString())}
   assertTrue(DeviceIdentity.verify(key.publicKey,expected.getString("challenge"),expected.getString("proof")))
   val fresh=DeviceIdentity.nonce()
   assertTrue(DeviceIdentity.verify(expected.getString("signKey"),fresh,key.sign(fresh)))
   val encrypted=DeviceIdentity.encryptGrant(key.publicKey,key.publicKey,key.encryptionKey,"QA update proof").split("|")
   assertEquals("QA update proof",key.decryptGrant(key.publicKey,encrypted[2],encrypted[3],encrypted[4]))
   assertEquals(2,svc.students().size)
   val d=db.dao()
   val subjectId=expected.getString("subject");val lectureId=expected.getString("lecture")
   assertEquals("UNVERIFIED",d.subject(subjectId)!!.membershipMode)
   assertEquals("LEGACY_UNKNOWN",d.subjectTeachers(subjectId).single().origin)
   assertEquals(d.lecture(lectureId)!!.teacherId,d.lectureAssignments(lectureId).single().teacherId)
   assertEquals("QA room",d.lectureAssignments(lectureId).single().roomLabelSnapshot)
   assertNull("Historical V0.2.0 did not record approval time",d.schedule(expected.getString("schedule"))!!.approvedAt)
   assertEquals(d.subject(subjectId)!!.name,d.lecture(lectureId)!!.subjectLabelSnapshot)
   val historicalTeacher=d.teacher(d.lecture(lectureId)!!.teacherId)!!
   assertEquals(historicalTeacher.name,d.lectureAssignments(lectureId).single().teacherLabelSnapshot)
   db.openHelper.readableDatabase.query("SELECT s.lectureId,r.studentId,r.status FROM AttendanceRecords r JOIN AttendanceSessions s ON s.id=r.sessionId WHERE r.id='qa-history-record' AND s.id='qa-history-session'").use{c->
    assertTrue(c.moveToFirst());assertEquals(lectureId,c.getString(0));assertEquals(svc.students().first{it.universityId=="00001"}.id,c.getString(1));assertEquals("PRESENT",c.getString(2));assertFalse(c.moveToNext())
   }
   assertTrue(d.importBatches(expected.getString("group")).isEmpty())
  }finally{db.close()}
 }

 /** Tests a rejected, unrelated signer only on a disposable, initially empty application. */
 @Test fun seedMismatchFixture(){
  assertFalse("Use a fresh test installation",context.getDatabasePath("hader.db").exists())
  val marker=File(context.filesDir,"hader-signature-mismatch-qa.json")
  assertFalse(marker.exists())
  val key=DeviceIdentity()
  val db=HaderDatabase.open(context)
  try{
   val svc=Administration(db,key)
   val actor=svc.createGroup("HADER synthetic signing check","QA owner")
   val student=svc.addStudent("QA retained student","00061")
   val challenge=DeviceIdentity.nonce()
   val wrapped=DeviceIdentity.encryptGrant(key.publicKey,key.publicKey,key.encryptionKey,"QA signing identity").split("|")
   integrity(db)
   marker.writeText(JSONObject().apply{
    put("version",versionCode(context));put("owner",actor.id);put("group",actor.groupId)
    put("student",student.id);put("publicKey",key.publicKey);put("encryptionKey",key.encryptionKey)
    put("challenge",challenge);put("proof",key.sign(challenge))
    put("wrappedKey",wrapped[2]);put("iv",wrapped[3]);put("encrypted",wrapped[4])
   }.toString(),Charsets.UTF_8)
  }finally{db.close()}
 }

 @Test fun verifyMismatchFixture(){
  val marker=File(context.filesDir,"hader-signature-mismatch-qa.json")
  assertTrue("The original private seed must survive the rejected update",marker.isFile)
  val expected=JSONObject(marker.readText(Charsets.UTF_8))
  val key=DeviceIdentity()
  assertEquals(expected.getInt("version"),versionCode(context))
  assertEquals(expected.getString("publicKey"),key.publicKey)
  assertEquals(expected.getString("encryptionKey"),key.encryptionKey)
  assertTrue(DeviceIdentity.verify(key.publicKey,expected.getString("challenge"),expected.getString("proof")))
  val fresh=DeviceIdentity.nonce()
  assertTrue(DeviceIdentity.verify(expected.getString("publicKey"),fresh,key.sign(fresh)))
  assertEquals("QA signing identity",key.decryptGrant(key.publicKey,expected.getString("wrappedKey"),expected.getString("iv"),expected.getString("encrypted")))
  val db=HaderDatabase.open(context)
  try{
   val svc=Administration(db,key)
   val actor=requireNotNull(svc.actor())
   val student=svc.students().single()
   assertEquals(Rules.OWNER,actor.role)
   assertEquals(expected.getString("owner"),actor.id)
   assertEquals(expected.getString("group"),actor.groupId)
   assertEquals(expected.getString("student"),student.id)
   assertEquals("00061",student.universityId)
   integrity(db)
  }finally{db.close()}
 }

}
