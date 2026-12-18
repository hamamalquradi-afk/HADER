package com.hader.attendance

import android.content.ContextWrapper
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendanceRosterCapacityAndroidTest {
 @Test fun closedSessionAndReportsRetainFiveHundredStudentsAfterReopen(){
  val context=InstrumentationRegistry.getInstrumentation().targetContext
  val nonce=UUID.randomUUID().toString()
  val name="qa-attendance500-$nonce.db"
  val alias="hader.qa.attendance500.$nonce"
  val root=File(context.noBackupFilesDir,"qa-attendance500-$nonce").apply{check(mkdir())}
  val pdf=File(root,"attendance.pdf")
  val isolated=object:ContextWrapper(context){override fun getNoBackupFilesDir()=root}
  val timings=linkedMapOf<String,Long>()
  fun <T> measured(label:String,action:()->T):T{
   val start=SystemClock.elapsedRealtime()
   return action().also{timings[label]=SystemClock.elapsedRealtime()-start}
  }
  fun <T> withDatabase(action:(HaderDatabase)->T):T{
   val db=HaderDatabase.openNamed(isolated,name)
   return try{action(db)}finally{db.close()}
  }
  try{
   val key=DeviceIdentity(alias)
   val zone=ZoneId.systemDefault()
   val day=Rules.week(LocalDate.now(zone))
   val clock=Clock.fixed(day.atTime(8,5).atZone(zone).toInstant(),zone)
   var lectureId=""
   var sessionId=""
   var ownerId=""
   val roster=(1..500).map{ImportRow("طالب تجريبي $it",it.toString().padStart(5,'0'))}
   val ids=roster.indices.map{(it+1).toString().padStart(5,'0')}.toSet()
   withDatabase{db->
    val svc=Administration(db,key,clock)
    ownerId=svc.createGroup("مجموعة تجريبية","مندوب تجريبي").id
    measured("import"){svc.importStudents(roster)}
    val term=svc.createTerm("فصل تجريبي")
    val teacher=svc.addTeacher("محاضر تجريبي")
    val subject=svc.addSubject(term.id,teacher.id,"مادة تجريبية")
    svc.setMembershipMode(subject.id,"ALL_GROUP")
    val schedule=svc.newSchedule(term.id,day,false)
    lectureId=svc.putLecture(schedule.id,null,subject.id,day,480,540,"قاعة تجريبية","SCHEDULED").id
    svc.approve(schedule.id)
    sessionId=measured("open"){svc.openAttendance(lectureId)}.id
    val students=svc.students().associateBy{it.universityId}
    for(id in listOf("00001","00500"))svc.markManualAttendance(sessionId,students.getValue(id).id)
    measured("close"){svc.closeAttendance(sessionId)}
    svc.reviseAttendance(sessionId,students.getValue("00250").id,AttendanceRules.EXCUSED,"عذر تجريبي")
   }
   withDatabase{db->
     val svc=Administration(db,key,clock)
     val view=measured("reopenAndView"){svc.attendanceView(lectureId)}
     val session=requireNotNull(view.session)
     assertEquals(sessionId,session.id)
     assertEquals(AttendanceRules.CLOSED,session.status)
     assertEquals(500,view.rows.size)
     assertEquals(ids,view.rows.map{it.student.universityId}.toSet())
     assertEquals(500,view.rows.map{it.record.id}.toSet().size)
     val report=measured("fullReport"){svc.attendanceReport(lectureId,ownerId,null,"")}
     assertEquals(500,report.rows.size)
     assertEquals(mapOf(AttendanceRules.PRESENT to 2,AttendanceRules.EXCUSED to 1,AttendanceRules.ABSENT to 497),
      report.rows.groupingBy{it.record.status}.eachCount())
     val filtered=measured("filteredReport"){svc.attendanceReport(lectureId,ownerId,AttendanceRules.EXCUSED,"00250")}
     assertEquals("00250",filtered.rows.single().student.universityId)
     measured("foreignKeyCheck"){db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use{assertFalse(it.moveToFirst())}}
     report
   }.also{report->
    val csv=measured("csv"){AttendanceReportExport.csv(report).toString(Charsets.UTF_8)}
    val rows=csv.lineSequence().filter(String::isNotBlank).toList()
    assertEquals(501,rows.size)
    assertTrue(rows.first().contains("الرقم الجامعي"))
    assertEquals(ids,rows.drop(1).map{it.split(',')[3].trim('"').removePrefix("'")}.toSet())
    measured("pdf"){pdf.writeBytes(AttendanceReportExport.pdf(report))}
    ParcelFileDescriptor.open(pdf,ParcelFileDescriptor.MODE_READ_ONLY).use{descriptor->
     // PdfRenderer owns the descriptor while rendering.
     PdfRenderer(descriptor.dup()).use{renderer->assertEquals(18,renderer.pageCount)}
    }
   }
   Log.i("HaderAttendanceQA",timings.entries.joinToString(" "){(phase,ms)->"${phase}_ms=$ms"})
  }finally{
   context.deleteDatabase(name)
   pdf.delete()
   root.delete()
   val keys=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
   keys.deleteEntry(alias)
   keys.deleteEntry("$alias.encryption")
  }
 }
}
