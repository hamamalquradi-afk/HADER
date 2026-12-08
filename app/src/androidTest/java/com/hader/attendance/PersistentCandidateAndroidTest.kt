package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PersistentCandidateAndroidTest{
 @Test fun fiveHundredCandidatesPersistAcrossDatabaseReopenAndMeasureOperations(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.candidates."+UUID.randomUUID()
  val name=alias+".db"
  fun open()=Room.databaseBuilder(c,HaderDatabase::class.java,name).addCallback(SchemaFour.CALLBACK).build()
  var db=open()
  try{
   var svc=Administration(db,DeviceIdentity(alias))
   val owner=svc.createGroup("Synthetic group","Synthetic owner")
   val csv=buildString{
    append("name,university_id,grade\n")
    for(i in 1..500)append("مرشح اصطناعي "+i+","+(if(i==1)"" else i.toString().padStart(6,'0'))+",PRIVATE_GRADE\n")
   }
   val p=svc.prepareStudentReview(csv.byteInputStream(),"csv")
   val start=System.nanoTime()
   assertEquals(CandidateSaveResult(0,500),svc.saveUnresolvedCandidates(p,p.rows.map{it.sourceRow}.toSet()))
   val saveMs=(System.nanoTime()-start)/1_000_000
   assertEquals(0,svc.studentCount());assertEquals(1,db.dao().users(owner.groupId).size)
   db.close()
   val reopen=System.nanoTime();db=open();svc=Administration(db,DeviceIdentity(alias))
   val found=svc.unresolvedCandidates()
   val reopenMs=(System.nanoTime()-reopen)/1_000_000
   assertEquals(500,found.size);assertEquals(owner.id,svc.actor()?.id);assertEquals(0,svc.studentCount())
   val search=System.nanoTime()
   val target=svc.unresolvedCandidates("٠٠٠٥٠٠").single()
   val retrieveMs=(System.nanoTime()-search)/1_000_000
   assertEquals("000500",target.item.candidateNumber);assertEquals("مرشح اصطناعي 500",target.item.candidateName)
   val promote=System.nanoTime()
   val student=svc.promoteUnresolvedCandidate(target,requireNotNull(target.item.candidateName),"000500",true)
   val promotionMs=(System.nanoTime()-promote)/1_000_000
   assertEquals(1,svc.studentCount());assertEquals("000500",student.universityId);assertFalse(svc.bindingStatus(student.userId))
   assertEquals(499,svc.unresolvedCandidates().size)
   db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
   android.util.Log.i("HADER_QA","candidate500 save_ms=$saveMs reopen_retrieve_ms=$reopenMs search_ms=$retrieveMs promotion_ms=$promotionMs")
  }finally{
   db.close();c.deleteDatabase(name)
   java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}
  }
 }
}
