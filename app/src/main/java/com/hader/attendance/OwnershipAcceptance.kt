package com.hader.attendance

import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Acceptance only. This proof never authorizes promotion or snapshot activation. */
internal object OwnershipAcceptance {
 private const val LEGACY="HADER-TRANSFER-ACCEPT-v1"
 private const val PREPARE="HADER-TRANSFER-ACCEPT-v2"
 private val digestPattern=Regex("[0-9a-f]{64}")

 data class Proof(
  val transferId:String,val offerDigest:String,val revision:Long?,
  val recipientKey:String?,val signedMessage:String,val signature:String
 ){
  fun matches(expectedDigest:String,activeRevision:Long):Boolean =
   offerDigest==expectedDigest&&(revision==null||revision==activeRevision)
 }

 fun message(transferId:String,offerDigest:String,revision:Long,recipientKey:String):String{
  require(validId(transferId)&&digestPattern.matches(offerDigest)&&revision>0&&validRecipient(recipientKey))
  return listOf(PREPARE,transferId,offerDigest,revision.toString(),recipientKey).joinToString("|")
 }

 fun parse(wire:String):Proof?{
  if(wire.length !in 1..2000)return null
  val fields=wire.trim().split("|")
  if(!((fields.size==4&&fields[0]==LEGACY)||(fields.size==6&&fields[0]==PREPARE)))return null
  if(!validId(fields[1])||!digestPattern.matches(fields[2])||fields.last().length !in 1..512)return null
  val revision=if(fields[0]==PREPARE)fields[3].toLongOrNull() else null
  val recipient=if(fields[0]==PREPARE)fields[4] else null
  if(fields[0]==PREPARE&&(revision==null||revision<=0||revision.toString()!=fields[3]||
   recipient==null||!validRecipient(recipient)))return null
  return Proof(fields[1],fields[2],revision,recipient,fields.dropLast(1).joinToString("|"),fields.last())
 }

 private fun validId(value:String)=value.length in 1..128&&value.none{it=='|'||it.isWhitespace()||it.isISOControl()}

 private fun validRecipient(value:String):Boolean=try{
  if(value.length !in 1..1024)false else{
   val encoded=Base64.getDecoder().decode(value)
   val key=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(encoded)) as RSAPublicKey
   key.modulus.bitLength()==2048&&Base64.getEncoder().encodeToString(key.encoded)==value
  }
 }catch(_:Exception){false}
}
