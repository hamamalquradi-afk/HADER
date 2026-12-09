package com.hader.attendance

import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Locale

/** Metadata is a hint, never a parser decision on its own. No file contents or
 * provider filenames are persisted/logged here. PDF/image recognition is not
 * extraction support; unsupported content fails before reaching CSV/XLSX. */
internal object ImportSourceGuard {
 private const val PREFIX=1024
 private enum class Kind { TEXT, ZIP, PDF, JPEG, PNG, BINARY }
 private fun kind(raw:ByteArray):Kind{
  fun starts(vararg bytes:Int)=raw.size>=bytes.size&&bytes.indices.all{(raw[it].toInt() and 255)==bytes[it]}
  return when{
   starts(0x50,0x4b,0x03,0x04)->Kind.ZIP
   starts(0x25,0x50,0x44,0x46,0x2d)->Kind.PDF
   starts(0xff,0xd8,0xff)->Kind.JPEG
   starts(0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a)->Kind.PNG
   raw.isEmpty()||raw.take(PREFIX).any{it==0.toByte()}->Kind.BINARY
   else->Kind.TEXT
  }
 }
 private fun supportedHint(value:String):String?=when(value){
  "csv","text/csv","application/csv","text/comma-separated-values"->"csv"
  "xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"->"xlsx"
  else->null
 }
 private fun rejectAdvanced(k:Kind){
  when(k){
   Kind.PDF->throw IllegalArgumentException("استيراد PDF لم يُعتمد بعد؛ استخدم CSV أو XLSX")
   Kind.JPEG,Kind.PNG->throw IllegalArgumentException("استيراد الصور والتعرف الضوئي لم يُعتمد بعد؛ استخدم CSV أو XLSX")
   else->Unit
  }
 }
 fun resolve(name:String?,mime:String?,prefix:ByteArray):String{
  val k=kind(prefix);rejectAdvanced(k)
  val extension=name.orEmpty().substringAfterLast('.',"").lowercase(Locale.ROOT)
  val media=mime.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
  require(extension !in setOf("pdf","png","jpg","jpeg","xls")&&!media.startsWith("image/")&&media!="application/pdf"){"نوع الملف لا يطابق الصيغ المدعومة"}
  val byName=supportedHint(extension);val byMime=supportedHint(media)
  require(byName==null||byMime==null||byName==byMime){"تعارض اسم الملف ونوع المحتوى"}
  val format=byName?:byMime?:throw IllegalArgumentException("اختر ملف CSV أو XLSX معروف الصيغة")
  verify(prefix,format)
  return format
 }
 fun verify(raw:ByteArray,format:String){
  val k=kind(raw);rejectAdvanced(k)
  require(when(format.lowercase(Locale.ROOT)){"csv"->k==Kind.TEXT;"xlsx"->k==Kind.ZIP;else->false}){"محتوى الملف لا يطابق صيغة الاستيراد"}
 }
 fun <T> read(input:InputStream,name:String?,mime:String?,consume:(InputStream,String)->T):T{
  return BufferedInputStream(input).use{stream->
   stream.mark(PREFIX)
   val buffer=ByteArray(PREFIX);var size=0
   while(size<PREFIX){
    val n=stream.read(buffer,size,PREFIX-size)
    if(n<0)break
    require(n>0){"تعذر قراءة الملف"}
    size+=n
   }
   stream.reset()
   consume(stream,resolve(name,mime,buffer.copyOf(size)))
  }
 }
}
