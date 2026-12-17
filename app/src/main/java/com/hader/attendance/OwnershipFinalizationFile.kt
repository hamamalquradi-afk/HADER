package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Only the signed activation and its signed commit; never a snapshot or acceptance. */
internal object OwnershipFinalizationFile {
 private const val HEADER="HADER-OWNERSHIP-FINALIZATION-v1"
 private val maxSize=HEADER.length+3+OwnershipActivation.MAX_WIRE+OwnershipCommit.MAX_WIRE

 fun encode(pair:OwnershipFreezeStore.Committed):ByteArray{
  requirePrintable(pair.activationWire,OwnershipActivation.MAX_WIRE)
  requirePrintable(pair.commitWire,OwnershipCommit.MAX_WIRE)
  return "$HEADER\n${pair.activationWire}\n${pair.commitWire}\n".toByteArray(Charsets.US_ASCII)
 }

 /** Parsing checks framing only. The recipient must authenticate both signatures and local scope. */
 fun read(input:InputStream):OwnershipFreezeStore.Committed{
  val out=ByteArrayOutputStream(maxSize)
  val buffer=ByteArray(1024)
  while(true){
   val n=input.read(buffer)
   if(n<0)break
   require(n in 1..minOf(buffer.size,maxSize-out.size())){"ملف تأكيد النقل كبير أو غير صالح"}
   out.write(buffer,0,n)
  }
  val lines=String(out.toByteArray(),Charsets.US_ASCII).split('\n')
  require(lines.size==4&&lines[0]==HEADER&&lines[3].isEmpty()){"ملف تأكيد النقل غير صالح"}
  requirePrintable(lines[1],OwnershipActivation.MAX_WIRE)
  requirePrintable(lines[2],OwnershipCommit.MAX_WIRE)
  return OwnershipFreezeStore.Committed(lines[1],lines[2])
 }

 private fun requirePrintable(value:String,limit:Int){
  require(value.length in 1..limit&&value.all{it.code in 32..126}){"ملف تأكيد النقل غير صالح"}
 }
}
