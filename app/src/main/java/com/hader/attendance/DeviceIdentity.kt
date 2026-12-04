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
import java.util.Base64

class DeviceIdentity {
 private val alias="hader.installation.v1"
 private val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
 init {
  if(!store.containsAlias(alias)){
   KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
    initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
     .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
   }.generateKeyPair()
  }
 }
 val publicKey:String get()=Base64.getEncoder().encodeToString(store.getCertificate(alias).publicKey.encoded)
 fun sign(message:String):String=Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run{
  initSign(store.getKey(alias,null) as java.security.PrivateKey); update(message.toByteArray(Charsets.UTF_8)); sign()
 })
 companion object {
  fun nonce()=Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also{SecureRandom().nextBytes(it)})
  fun verify(key:String,message:String,signature:String):Boolean=try{
   require(key.length<=512&&signature.length<=512)
   val pub=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key)))
   Signature.getInstance("SHA256withECDSA").run{initVerify(pub);update(message.toByteArray(Charsets.UTF_8));verify(Base64.getDecoder().decode(signature))}
  }catch(_:Exception){false}
 }
}
