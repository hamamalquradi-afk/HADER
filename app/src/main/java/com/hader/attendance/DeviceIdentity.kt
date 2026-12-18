package com.hader.attendance

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyFactory
import java.security.Signature
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.security.spec.ECGenParameterSpec
import java.security.spec.MGF1ParameterSpec
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.GCMParameterSpec

class DeviceIdentity internal constructor(private val alias:String="hader.installation.v1") {
 private val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
 private val encAlias=alias+".encryption"
 init {
  synchronized(DeviceIdentity::class.java) {
   if(!store.containsAlias(alias)){
    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
     initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
      .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
    }.generateKeyPair()
   }
   if(!store.containsAlias(encAlias)){
    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA,"AndroidKeyStore").apply{
     initialize(KeyGenParameterSpec.Builder(encAlias,KeyProperties.PURPOSE_DECRYPT)
      .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA1)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP).build())
    }.generateKeyPair()
   }
  }
 }
 val publicKey:String get()=b64(store.getCertificate(alias).publicKey.encoded)
 val encryptionKey:String get()=b64(store.getCertificate(encAlias).publicKey.encoded)
 fun sign(message:String):String=b64(Signature.getInstance("SHA256withECDSA").run{
  initSign(store.getKey(alias,null) as java.security.PrivateKey); update(message.toByteArray(Charsets.UTF_8)); sign()
 })
 fun decryptGrant(ownerKey:String,wrapped:String,iv:String,ciphertext:String,version:String="HADER-GRANT-v2"):String{
  val raw=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run{init(Cipher.DECRYPT_MODE,store.getKey(encAlias,null),oaep);doFinal(decode(wrapped))}
  try {
   require(raw.size==32);val nonce=decode(iv);require(nonce.size==12)
   val plain=Cipher.getInstance("AES/GCM/NoPadding").run{init(Cipher.DECRYPT_MODE,SecretKeySpec(raw,"AES"),GCMParameterSpec(128,nonce));updateAAD(aad(ownerKey,publicKey,version));doFinal(decode(ciphertext))}
   return String(plain,Charsets.UTF_8)
  }finally{raw.fill(0)}
 }
 internal fun sealOwnershipRecovery(value:String):String=
  encryptGrant(publicKey,publicKey,encryptionKey,value,OwnershipRecipientRecoveryInputs.DOMAIN)

 internal fun openOwnershipRecovery(value:String):String{
  val fields=value.split('|',limit=6)
  require(fields.size==5&&fields[0]==OwnershipRecipientRecoveryInputs.DOMAIN&&fields[1]==publicKey)
  return decryptGrant(publicKey,fields[2],fields[3],fields[4],OwnershipRecipientRecoveryInputs.DOMAIN)
 }

 internal fun openOwnershipSnapshot(wire:ByteArray,acceptedReceipt:String,expectedOwner:String):ByteArray =
  OwnershipSnapshotWire.open(wire,acceptedReceipt,store.getKey(encAlias,null)){message,signature->
   verify(expectedOwner,message,signature)
  }
 companion object {
  private val oaep=OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA1,PSource.PSpecified.DEFAULT)
  private fun b64(bytes:ByteArray)=Base64.getEncoder().encodeToString(bytes)
  private fun decode(s:String)=Base64.getDecoder().decode(s)
  private fun random(n:Int)=ByteArray(n).also{SecureRandom().nextBytes(it)}
  private fun aad(owner:String,recipient:String,version:String):ByteArray{require(version in setOf("HADER-GRANT-v2","HADER-GRANT-v3","HADER-GRANT-v4","HADER-GRANT-v5","HADER-GRANT-v6","HADER-ATTEND-SYNC-v1",OwnershipRecipientRecoveryInputs.DOMAIN));return "$version|$owner|$recipient".toByteArray(Charsets.UTF_8)}
  fun nonce()=Base64.getUrlEncoder().withoutPadding().encodeToString(random(32))
  fun verify(key:String,message:String,signature:String):Boolean=try{
   require(key.length<=512&&signature.length<=512)
   val pub=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(key)))
   Signature.getInstance("SHA256withECDSA").run{initVerify(pub);update(message.toByteArray(Charsets.UTF_8));verify(decode(signature))}
  }catch(_:Exception){false}
  fun encryptGrant(owner:String,recipient:String,recipientEncryption:String,payload:String,version:String="HADER-GRANT-v2"):String {
   require(recipientEncryption.length<=1024)
   val pub=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(decode(recipientEncryption))) as RSAPublicKey
   require(pub.modulus.bitLength()==2048)
   val raw=random(32);val iv=random(12)
   try{
    val wrapped=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run{init(Cipher.ENCRYPT_MODE,pub,oaep);doFinal(raw)}
    val ciphertext=Cipher.getInstance("AES/GCM/NoPadding").run{init(Cipher.ENCRYPT_MODE,SecretKeySpec(raw,"AES"),GCMParameterSpec(128,iv));updateAAD(aad(owner,recipient,version));doFinal(payload.toByteArray(Charsets.UTF_8))}
    return listOf(version,owner,b64(wrapped),b64(iv),b64(ciphertext)).joinToString("|")
   }finally{raw.fill(0)}
  }
 }
}
