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
  assertEquals(3,db.openHelper.readableDatabase.version)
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
 @Test fun seed(){
  assertEquals(1,versionCode(context))
  assertFalse("Must start from a fresh emulator, not user data",context.getDatabasePath("hader.db").exists())
  assertFalse(snapshotFile.exists())
  val key=DeviceIdentity()
  val db=HaderDatabase.open(context)
  try{
   val svc=Administration(db,key)
   svc.createGroup("HADER QA synthetic group","QA owner")
   svc.addStudent("طالب اصطناعي أول","00001")
   svc.addStudent("Synthetic student two","00002")
   val teacher=svc.addTeacher("QA teacher");val term=svc.createTerm("QA term")
   val subject=svc.addSubject(term.id,teacher.id,"QA subject")
   val week=Rules.week(LocalDate.now())
   val schedule=svc.newSchedule(term.id,week,false)
   svc.putLecture(schedule.id,null,subject.id,week,480,540,"QA room","SCHEDULED")
   svc.approve(schedule.id)
   svc.createDeputy("QA deputy",setOf("STUDENTS","SCHEDULES"))
   val expected=snapshot(db,svc,key)
   val challenge=DeviceIdentity.nonce()
   expected.put("challenge",challenge);expected.put("proof",key.sign(challenge))
   snapshotFile.writeText(expected.toString(),Charsets.UTF_8)
  }finally{db.close()}
 }
 @Test fun verify(){
  assertEquals(2,versionCode(context))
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
  }finally{db.close()}
 }
}
