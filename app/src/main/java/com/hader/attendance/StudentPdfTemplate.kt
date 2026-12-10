package com.hader.attendance

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.ByteArrayOutputStream

internal const val STUDENT_PDF_WIDTH=595
internal const val STUDENT_PDF_HEIGHT=842

/** Fixed printable reference only. No user, database, source file or account fields. */
internal fun blankStudentPdfTemplate():ByteArray {
 val output=ByteArrayOutputStream()
 val document=PdfDocument()
 try{
  val page=document.startPage(PdfDocument.PageInfo.Builder(STUDENT_PDF_WIDTH,STUDENT_PDF_HEIGHT,1).create())
  try{
   val c=page.canvas
   c.drawColor(Color.WHITE)
   fun text(value:String,left:Int,top:Int,width:Int,size:Float,bold:Boolean=false){
    val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
     color=Color.BLACK;textSize=size
     typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL)
    }
    val layout=StaticLayout.Builder.obtain(value,0,value.length,paint,width)
     .setTextDirection(TextDirectionHeuristics.RTL)
     .setAlignment(Layout.Alignment.ALIGN_NORMAL)
     .setIncludePad(true).build()
    check(layout.lineCount==1){"تعذر تنسيق نص القالب"}
    c.save()
    c.translate(left.toFloat(),top.toFloat())
    layout.draw(c)
    c.restore()
   }
   val left=36;val right=559;val split=218
   text("حاضر | قالب تسجيل الطلاب",left,36,right-left,24f,true)
   text("اكتب الاسم الكامل والرقم الجامعي الصحيح بخط واضح.",left,78,right-left,14f)
   text("حافظ على الأصفار في بداية الرقم الجامعي ولا تكرر الأرقام.",left,103,right-left,13f)
   val line=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.BLACK;style=Paint.Style.STROKE;strokeWidth=0.8f}
   val top=143;val header=34;val rowHeight=29;val rows=20
   val bottom=top+header+rows*rowHeight
   c.drawRect(left.toFloat(),top.toFloat(),right.toFloat(),bottom.toFloat(),line)
   c.drawLine(split.toFloat(),top.toFloat(),split.toFloat(),bottom.toFloat(),line)
   for(i in 0 until rows){
    val y=(top+header+i*rowHeight).toFloat()
    c.drawLine(left.toFloat(),y,right.toFloat(),y,line)
   }
   text("الاسم الكامل",split+12,top+7,right-split-24,15f,true)
   text("الرقم الجامعي",left+12,top+7,split-left-24,15f,true)
   text("قالب فارغ للطباعة والتعبئة اليدوية فقط.",left,785,right-left,12f)
  }finally{document.finishPage(page)}
  document.writeTo(output)
 }finally{document.close()}
 return output.toByteArray().also{require(it.isNotEmpty())}
}
