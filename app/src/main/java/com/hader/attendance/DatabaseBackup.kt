package com.hader.attendance

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object DatabaseBackup {
 private val magic="HADER-DB-BACKUP-1".toByteArray(Charsets.US_ASCII)
 private const val SALT_SIZE=16
 private const val IV_SIZE=12
 private const val TAG_SIZE=16
 private val headerSize=magic.size+SALT_SIZE+IV_SIZE
 private const val MAX_SIGNATURE=512
 private const val MAX_DATABASE=16*1024*1024
 private const val ITERATIONS=600_000

 private fun cipher(mode:Int,password:CharArray,header:ByteArray):Cipher{
  require(password.size in 12..256){"كلمة مرور النسخة يجب أن تتكون من 12 إلى 256 حرفًا"}
  val spec=PBEKeySpec(password,header.copyOfRange(magic.size,magic.size+SALT_SIZE),ITERATIONS,256)
  val key=try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
  try{
   return Cipher.getInstance("AES/GCM/NoPadding").apply{
    init(mode,SecretKeySpec(key,"AES"),GCMParameterSpec(TAG_SIZE*8,header.copyOfRange(magic.size+SALT_SIZE,header.size)))
    updateAAD(header)
   }
  }finally{key.fill(0)}
 }

 fun encrypt(snapshot:ByteArray,password:CharArray,identity:DeviceIdentity):ByteArray{
  require(snapshot.size in 1..MAX_DATABASE){"حجم قاعدة البيانات خارج نطاق النسخ"}
  val header=ByteBuffer.allocate(headerSize).put(magic).apply{
   val random=SecureRandom()
   put(ByteArray(SALT_SIZE).also(random::nextBytes))
   put(ByteArray(IV_SIZE).also(random::nextBytes))
  }.array()
  val payload=header+cipher(Cipher.ENCRYPT_MODE,password,header).doFinal(snapshot)
  val signature=identity.sign(signingMessage(payload,0)).toByteArray(Charsets.US_ASCII)
  require(signature.size in 1..MAX_SIGNATURE)
  return ByteBuffer.allocate(2+signature.size+payload.size).putShort(signature.size.toShort()).put(signature).put(payload).array()
 }

 private fun signingMessage(bytes:ByteArray,offset:Int):String{
  val digest=java.security.MessageDigest.getInstance("SHA-256")
  digest.update(bytes,offset,bytes.size-offset)
  return "HADER-DB-BACKUP-v1|"+java.util.Base64.getEncoder().encodeToString(digest.digest())
 }

 fun decrypt(input:InputStream,password:CharArray,identity:DeviceIdentity):ByteArray{
  val limit=2+MAX_SIGNATURE+headerSize+TAG_SIZE+MAX_DATABASE
  val bytes=input.readNBytesCompat(limit+1)
  require(bytes.size in (2+headerSize+TAG_SIZE+1)..limit){"ملف النسخة غير صالح"}
  val length=ByteBuffer.wrap(bytes).short.toInt()
  val offset=2+length
  require(length in 1..MAX_SIGNATURE&&bytes.size-offset in (headerSize+TAG_SIZE+1)..(headerSize+TAG_SIZE+MAX_DATABASE)&&
   bytes.copyOfRange(offset,offset+magic.size).contentEquals(magic)){"ملف النسخة غير صالح"}
  val signature=String(bytes,2,length,Charsets.US_ASCII)
  require(DeviceIdentity.verify(identity.publicKey,signingMessage(bytes,offset),signature)){"توقيع النسخة لا يخص هذا الجهاز"}
  val header=bytes.copyOfRange(offset,offset+headerSize)
  val start=offset+headerSize
  return try{cipher(Cipher.DECRYPT_MODE,password,header).doFinal(bytes,start,bytes.size-start)}
   catch(_:javax.crypto.AEADBadTagException){throw IllegalArgumentException("كلمة مرور غير صحيحة أو نسخة غير سليمة")}
 }

 private fun InputStream.readNBytesCompat(limit:Int):ByteArray{
  val buffer=ByteArray(8192)
  val out=java.io.ByteArrayOutputStream()
  while(out.size()<limit){
   val n=read(buffer,0,minOf(buffer.size,limit-out.size()))
   if(n<0)break
   require(n>0){"تعذرت قراءة ملف النسخة"}
   out.write(buffer,0,n)
  }
  return out.toByteArray()
 }

 fun snapshot(context:Context,db:HaderDatabase,authorize:()->Unit):ByteArray=DatabaseTransition.exclusive{
  db.requireCurrentSelection()
  val sqlite=db.openHelper.writableDatabase
  sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use{
   require(it.moveToFirst()&&it.getInt(0)==0){"قاعدة البيانات مشغولة؛ أعد المحاولة"}
  }
  db.runInTransaction(java.util.concurrent.Callable{
   authorize()
   val file=context.getDatabasePath(requireNotNull(db.openHelper.databaseName))
   require(File(file.path+"-wal").length()==0L){"تغيرت القاعدة أثناء النسخ؛ أعد المحاولة"}
   require(file.length() in 1..MAX_DATABASE.toLong()){"حجم قاعدة البيانات خارج نطاق النسخ"}
   file.readBytes()
  })
 }

 fun stage(context:Context,snapshot:ByteArray,identity:DeviceIdentity,expectedOwner:String?,
  authorizeCurrent:()->Unit={}):HaderDatabase {
  val root=context.noBackupFilesDir
  DatabaseTransition.exclusive{requireNoRecipientHold(root,identity)}
  return withCheckedSnapshot(context,snapshot){name,candidate,retain->DatabaseTransition.exclusive{
   authorizeCurrent()
   // A hold can start while the backup is being validated outside the transition lock.
   requireNoRecipientHold(root,identity)
   val actor=Administration(candidate,identity).actor()
   require(actor?.role==Rules.OWNER&&(expectedOwner==null||actor.id==expectedOwner)){"النسخة تخص هوية مندوب مختلفة"}
   if(!OwnershipRecipientJournal.hasState(root)){
    OwnershipFreezeStore.whileNotFrozen(root,actor.groupId){
     // SharedPreferences may be updated in memory even when commit reports a write failure.
     retain()
     HaderDatabase.activate(context,name)
    }
    HaderDatabase.trackActiveSelection(candidate,context){identity}
   }else{
    restoreAfterOwnership(context,name,candidate,identity,actor,expectedOwner,authorizeCurrent,retain)
   }
  }}
 }

 private fun requireNoRecipientHold(root:File,identity:DeviceIdentity){
  val hold=OwnershipFreezeStore.readRecipientHold(root,{message,signature->
   DeviceIdentity.verify(identity.publicKey,message,signature)
  },::syncDirectory)
  require(hold==null){"لا يمكن استعادة نسخة احتياطية أثناء انتظار إتمام أو إلغاء نقل المسؤولية"}
 }

 private fun restoreAfterOwnership(context:Context,name:String,candidate:HaderDatabase,identity:DeviceIdentity,
  actor:User,expectedOwner:String?,authorizeCurrent:()->Unit,retain:()->Unit):HaderDatabase{
  val root=context.noBackupFilesDir
  val key=identity.publicKey
  val verify:(String,String)->Boolean={msg,sig->DeviceIdentity.verify(key,msg,sig)}
  val handover=OwnershipRecipientJournal.read(root,verify,::syncDirectory)
  val previous=OwnershipRecipientJournal.readRestoreHead(root,handover,verify,::syncDirectory)
  HaderDatabase.requireOwnershipSelection(context,previous.name){identity}
  val keyHash=OwnershipSnapshotReceipt.digest(java.util.Base64.getDecoder().decode(key))
  require(expectedOwner==handover.recipientId&&actor.id==handover.recipientId&&actor.groupId==handover.groupId&&
   keyHash==handover.recipientKeyDigest){"النسخة لا تخص المندوب الحالي بعد نقل الملكية"}
  val sqlite=candidate.openHelper.writableDatabase
  val digest=candidate.runInTransaction(java.util.concurrent.Callable{
   OwnershipSnapshotSanitizer.liveStateDigest(sqlite,actor.groupId,key)
  })
  sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use{
   require(it.moveToFirst()&&it.getInt(0)==0){"تعذر تثبيت قاعدة النسخة قبل اعتمادها"}
  }
  candidate.close()
  val file=context.getDatabasePath(name)
  // TRUNCATE mode can leave an empty journal; reject any unsettled pages or nonregular file.
  for(suffix in listOf("-wal","-journal")){
   val path=File(file.path+suffix).toPath()
   val metadata=try{
    java.nio.file.Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes::class.java,
     java.nio.file.LinkOption.NOFOLLOW_LINKS)
   }catch(_:java.nio.file.NoSuchFileException){null}
   require(metadata==null||metadata.isRegularFile&&metadata.size()==0L)
  }
  val intent=OwnershipRecipientJournal.RestoreIntent(name,actor.groupId,actor.id,keyHash,digest,previous.generation)
  authorizeCurrent()
  requireNoRecipientHold(root,identity)
  HaderDatabase.requireOwnershipSelection(context,previous.name){identity}
  OwnershipRecipientJournal.stageRestore(root,handover,intent,identity::sign,verify,::syncDirectory)
  val actual=OwnershipSnapshotSanitizer.namedRecoveryDigest(context,name,actor.groupId,key)
  java.nio.channels.FileChannel.open(file.toPath(),java.nio.file.StandardOpenOption.WRITE,
   java.nio.file.LinkOption.NOFOLLOW_LINKS).use{it.force(true)}
  syncDirectory(requireNotNull(file.parentFile))
  val next=OwnershipFreezeStore.whileNotFrozen(root,actor.groupId){
   // A reported publication failure must not delete the possibly selected target.
   retain()
   OwnershipRecipientJournal.advanceRestoreHead(root,handover,previous,intent,
    {intent.copy(stateDigest=actual)},identity::sign,verify,::syncDirectory)
  }
  require(next.name==name)
  HaderDatabase.requireOwnershipSelection(context,name){identity}
  return HaderDatabase.trackActiveSelection(HaderDatabase.openNamed(context,name),context){identity}
 }

 private fun syncDirectory(folder:File){
  val fd=android.system.Os.open(folder.absolutePath,android.system.OsConstants.O_RDONLY,0)
  try{android.system.Os.fsync(fd)}finally{android.system.Os.close(fd)}
 }

 // Storage and schema checks do not activate the candidate or grant any authority.
 private fun withCheckedSnapshot(
  context:Context,snapshot:ByteArray,accept:(String,HaderDatabase,()->Unit)->HaderDatabase
 ):HaderDatabase{
  require(snapshot.size in 1..MAX_DATABASE&&SqliteSnapshotHeader.isComplete(snapshot)){"قاعدة النسخة تالفة أو غير مكتملة"}
  val name="hader-restored-"+UUID.randomUUID()+".db"
  val file=context.getDatabasePath(name)
  val parent=requireNotNull(file.parentFile)
  require(parent.isDirectory||parent.mkdirs())
  var db:HaderDatabase?=null
  var retain=false
  try{
   file.outputStream().use{it.write(snapshot);it.fd.sync()}
   SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{sqlite->
    sqlite.rawQuery("PRAGMA integrity_check",null).use{
     require(it.moveToFirst()&&it.getString(0)=="ok"&&!it.moveToNext()){"قاعدة النسخة تالفة"}
    }
    sqlite.rawQuery("PRAGMA foreign_key_check",null).use{require(!it.moveToFirst()){"علاقات قاعدة النسخة غير سليمة"}}
   }
   val candidate=HaderDatabase.openNamed(context,name)
   db=candidate
   // Room opens lazily; check the migrated schema before it can replace the live database.
   candidate.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use{
    require(!it.moveToFirst()){"علاقات قاعدة النسخة غير سليمة بعد الترحيل"}
   }
   return accept(name,candidate){retain=true}
  }catch(e:Exception){
   try{db?.close()}finally{if(!retain)context.deleteDatabase(name)}
   throw e
  }
 }
}
