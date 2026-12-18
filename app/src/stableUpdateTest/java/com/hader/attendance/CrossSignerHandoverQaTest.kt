package com.hader.attendance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Optional synthetic handover fixture for two *separate* disposable APK installations. */
@RunWith(AndroidJUnit4::class)
class CrossSignerHandoverQaTest {
 private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
 private val key get()=DeviceIdentity()
 private fun file(name:String)=File(c.filesDir,name)
 private fun put(name:String,value:String)=file(name).writeText(value,Charsets.UTF_8)
 private fun get(name:String)=file(name).readText(Charsets.UTF_8)
 private fun withDb(block:(HaderDatabase,Administration)->Unit){
  val db=HaderDatabase.open(c)
  try{block(db,Administration(db,key))}finally{db.close()}
 }

 @Test fun createSender(){
  assertFalse("Requires a disposable fresh installation",c.getDatabasePath("hader.db").exists())
  withDb{_,svc->
   val owner=svc.createGroup("Cross-signer QA group","Synthetic sender")
   val student=svc.addStudent("Synthetic roster student","00632")
   val term=svc.createTerm("Synthetic QA term")
   val teacher=svc.addTeacher("Synthetic teacher")
   val subject=svc.addSubject(term.id,teacher.id,"Synthetic QA subject")
   val week=Rules.week(LocalDate.now())
   val schedule=svc.newSchedule(term.id,week,false)
   svc.putLecture(schedule.id,null,subject.id,week,480,540,"QA room","SCHEDULED")
   svc.approve(schedule.id)
   val lecture=svc.lectures(schedule.id).single()
   val deputy=svc.createDeputy("Synthetic recipient",setOf("STUDENTS"))
   val request=svc.issueDeviceLink(deputy.id,false)
   put("qa-request",request)
   put("qa-expected",JSONObject().apply{
    put("owner",owner.id);put("group",owner.groupId);put("student",student.id)
    put("recipient",deputy.id);put("fingerprint",svc.ownerFingerprint())
    put("schedule",schedule.id);put("term",term.id);put("lecture",lecture.id)
    put("senderKey",key.publicKey)
   }.toString())
  }
 }

 @Test fun proveRecipient(){
  assertFalse("Requires a separate fresh installation",c.getDatabasePath("hader.db").exists())
  withDb{_,svc->
   assertNull(svc.actor())
   put("qa-proof",svc.proof(get("qa-request")))
  }
 }

 @Test fun issueGrantAndOffer(){
  val expected=JSONObject(get("qa-expected"))
  withDb{_,svc->
   val deputy=expected.getString("recipient")
   put("qa-grant",svc.approveDeviceLink(deputy,get("qa-proof"),false))
   put("qa-offer",svc.pendingTransfer(deputy).signedOffer)
   assertEquals(expected.getString("owner"),svc.actor()?.id)
  }
 }

 @Test fun acceptGrantAndOffer(){
  val expected=JSONObject(get("qa-expected"))
  assertNotEquals(expected.getString("senderKey"),key.publicKey)
  withDb{_,svc->
   val request=get("qa-request")
   val recipient=svc.acceptGrant(get("qa-grant"),request.split("|")[2],expected.getString("fingerprint"),request)
   assertEquals(expected.getString("recipient"),recipient.id)
   assertEquals(Rules.DEPUTY,recipient.role)
   put("qa-acceptance",svc.signTransferAcceptance(get("qa-offer"),prepareRecipient=true))
  }
 }

 @Test fun prepareSnapshot(){
  val expected=JSONObject(get("qa-expected"))
  withDb{_,svc->
   val acceptance=get("qa-acceptance")
   svc.verifyTransferAcceptance(acceptance)
   svc.exportOwnershipSnapshot(c,acceptance,expected.getString("owner")){file("qa-prepared").writeBytes(it)}
   assertFalse(svc.isCommittedOwnershipSender())
   assertEquals(expected.getString("owner"),svc.actor()?.id)
   assertEquals(expected.getString("student"),svc.students().single().id)
  }
 }

 @Test fun holdAndSignReceipt(){
  val expected=JSONObject(get("qa-expected"))
  val original=HaderDatabase.selectedName(c)
  withDb{_,svc->
   val accept=get("qa-acceptance")
   val prepared=file("qa-prepared").readBytes()
   val recipient=expected.getString("recipient")
   assertThrows(IllegalArgumentException::class.java){
    svc.stageOwnershipSnapshot(c,prepared.copyOf(prepared.size-1),accept,recipient,guardedReceipt=true)
   }
   assertEquals(Rules.DEPUTY,svc.actor()?.role)
   assertEquals(original,HaderDatabase.selectedName(c))
   val receipt=svc.stageOwnershipSnapshot(c,prepared,accept,recipient,guardedReceipt=true)
   assertNotNull(OwnershipSnapshotReceipt.parse(receipt)?.guardedSignature)
   assertEquals(Rules.DEPUTY,svc.actor()?.role)
   assertEquals(original,HaderDatabase.selectedName(c))
   put("qa-receipt",receipt)
  }
 }

 @Test fun finalizeSender(){
  val owner=JSONObject(get("qa-expected")).getString("owner")
  withDb{_,svc->
   val acceptance=get("qa-acceptance")
   val receipt=get("qa-receipt")
   svc.stageOwnershipActivation(c,acceptance,receipt,owner,requireGuardedReceipt=true)
   assertEquals(owner,svc.actor()?.id)
   val document=svc.finalizeOwnershipSenderFile(c,acceptance,receipt,owner)
   file("qa-finalization").writeBytes(document)
   assertEquals(owner,svc.committedOwnershipSenderId())
   assertArrayEquals(document,svc.reexportCommittedOwnershipFile(c,acceptance,receipt,owner))
  }
 }

 @Test fun stageFinalizationWithoutSelecting(){
  val recipient=JSONObject(get("qa-expected")).getString("recipient")
  val original=HaderDatabase.selectedName(c)
  withDb{_,svc->
   val proof=get("qa-acceptance")
   val bytes=file("qa-finalization").readBytes()
   assertThrows(IllegalArgumentException::class.java){
    svc.stageCommittedOwnershipFile(c,proof,(bytes+byteArrayOf(0)).inputStream(),recipient)
   }
   assertEquals(original,HaderDatabase.selectedName(c))
   assertEquals(Rules.DEPUTY,svc.actor()?.role)
   svc.stageCommittedOwnershipFile(c,proof,bytes.inputStream(),recipient)
   assertEquals(original,HaderDatabase.selectedName(c))
  }
  put("qa-original-db",original)
 }

 @Test fun reopenRecipientAndVerify(){
  val expected=JSONObject(get("qa-expected"))
  withDb{db,svc->
   val owner=requireNotNull(svc.actor())
   assertEquals(expected.getString("recipient"),owner.id)
   assertEquals(expected.getString("group"),owner.groupId)
   assertEquals(Rules.OWNER,owner.role)
   assertNotEquals(get("qa-original-db"),HaderDatabase.selectedName(c))
   assertEquals(expected.getString("student"),svc.students().single().id)
   assertEquals("00632",svc.students().single().universityId)
   assertEquals(expected.getString("schedule"),svc.schedules(expected.getString("term")).single().id)
   assertEquals(expected.getString("lecture"),svc.lectures(expected.getString("schedule")).single().id)
   assertFalse(db.dao().user(expected.getString("owner"))!!.active)
   db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
   db.openHelper.readableDatabase.query("PRAGMA integrity_check").use{assertTrue(it.moveToFirst());assertEquals("ok",it.getString(0))}
  }
 }
}
