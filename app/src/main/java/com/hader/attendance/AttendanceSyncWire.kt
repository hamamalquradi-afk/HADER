package com.hader.attendance

/** Size boundary shared by the SAF reader and the ASCII signed sync envelope. */
internal object AttendanceSyncWire {
 const val MAX_BYTES=2_000_000

 fun canAppend(buffered:Int,incoming:Int):Boolean=
  buffered in 0..MAX_BYTES&&incoming>0&&incoming<=MAX_BYTES-buffered

 fun complete(encrypted:String,signature:String):String {
  require(encrypted.isNotEmpty()&&canAppend(encrypted.length,1)&&
   canAppend(encrypted.length+1,signature.length)){"ملف المزامنة كبير جدًا"}
  return "$encrypted|$signature"
 }
}
