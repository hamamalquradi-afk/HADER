package com.hader.attendance

import java.io.File
import java.io.IOException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnershipRecipientRecoveryInputsTest {
 @get:Rule val temp=TemporaryFolder()
 private fun digest(value:String)=OwnershipSnapshotReceipt.digest(value.toByteArray(Charsets.US_ASCII))
 private val acceptance="synthetic acceptance receipt"
 private val activation=OwnershipActivation.sign(OwnershipActivation.Claim("g","old","new","transfer",1,
  digest(acceptance),"2".repeat(64),"3".repeat(64),"4".repeat(64),"5".repeat(64))){"AA=="}
 private val commit=OwnershipCommit.sign(activation,10){"AA=="}
 private val input=OwnershipRecipientRecoveryInputs.Inputs(acceptance,activation,commit)
 private val pending=OwnershipRecipientJournal.Pending("g","old","new","transfer","hader.db","1".repeat(64),
  "hader-restored-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.db","2".repeat(64),digest(activation),digest(commit),"5".repeat(64))

 @Test fun persistsEncryptedExactInputsAndResumesAfterDirectorySyncFailure(){
  val root=temp.newFolder()
  val store=OwnershipRecipientRecoveryInputs
  assertThrows(IOException::class.java){store.persist(root,input,pending,::seal,::open){throw IOException("sync")}}
  store.persist(root,input,pending,{error("must reuse encrypted record")},::open){}
  assertEquals(input,store.read(root,pending,::open){})
  val file=File(root,"ownership-recipient-proof.sealed")
  assertFalse(file.readText().contains(acceptance))
  assertThrows(IllegalArgumentException::class.java){store.read(root,pending.copy(commitDigest="b".repeat(64)),::open){}}
  assertThrows(IllegalArgumentException::class.java){store.persist(root,input.copy(acceptance="different"),pending,::seal,::open){}}
  val corrupt=Base64.getDecoder().decode(file.readText())
  corrupt[corrupt.lastIndex]=(corrupt.last().toInt() xor 1).toByte()
  file.writeText(Base64.getEncoder().encodeToString(corrupt))
  assertThrows(javax.crypto.AEADBadTagException::class.java){store.read(root,pending,::open){}}
 }

 private val key=SecretKeySpec(ByteArray(32).also{java.security.SecureRandom().nextBytes(it)},"AES")
 private fun seal(value:String):String=Cipher.getInstance("AES/GCM/NoPadding").run{
  init(Cipher.ENCRYPT_MODE,key)
  Base64.getEncoder().encodeToString(iv+doFinal(value.toByteArray(Charsets.US_ASCII)))
 }
 private fun open(value:String):String=Cipher.getInstance("AES/GCM/NoPadding").run{
  val bytes=Base64.getDecoder().decode(value)
  init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,bytes.copyOfRange(0,12)))
  String(doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.US_ASCII)
 }
}
