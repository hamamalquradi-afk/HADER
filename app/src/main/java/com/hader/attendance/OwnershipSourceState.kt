package com.hader.attendance

import android.database.Cursor
import java.io.DataOutputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Fingerprint of retained logical Room data, independent of SQLite page layout. */
internal object OwnershipSourceState {
 private val identifier=Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")
 private const val MAX_ROWS=250_000
 private const val MAX_BYTES=64L*1024*1024

 fun digest(tables:Set<String>,query:(String)->Cursor):String{
  require(tables.isNotEmpty()&&tables.size<=64)
  val md=MessageDigest.getInstance("SHA-256")
  val out=DataOutputStream(DigestOutputStream(Budget(MAX_BYTES),md))
  fun bytes(value:ByteArray){
   out.writeInt(value.size)
   out.write(value)
  }
  fun text(value:String)=bytes(value.toByteArray(Charsets.UTF_8))
  fun quoted(value:String):String{
   require(identifier.matches(value))
   return "\"$value\""
  }
  text("HADER-OWNERSHIP-ROOM-STATE-v1")
  out.writeInt(tables.size)
  var rows=0
  for(table in tables.sorted()){
   text(table)
   val columns=mutableListOf<Pair<String,Int>>()
   query("PRAGMA table_info(${quoted(table)})").use{cursor->
    val cid=cursor.getColumnIndexOrThrow("cid")
    val name=cursor.getColumnIndexOrThrow("name")
    val pk=cursor.getColumnIndexOrThrow("pk")
    while(cursor.moveToNext()){
     require(columns.size<128&&cursor.getInt(cid)==columns.size)
     columns.add(cursor.getString(name) to cursor.getInt(pk))
    }
   }
   require(columns.isNotEmpty()&&columns.map{it.first}.distinct().size==columns.size)
   val keys=columns.filter{it.second>0}.sortedBy{it.second}
   require(keys.isNotEmpty()&&keys.map{it.second}==(1..keys.size).toList())
   out.writeInt(columns.size)
   for((name,pk) in columns){text(name);out.writeInt(pk)}
   val projection=columns.joinToString(","){(name,_)->
    val col=quoted(name)
    // Read exact stored text bytes, retaining a separate type tag for text vs BLOB.
    "typeof($col),CASE WHEN typeof($col)='text' THEN CAST($col AS BLOB) ELSE $col END"
   }
   val order=keys.joinToString(","){quoted(it.first)+" COLLATE BINARY"}
   query("SELECT $projection FROM ${quoted(table)} ORDER BY $order").use{cursor->
    require(cursor.columnCount==2*columns.size)
    while(cursor.moveToNext()){
     require(++rows<=MAX_ROWS){"بيانات المجموعة تتجاوز حد فحص نقل الملكية"}
     out.writeByte(1)
     for((i,column) in columns.withIndex()){
      val at=2*i
      val type=cursor.getString(at)
      require(column.second==0||type!="null")
      when(type){
       "null"->out.writeByte(0)
       "integer"->{out.writeByte(1);out.writeLong(cursor.getLong(at+1))}
       "real"->{out.writeByte(2);out.writeLong(java.lang.Double.doubleToRawLongBits(cursor.getDouble(at+1)))}
       "text"->{out.writeByte(3);bytes(cursor.getBlob(at+1))}
       "blob"->{out.writeByte(4);bytes(cursor.getBlob(at+1))}
       else->error("نوع قيمة SQLite غير معتمد")
      }
     }
    }
   }
   out.writeByte(0)
  }
  return OwnershipSnapshotReceipt.hex(md.digest())
 }

 private class Budget(private var remaining:Long):OutputStream(){
  private fun consume(count:Int){
   require(count>=0&&count.toLong()<=remaining){"بيانات المجموعة تتجاوز حد فحص نقل الملكية"}
   remaining-=count
  }
  override fun write(b:Int)=consume(1)
  override fun write(b:ByteArray,off:Int,len:Int)=consume(len)
 }
}
