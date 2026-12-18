package com.hader.attendance

import android.database.Cursor
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class OwnershipSourceStateTest {
 @Test fun fingerprintsEveryRowAndUsesDistinctTypeAndFieldBoundaries(){
  fun row(type:String,value:Any?)=listOf("text","row".toByteArray(),type,value)
  val initial=state(listOf(row("text","عرب".toByteArray())))
  assertEquals(initial,state(listOf(row("text","عرب".toByteArray()))))
  assertNotEquals(initial,state(listOf(row("blob","عرب".toByteArray()))))
  assertNotEquals(initial,state(listOf(row("text","عربي".toByteArray()))))
  assertNotEquals(initial,state(emptyList()))
  assertNotEquals(state(listOf(row("null",null))),state(listOf(row("text",byteArrayOf()))))
  assertNotEquals(state(listOf(row("integer",1L))),state(listOf(row("real",1.0))))
 }

 @Test fun missingOrNullPrimaryKeyCannotBeFingerprinted(){
  assertThrows(IllegalArgumentException::class.java){state(emptyList(),pk=0)}
  assertThrows(IllegalArgumentException::class.java){state(listOf(listOf("null",null,"integer",1L)))}
 }

 private fun state(rows:List<List<Any?>>,pk:Int=1):String=OwnershipSourceState.digest(setOf("Synthetic")){sql->
  when{
   sql=="PRAGMA table_info(\"Synthetic\")"->cursor(listOf("cid","name","pk"),listOf(listOf(0,"id",pk),listOf(1,"payload",0)))
   sql.endsWith(" FROM \"Synthetic\" ORDER BY \"id\" COLLATE BINARY")->
    cursor(listOf("a","b","c","d"),rows)
   else->error("Unexpected SQL: $sql")
  }
 }

 private fun cursor(columns:List<String>,rows:List<List<Any?>>):Cursor{
  var at=-1
  return Proxy.newProxyInstance(Cursor::class.java.classLoader,arrayOf(Cursor::class.java)){_,fn,args->
   when(fn.name){
    "moveToNext"->++at<rows.size
    "getColumnCount"->columns.size
    "getColumnIndexOrThrow"->columns.indexOf(args!![0] as String).also{check(it>=0)}
    "getString","getInt","getBlob","getLong","getDouble"->rows[at][args!![0] as Int]
    "close"->null
    else->error("Unexpected Cursor method: ${fn.name}")
   }
  } as Cursor
 }
}
