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
 @Test fun explicitSubjectMappingPreservesContextAndNamesWithoutIds(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.subjectmapping."+UUID.randomUUID()
  val db=Room.inMemoryDatabaseBuilder(c,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(db,DeviceIdentity(alias));val owner=svc.createGroup("QA","Owner")
   val term=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher")
   val subject=svc.addSubject(term.id,teacher.id,"Subject");svc.setMembershipMode(subject.id,"EXPLICIT")
   val raw="رمز التسجيل,اسم مسجل,grade\n00042,طالب اصطناعي,PRIVATE_GRADE\n,اسم دون رقم,PRIVATE_SIGNATURE\n00043,مستبعد,99"
   val d=svc.prepareSubjectMapping(subject.id,"CARRYOVER",raw.byteInputStream(),"csv")
   assertThrows(IllegalArgumentException::class.java){svc.projectSubjectMapping(d,StudentColumnMapping(1,2))}
   val p=svc.projectSubjectMapping(d,StudentColumnMapping(1,0))
   assertEquals(subject.id,p.subject.id);assertEquals(term.id,p.subject.termId)
   assertEquals(listOf("00042","","00043"),p.review.rows.map{it.number})
   assertTrue(svc.subjectCandidates(subject.id).isEmpty())
   assertEquals(2,svc.saveSubjectCandidates(p,setOf(2,3)))
   val rows=svc.subjectCandidates(subject.id).map{it.item}
   assertEquals(setOf(2,3),rows.map{it.sourceRow}.toSet())
   assertEquals("00042",rows.single{it.sourceRow==2}.candidateNumber)
   assertNull(rows.single{it.sourceRow==3}.candidateNumber)
   assertEquals(0,svc.studentCount())
   assertTrue(rows.all{it.subjectId==subject.id&&it.studentId==null&&it.userId==null})
   val out=java.io.ByteArrayOutputStream()
   java.util.zip.ZipInputStream(blankStudentXlsxTemplate().inputStream()).use{input->
    java.util.zip.ZipOutputStream(out).use{zip->
     while(true){
      val entry=input.nextEntry?:break;val bytes=input.readBytes()
      val edited=if(entry.name=="xl/worksheets/sheet1.xml")bytes.toString(Charsets.UTF_8)
       .replace("الاسم الكامل","رمز التسجيل").replace("الرقم الجامعي","اسم مسجل")
       .replace("</sheetData>","<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>00044</t></is></c><c r=\"B2\" t=\"inlineStr\"><is><t>طالب Excel</t></is></c></row></sheetData>").toByteArray() else bytes
      zip.putNextEntry(java.util.zip.ZipEntry(entry.name));zip.write(edited);zip.closeEntry();input.closeEntry()
     }
    }
   }
   val x=svc.prepareSubjectMapping(subject.id,"CARRYOVER",out.toByteArray().inputStream(),"xlsx")
   val mapped=svc.projectSubjectMapping(x,StudentColumnMapping(1,0))
   assertEquals("00044",mapped.review.rows.single().number)
   assertEquals(1,svc.saveSubjectCandidates(mapped,setOf(2)))
   assertEquals("00044",svc.subjectCandidates(subject.id,"00044").single().item.candidateNumber)
   assertEquals(0,svc.studentCount())
   assertEquals(2,db.dao().users(owner.groupId).size)
   svc.setMembershipMode(subject.id,"UNVERIFIED")
   assertThrows(IllegalArgumentException::class.java){svc.projectSubjectMapping(x,StudentColumnMapping(1,0))}
  }finally{db.close();java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}}
 }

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
   val next=svc.subjectCandidates(subject.id,"000499").single()
   val promotion=System.nanoTime()
   val restricted=svc.promoteSubjectCandidate(next,"مرشح 499","000499",true)
   val promotionMs=(System.nanoTime()-promotion)/1_000_000
   assertEquals(StudentEligibility.SUBJECT_ONLY,restricted.enrollmentScope)
   assertEquals(listOf(student.id),svc.regularStudents().map{it.id})
   assertEquals(498,svc.subjectCandidates(subject.id).size)
   val second=svc.addSubject(term.id,teacher.id,"Second");svc.setMembershipMode(second.id,"EXPLICIT")
   val q=svc.prepareSubjectCandidateReview(second.id,"CARRYOVER","name,university_id\nمرشح 499,000499".byteInputStream(),"csv")
   svc.saveSubjectCandidates(q,setOf(2))
   val linkSecond=System.nanoTime()
   svc.resolveSubjectCandidate(svc.subjectCandidates(second.id).single(),restricted.id,"000499",true)
   val secondMs=(System.nanoTime()-linkSecond)/1_000_000
   assertEquals(setOf(subject.id,second.id),svc.activeStudentSubjects(restricted.id).map{it.id}.toSet())
   assertEquals(initialUsers+1,db.dao().users(a.groupId).size)
   assertNull(db.dao().binding(restricted.userId))
   android.util.Log.i("HADER_QA","subject_scope500 promotion_ms=$promotionMs second_membership_ms=$secondMs")
  }finally{db.close();c.deleteDatabase(name);java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}}
 }
}
