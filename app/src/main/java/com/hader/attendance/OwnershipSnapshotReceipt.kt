package com.hader.attendance

import java.security.MessageDigest
import java.util.Base64

/** Confirms only a prepared encrypted file was saved. Never authorizes handover. */
internal object OwnershipSnapshotReceipt {
 private const val TYPE="HADER-OWNERSHIP-PREPARED-RECEIPT-v1"
 private const val GUARDED="HADER-OWNERSHIP-GUARDED-RECEIPT-v1"
 private val digestFormat=Regex("[0-9a-f]{64}")
 private val idFormat=Regex("[A-Za-z0-9_-]{1,128}")

 data class Proof(val transferId:String,val revision:Long,val acceptanceDigest:String,
  val snapshotDigest:String,val message:String,val signature:String,val guardedSignature:String?=null)

 fun digest(bytes:ByteArray):String=hex(MessageDigest.getInstance("SHA-256").digest(bytes))

 fun hex(bytes:ByteArray):String=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}

 fun message(transferId:String,revision:Long,acceptanceDigest:String,snapshotDigest:String):String{
  require(idFormat.matches(transferId)&&revision>0&&digestFormat.matches(acceptanceDigest)&&digestFormat.matches(snapshotDigest))
  return listOf(TYPE,transferId,revision.toString(),acceptanceDigest,snapshotDigest).joinToString("|")
 }

 fun parse(wire:String):Proof?{
  if(wire.length !in 1..1600)return null
  val f=wire.split("|")
  if(f.size !in listOf(6,8)||f[0]!=TYPE||!idFormat.matches(f[1])||!digestFormat.matches(f[3])||!digestFormat.matches(f[4]))return null
  val revision=f[2].toLongOrNull()?.takeIf{it>0&&it.toString()==f[2]}?:return null
  if(!isSignature(f[5]))return null
  if(f.size==8&&(f[6]!=GUARDED||!isSignature(f[7])))return null
  return Proof(f[1],revision,f[3],f[4],f.take(5).joinToString("|"),f[5],f.getOrNull(7))
 }

 private fun isSignature(value:String):Boolean{
  if(value.length !in 1..512)return false
  val binary=try{Base64.getDecoder().decode(value)}catch(_:IllegalArgumentException){return false}
  return Base64.getEncoder().encodeToString(binary)==value
 }

 private fun guardedMessage(receipt:Proof,groupId:String,recipientId:String,offerDigest:String):String{
  require(idFormat.matches(groupId)&&idFormat.matches(recipientId)&&digestFormat.matches(offerDigest))
  return listOf(GUARDED,digest(receipt.message.toByteArray(Charsets.US_ASCII)),groupId,recipientId,offerDigest).joinToString("|")
 }

 fun sealGuarded(wire:String,groupId:String,recipientId:String,offerDigest:String,sign:(String)->String):String{
  val receipt=requireNotNull(parse(wire))
  require(receipt.guardedSignature==null)
  val signature=sign(guardedMessage(receipt,groupId,recipientId,offerDigest))
  require(isSignature(signature))
  return "$wire|$GUARDED|$signature"
 }

 fun requireGuarded(receipt:Proof,groupId:String,recipientId:String,offerDigest:String,
  verify:(String,String)->Boolean){
  val signature=receipt.guardedSignature
  require(signature!=null&&verify(guardedMessage(receipt,groupId,recipientId,offerDigest),signature)){
   "يلزم إقرار استلام محمي قبل إتمام نقل المسؤولية"
  }
 }
}
