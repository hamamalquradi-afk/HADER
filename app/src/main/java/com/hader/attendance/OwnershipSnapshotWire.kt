package com.hader.attendance

import java.nio.ByteBuffer
import java.security.Key
import java.security.MessageDigest
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/** Prepare payload only. Caller must validate the receipt signature and active binding before sealing. */
internal object OwnershipSnapshotWire {
 private val magic="HADER-OWNERSHIP-PREPARE-v1".toByteArray(Charsets.US_ASCII)
 private const val WRAPPED=256
 private const val IV=12
 private const val TAG=16
 private const val SIGNATURE_MAX=512
 internal const val MAX_SNAPSHOT=16*1024*1024
 private val headerSize=magic.size+32+WRAPPED+IV
 internal val maxWireSize=2+SIGNATURE_MAX+headerSize+TAG+MAX_SNAPSHOT
 private val oaep=OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA1,PSource.PSpecified.DEFAULT)

 /** Bound a document provider even if it reports no size or keeps streaming. */
 internal fun read(input:java.io.InputStream):ByteArray{
  val out=java.io.ByteArrayOutputStream()
  val buffer=ByteArray(8192)
  while(true){
   val count=input.read(buffer)
   if(count<0)break
   require(count in 1..minOf(buffer.size,maxWireSize-out.size())){"ملف نقل الملكية غير صالح أو كبير"}
   out.write(buffer,0,count)
  }
  require(out.size()>0){"ملف نقل الملكية فارغ"}
  return out.toByteArray()
 }

 fun seal(snapshot:ByteArray,acceptedReceipt:String,sign:(String)->String):ByteArray{
  require(snapshot.size in 1..MAX_SNAPSHOT)
  val key=requireNotNull(OwnershipAcceptance.parse(acceptedReceipt)?.recipientKey){"يلزم إثبات تجهيز نقل حديث"}
  val recipient=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key))) as RSAPublicKey
  require(recipient.modulus.bitLength()==2048)
  val random=SecureRandom()
  val secret=ByteArray(32).also(random::nextBytes)
  try{
   val iv=ByteArray(IV).also(random::nextBytes)
   val wrapped=rsa(Cipher.ENCRYPT_MODE,recipient).doFinal(secret)
   require(wrapped.size==WRAPPED)
   val header=magic+scope(acceptedReceipt)+wrapped+iv
   val sealed=header+gcm(Cipher.ENCRYPT_MODE,secret,iv,header).doFinal(snapshot)
   val signature=sign(signatureMessage(sealed,0)).toByteArray(Charsets.US_ASCII)
   require(signature.size in 1..SIGNATURE_MAX)
   return ByteBuffer.allocate(2+signature.size+sealed.size).putShort(signature.size.toShort()).put(signature).put(sealed).array()
  }finally{secret.fill(0)}
 }

 fun open(wire:ByteArray,acceptedReceipt:String,recipientPrivateKey:Key,verify:(String,String)->Boolean):ByteArray{
  val start=verifyEnvelope(wire,acceptedReceipt,verify)
  val wrappedStart=start+magic.size+32
  val ivStart=wrappedStart+WRAPPED
  val body=start+headerSize
  val secret=rsa(Cipher.DECRYPT_MODE,recipientPrivateKey).doFinal(wire,wrappedStart,WRAPPED)
  try{
   require(secret.size==32)
   return gcm(Cipher.DECRYPT_MODE,secret,wire.copyOfRange(ivStart,body),wire.copyOfRange(start,body))
    .doFinal(wire,body,wire.size-body)
  }finally{secret.fill(0)}
 }

 internal fun verifyEnvelope(wire:ByteArray,acceptedReceipt:String,verify:(String,String)->Boolean):Int{
  require(wire.size in (2+1+headerSize+TAG+1)..maxWireSize)
  val signatureSize=ByteBuffer.wrap(wire).short.toInt()
  val start=2+signatureSize
  require(signatureSize in 1..SIGNATURE_MAX&&wire.size-start in (headerSize+TAG+1)..(headerSize+TAG+MAX_SNAPSHOT))
  val wrappedStart=start+magic.size+32
  require(wire.copyOfRange(start,start+magic.size).contentEquals(magic)&&
   MessageDigest.isEqual(wire.copyOfRange(start+magic.size,wrappedStart),scope(acceptedReceipt)))
  val signature=String(wire,2,signatureSize,Charsets.US_ASCII)
  // Confirm trusted owner and exact ciphertext before touching the private key.
  require(verify(signatureMessage(wire,start),signature)){"توقيع ملف تجهيز النقل غير صالح"}
  return start
 }

 private fun scope(receipt:String):ByteArray{
  require(OwnershipAcceptance.parse(receipt)?.recipientKey!=null){"يلزم إثبات تجهيز نقل حديث"}
  return MessageDigest.getInstance("SHA-256").digest(receipt.trim().toByteArray(Charsets.UTF_8))
 }

 private fun signatureMessage(bytes:ByteArray,offset:Int):String{
  val digest=MessageDigest.getInstance("SHA-256")
  digest.update(bytes,offset,bytes.size-offset)
  return "HADER-OWNERSHIP-PREPARE-SIGNED-v1|"+Base64.getEncoder().encodeToString(digest.digest())
 }

 private fun rsa(mode:Int,key:Key)=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply{init(mode,key,oaep)}
 private fun gcm(mode:Int,secret:ByteArray,iv:ByteArray,header:ByteArray)=
  Cipher.getInstance("AES/GCM/NoPadding").apply{init(mode,SecretKeySpec(secret,"AES"),GCMParameterSpec(128,iv));updateAAD(header)}
}
