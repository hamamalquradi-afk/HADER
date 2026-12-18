package com.hader.attendance

import java.io.InputStream
import java.io.OutputStream

/** A successful write requires close and an exact bounded read-back of the selected PDF. */
internal fun writeVerifiedStudentPdf(bytes:ByteArray,openOutput:()->OutputStream?,openInput:()->InputStream?){
 require(bytes.size>=5&&bytes.copyOfRange(0,5).contentEquals("%PDF-".toByteArray(Charsets.US_ASCII)))
 writeVerifiedDocument(openOutput,openInput){bytes}
}

/** Open before producing the payload; close and verify exact bounded bytes before reporting success. */
internal fun writeVerifiedDocument(openOutput:()->OutputStream?,openInput:()->InputStream?,payload:()->ByteArray){
 val bytes=requireNotNull(openOutput()){"تعذر فتح وجهة حفظ الملف"}.use{out->
  payload().also{bytes->require(bytes.isNotEmpty());out.write(bytes);out.flush()}
 }
 requireNotNull(openInput()){"تعذر التحقق من محتوى الملف المحفوظ"}.use{input->
  val buffer=ByteArray(8192)
  var offset=0
  while(offset<bytes.size){
   val count=input.read(buffer,0,minOf(buffer.size,bytes.size-offset))
   require(count>0){"الملف المحفوظ ناقص أو فارغ"}
   for(i in 0 until count)require(buffer[i]==bytes[offset+i]){"محتوى الملف المحفوظ غير مطابق"}
   offset+=count
  }
  require(input.read()==-1){"محتوى الملف المحفوظ غير مطابق"}
 }
}
