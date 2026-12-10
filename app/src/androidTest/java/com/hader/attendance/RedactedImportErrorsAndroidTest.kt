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
class RedactedImportErrorsAndroidTest{
 @Test fun authorizedStudentAndCatalogErrorsAreReadOnlyAndStaleScopesFail(){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.errors."+UUID.randomUUID()
  val strangerAlias=alias+".stranger"
  val db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  try{
   val svc=Administration(db,DeviceIdentity(alias))
   val owner=svc.createGroup("Synthetic group","Synthetic owner")
   val students=svc.prepareStudentReview("name,university_id,grade\nPRIVATE_NAME,00042,PRIVATE_GRADE\nPRIVATE_OTHER,00042,PRIVATE_GRADE\n".byteInputStream(),"csv")
   val studentPreview=ImportErrorPreview.Students(students)
   val catalog=svc.prepareCatalogReview("teacher\nPRIVATE_TEACHER\nPRIVATE_TEACHER\n".byteInputStream(),"csv",DraftKind.TEACHERS)
   val catalogPreview=ImportErrorPreview.Catalog(catalog)
   val before=Triple(svc.students(),svc.importHistory(),svc.auditLogs())
   val a=svc.redactedImportErrors(studentPreview).toString(Charsets.UTF_8)
   val b=svc.redactedImportErrors(catalogPreview).toString(Charsets.UTF_8)
   assertTrue(a.contains("duplicate_id"));assertTrue(b.contains("duplicate_teacher"))
   for(s in listOf(a,b)){assertFalse(s.contains("PRIVATE_"));assertFalse(s.contains("00042"))}
   assertEquals(before,Triple(svc.students(),svc.importHistory(),svc.auditLogs()))
   assertThrows(IllegalArgumentException::class.java){
    svc.redactedImportErrors(ImportErrorPreview.Students(students.copy(scope=ImportScope(owner.id,"stale"))))
   }
   val stranger=Administration(db,DeviceIdentity(strangerAlias))
   assertThrows(IllegalArgumentException::class.java){stranger.redactedImportErrors(studentPreview)}
   assertThrows(IllegalArgumentException::class.java){stranger.redactedImportErrors(catalogPreview)}
   svc.addStudent("Synthetic new","00042")
   assertThrows(IllegalArgumentException::class.java){svc.redactedImportErrors(studentPreview)}
   svc.addTeacher("Synthetic new teacher")
   assertThrows(IllegalArgumentException::class.java){svc.redactedImportErrors(catalogPreview)}
  }finally{
   db.close()
   KeyStore.getInstance("AndroidKeyStore").apply{
    load(null);for(key in listOf(alias,strangerAlias)){deleteEntry(key);deleteEntry("$key.encryption")}
   }
  }
 }
}
