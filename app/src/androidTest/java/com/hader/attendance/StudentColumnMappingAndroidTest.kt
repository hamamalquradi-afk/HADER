package com.hader.attendance

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentColumnMappingAndroidTest{
 @Test fun explicitMappingRechecksScopeAndNameOnlyCannotCommit(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.mapping."+UUID.randomUUID()
  val other=alias+".other"
  val db=Room.inMemoryDatabaseBuilder(c,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(db,DeviceIdentity(alias))
   val owner=svc.createGroup("Synthetic group","Synthetic owner")
   val unauth=Administration(db,DeviceIdentity(other))
   val csv="اسم مسجل\nطالب اصطناعي"
   val before=svc.auditLogs()
   assertThrows(IllegalArgumentException::class.java){unauth.prepareStudentMapping(csv.byteInputStream(),"csv")}
   val draft=svc.prepareStudentMapping(csv.byteInputStream(),"csv")
   assertEquals(ImportScope(owner.id,owner.groupId),draft.scope)
   assertThrows(IllegalArgumentException::class.java){unauth.projectStudentMapping(draft,StudentColumnMapping(0,null))}
   val review=svc.projectStudentMapping(draft,StudentColumnMapping(0,null))
   assertThrows(IllegalArgumentException::class.java){svc.commitStudentReview(review.toggle(2))}
   assertEquals(0,svc.studentCount());assertTrue(svc.importHistory().isEmpty());assertEquals(before,svc.auditLogs())
   val fixed=review.edit(2,"طالب اصطناعي","00042").toggle(2)
   assertEquals(1,svc.commitStudentReview(fixed))
   assertEquals("00042",svc.students().single().universityId)
   assertEquals("structured-mapped-v1",svc.importHistory().single().profileVersion)
  }finally{
   db.close()
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);for(k in listOf(alias,other)){deleteEntry(k);deleteEntry("$k.encryption")}}
  }
 }
}
