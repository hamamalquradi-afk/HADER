package com.hader.attendance

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import java.io.ByteArrayOutputStream

internal data class AttendanceReport(val subject:String,val date:String,val rows:List<AttendanceEntry>)

internal fun attendanceStatusLabel(status:String)=when(status){
 AttendanceRules.PRESENT->"حاضر"
 AttendanceRules.LATE->"متأخر"
 AttendanceRules.ABSENT->"غائب"
 AttendanceRules.EXCUSED->"غياب بعذر"
 else->"لم يسجل بعد"
}

internal object AttendanceReportExport {
 fun csv(report:AttendanceReport):ByteArray {
  // Keep identifiers as text and neutralize spreadsheet formulas from imported fields.
  fun cell(value:String,identifier:Boolean=false):String {
   val guarded=if(identifier||value.trimStart().firstOrNull() in listOf('=','+','-','@'))"'"+value else value
   return "\""+guarded.replace("\"","\"\"")+"\""
  }
  val body=buildString{
   append("\uFEFF")
   append(listOf("المادة","التاريخ","الاسم","الرقم الجامعي","الحالة").joinToString(","){cell(it)})
   append("\r\n")
   for((student,record) in report.rows){
    append(listOf(cell(report.subject),cell(report.date),cell(student.name),cell(student.universityId,true),cell(attendanceStatusLabel(record.status))).joinToString(","))
    append("\r\n")
   }
  }
  return body.toByteArray(Charsets.UTF_8)
 }

 fun pdf(report:AttendanceReport):ByteArray {
  val output=ByteArrayOutputStream()
  val document=PdfDocument()
  val pages=report.rows.chunked(28).ifEmpty{listOf(emptyList())}
  try{
   for((number,rows) in pages.withIndex()){
    val page=document.startPage(PdfDocument.PageInfo.Builder(STUDENT_PDF_WIDTH,STUDENT_PDF_HEIGHT,number+1).create())
    val canvas=page.canvas
    try{
     canvas.drawColor(Color.WHITE)
     fun field(value:String,x:Int,y:Int,width:Int,size:Float){
      val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;textSize=size}
      val layout=StaticLayout.Builder.obtain(value,0,value.length,paint,width)
       .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL).setAlignment(Layout.Alignment.ALIGN_OPPOSITE.takeIf{x<140}?:Layout.Alignment.ALIGN_NORMAL)
       .setEllipsize(TextUtils.TruncateAt.END).setMaxLines(1).build()
      canvas.save()
      canvas.translate(x.toFloat(),y.toFloat());layout.draw(canvas);canvas.restore()
     }
     field("حاضر | تقرير حضور "+report.subject,35,25,525,21f)
     field(report.date+" • "+(number+1)+" / "+pages.size,35,59,525,13f)
     field("الاسم",250,88,310,14f)
     field("الرقم الجامعي",135,88,110,14f)
     field("الحالة",35,88,90,14f)
     for((i,row) in rows.withIndex()){
      val top=117+i*24
      field(row.student.name,250,top,310,13f)
      field(row.student.universityId,135,top,110,12f)
      field(attendanceStatusLabel(row.record.status),35,top,90,12f)
     }
    }finally{document.finishPage(page)}
   }
   document.writeTo(output)
  }finally{document.close()}
  return output.toByteArray()
 }
}
