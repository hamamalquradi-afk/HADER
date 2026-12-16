package com.hader.attendance

import java.security.MessageDigest
import java.util.Base64

/** Confirms only a prepared encrypted file was saved. Never authorizes handover. */
internal object OwnershipSnapshotReceipt {
 private const val TYPE="HADER-OWNERSHIP-PREPARED-RECEIPT-v1"
 private val digestFormat=Regex("[0-9a-f]{64}")
 private val idFormat=Regex("[A-Za-z0-9_-]{1,128}")

 data class Proof(val transferId:String,val revision:Long,val acceptanceDigest:String,
  val snapshotDigest:String,val message:String,val signature:String)

 fun digest(bytes:ByteArray):String=hex(MessageDigest.getInstance("SHA-256").digest(bytes))

 fun hex(bytes:ByteArray):String=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}

 fun message(transferId:String,revision:Long,acceptanceDigest:String,snapshotDigest:String):String{
  require(idFormat.matches(transferId)&&revision>0&&digestFormat.matches(acceptanceDigest)&&digestFormat.matches(snapshotDigest))
  return listOf(TYPE,transferId,revision.toString(),acceptanceDigest,snapshotDigest).joinToString("|")
 }

 fun parse(wire:String):Proof?{
  if(wire.length !in 1..800)return null
  val f=wire.split("|")
  if(f.size!=6||f[0]!=TYPE||!idFormat.matches(f[1])||!digestFormat.matches(f[3])||!digestFormat.matches(f[4]))return null
  val revision=f[2].toLongOrNull()?.takeIf{it>0&&it.toString()==f[2]}?:return null
  if(f[5].length !in 1..512)return null
  val signature=try{Base64.getDecoder().decode(f[5])}catch(_:IllegalArgumentException){return null}
  if(Base64.getEncoder().encodeToString(signature)!=f[5])return null
  return Proof(f[1],revision,f[3],f[4],f.take(5).joinToString("|"),f[5])
 }
}
