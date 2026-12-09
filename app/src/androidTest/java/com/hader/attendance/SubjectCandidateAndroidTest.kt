package com.hader.attendance
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubjectCandidateAndroidTest{
 @Test fun subjectContextPersistsAcrossReopenAndMeasures500Rows(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.subjectcandidate."+UUID.randomUUID()
  val name=alias+".db"
  fun open()=Room.databaseBuilder(c,HaderDatabase::class.java,name).addCallback(SchemaFour.CALLBACK).build()
  var db=open()
  try{
   var svc=Administration(db,DeviceIdentity(alias))
   val a=svc.createGroup("Synthetic group","Synthetic owner")
   val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
   val subject=svc.addSubject(term.id,teacher.id,"Subject");svc.setMembershipMode(subject.id,"EXPLICIT")
   val student=svc.addStudent("طالب معروف","000500")
   val initialUsers=db.dao().users(a.groupId).size
   val csv=buildString{append("name,university_id\n");for(i in 1..500)append("مرشح "+i+","+i.toString().padStart(6,'0')+"\n")}
   val start=System.nanoTime()
   val p=svc.prepareSubjectCandidateReview(subject.id,"CARRYOVER",csv.byteInputStream(),"csv")
   val previewMs=(System.nanoTime()-start)/1_000_000
   val save=System.nanoTime()
   assertEquals(500,svc.saveSubjectCandidates(p,p.review.rows.map{it.sourceRow}.toSet()))
   val saveMs=(System.nanoTime()-save)/1_000_000
   assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(p,setOf(2))}
   val dupe=System.nanoTime()
   val duplicate=svc.prepareSubjectCandidateReview(subject.id,"REGULAR","name,university_id\nاسم آخر,٠٠٠٥٠٠".byteInputStream(),"csv")
   assertThrows(IllegalArgumentException::class.java){svc.saveSubjectCandidates(duplicate,setOf(2))}
   val duplicateMs=(System.nanoTime()-dupe)/1_000_000
   assertEquals(1,svc.studentCount());assertTrue(svc.subjectMembers(subject.id).isEmpty())
   db.close();val reopen=System.nanoTime();db=open();svc=Administration(db,DeviceIdentity(alias))
   val retrieved=svc.subjectCandidates(subject.id)
   val reopenMs=(System.nanoTime()-reopen)/1_000_000
   assertEquals(500,retrieved.size)
   assertTrue(retrieved.all{it.scope.groupId==a.groupId&&it.subject.termId==term.id&&it.item.subjectId==subject.id&&it.type=="CARRYOVER"})
   val target=svc.subjectCandidates(subject.id,"٠٠٠٥٠٠").single()
   val link=System.nanoTime()
   svc.resolveSubjectCandidate(target,student.id,"000500",true)
   val linkMs=(System.nanoTime()-link)/1_000_000
   assertEquals(499,svc.subjectCandidates(subject.id).size);assertEquals(1,svc.studentCount())
   assertEquals(initialUsers,db.dao().users(a.groupId).size)
   assertEquals(listOf(student.id to "CARRYOVER"),svc.subjectMembers(subject.id).map{it.first.id to it.second})
   db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}
   android.util.Log.i("HADER_QA","subject500 preview_ms=$previewMs save_ms=$saveMs duplicate_ms=$duplicateMs reopen_ms=$reopenMs link_ms=$linkMs")
  }finally{db.close();c.deleteDatabase(name);java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}}
 }
}
