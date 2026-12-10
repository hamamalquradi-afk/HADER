package com.hader.attendance

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

internal fun renderStudentQaPdf(file:File):Bitmap {
 ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use{fd->
  // PdfRenderer owns the descriptor, so give it an independent duplicate.
  PdfRenderer(ParcelFileDescriptor.dup(fd.fileDescriptor)).use{renderer->
   assertEquals(1,renderer.pageCount)
   renderer.openPage(0).use{page->
    assertEquals(595,page.width);assertEquals(842,page.height)
    val bitmap=Bitmap.createBitmap(page.width,page.height,Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)
    page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
    return bitmap
   }
  }
 }
}
internal fun assertStudentQaPdfLayout(bitmap:Bitmap){
 fun ink(x0:Int,y0:Int,x1:Int,y1:Int):Int {
  var count=0
  for(y in y0 until y1)for(x in x0 until x1)if(Color.red(bitmap.getPixel(x,y))<128)count++
  return count
 }
 // Arabic title/instructions are right aligned; headings are inside distinct RTL columns.
 assertTrue(ink(260,36,559,70)>100)
 assertTrue(ink(300,78,559,100)>50)
 assertTrue(ink(300,103,559,125)>50)
 assertTrue(ink(300,151,547,174)>40)
 assertTrue(ink(48,151,206,174)>40)
 // The table has empty writable row interiors, not hidden or prefilled data.
 for(i in 0 until 20){
  val y=177+i*29
  assertEquals(0,ink(42,y+3,212,y+25))
  assertEquals(0,ink(224,y+3,553,y+25))
 }
 assertTrue(ink(36,143,559,145)>250)
}

@RunWith(AndroidJUnit4::class)
class StudentPdfTemplateAndroidTest {
 @Test fun blankArabicPdfRendersA4AndContainsNoAccountData(){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val alias="hader.qa.pdf."+UUID.randomUUID()
  val db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).addCallback(SchemaFour.CALLBACK).build()
  val fixed=File(context.cacheDir,alias+"-fixed.pdf")
  val exported=File(context.cacheDir,alias+"-export.pdf")
  try{
   val svc=Administration(db,DeviceIdentity(alias))
   val owner=svc.createGroup("Synthetic private group","Synthetic private owner")
   svc.addStudent("طالب اصطناعي خاص","0004255")
   val before=Triple(svc.students(),svc.importHistory(),svc.auditLogs())
   val scope=svc.studentCsvTemplateScope(owner.id)
   val bytes=svc.studentCsvTemplateBytes(scope,StudentTemplateFormat.PDF)
   assertTrue(bytes.size in 1024..1000000)
   assertTrue(bytes.copyOfRange(0,5).contentEquals("%PDF-".toByteArray(Charsets.US_ASCII)))
   assertFalse(bytes.toString(Charsets.ISO_8859_1).contains("0004255"))
   fixed.writeBytes(blankStudentPdfTemplate())
   writeVerifiedStudentPdf(bytes,{exported.outputStream()},{exported.inputStream()})
   assertArrayEquals(bytes,exported.readBytes())
   val a=renderStudentQaPdf(fixed);val b=renderStudentQaPdf(exported)
   try{assertStudentQaPdfLayout(b);assertTrue(a.sameAs(b))}finally{a.recycle();b.recycle()}
   assertEquals(before,Triple(svc.students(),svc.importHistory(),svc.auditLogs()))
  }finally{
   fixed.delete();exported.delete();db.close()
   KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias);deleteEntry("$alias.encryption")}
  }
 }
}
