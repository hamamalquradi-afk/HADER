package com.hader.attendance

/** Shared validation for generated QR content and camera-decoded attendance tokens. */
internal object QrInput {
 const val MAX_TEXT=2300

 fun accepts(value:String):Boolean=value.length in 1..MAX_TEXT&&value.all{it.code in 32..126}

 fun hasUsableFrame(width:Int,height:Int,byteCount:Int):Boolean=
  width>0&&height>0&&width.toLong()*height<=byteCount.toLong()
}
