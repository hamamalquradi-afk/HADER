package com.hader.attendance

import android.database.Cursor

/** Conservative comparison: local rows omitted or changed by an incoming snapshot require reconciliation. */
internal object OwnershipRetention {
 private val identifier=Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")

 data class Column(val name:String,val primaryKeyRank:Int)

 fun differingTables(tables:Set<String>,query:(String)->Cursor):List<String>{
  require(tables.isNotEmpty()&&tables.size<=64)
  return tables.sorted().filter{table->
   val incoming=columns(query,"main",table)
   val local=columns(query,"retained",table)
   if(incoming!=local)true
   else query(missingRowsQuery(table,local.map(Column::name))).use{it.moveToFirst()}
  }
 }

 private fun columns(query:(String)->Cursor,schema:String,table:String):List<Column>{
  val columns=mutableListOf<Column>()
  query("PRAGMA $schema.table_info(${quoted(table)})").use{c->
   val cid=c.getColumnIndexOrThrow("cid")
   val name=c.getColumnIndexOrThrow("name")
   val pk=c.getColumnIndexOrThrow("pk")
   while(c.moveToNext()){
    require(columns.size<128&&c.getInt(cid)==columns.size)
    columns.add(Column(c.getString(name),c.getInt(pk)))
   }
  }
  require(columns.isNotEmpty())
  val keys=columns.map(Column::primaryKeyRank).filter{it>0}.sorted()
  require(keys.isNotEmpty()&&keys==(1..keys.size).toList())
  return columns
 }

 // Only a receipt created by acceptGrant for the exact receiving deputy may be reconciled here.
 internal val enrollmentAuditSelection="""
  FROM retained.AuditLogs l
  WHERE l.actorId=? AND l.targetId=l.actorId AND l.operation='ACCEPT_ENROLLMENT'
    AND l.reason='' AND typeof(l.createdAt)='integer' AND l.createdAt>0 AND length(l.id) BETWEEN 1 AND 128
 """.trimIndent()

 internal val enrollmentAuditCollision="""
  SELECT 1 $enrollmentAuditSelection AND EXISTS(SELECT 1 FROM main.AuditLogs m
   WHERE m.id=l.id AND NOT(
    CAST(m.actorId AS BLOB)=CAST(l.actorId AS BLOB) AND CAST(m.operation AS BLOB)=CAST(l.operation AS BLOB)
    AND CAST(m.targetId AS BLOB)=CAST(l.targetId AS BLOB) AND CAST(m.reason AS BLOB)=CAST(l.reason AS BLOB)
    AND typeof(m.createdAt)=typeof(l.createdAt) AND m.createdAt=l.createdAt))
  LIMIT 1
 """.trimIndent()

 internal val appendEnrollmentAudit="""
  INSERT INTO main.AuditLogs(id,actorId,operation,targetId,reason,createdAt)
  SELECT l.id,l.actorId,l.operation,l.targetId,l.reason,l.createdAt $enrollmentAuditSelection
    AND NOT EXISTS(SELECT 1 FROM main.AuditLogs m WHERE m.id=l.id)
 """.trimIndent()

 internal fun missingRowsQuery(table:String,columns:List<String>):String{
  require(columns.size in 1..128&&columns.distinct().size==columns.size)
  val target=quoted(table)
  val projection=columns.joinToString(","){name->
   val col=quoted(name)
   // The type tag keeps integer, real, text and BLOB distinct; compare TEXT as exact bytes, not collation.
   "typeof($col),CASE WHEN typeof($col)='text' THEN CAST($col AS BLOB) ELSE $col END"
  }
  return "SELECT 1 FROM (SELECT $projection FROM retained.$target EXCEPT SELECT $projection FROM main.$target) LIMIT 1"
 }

 private fun quoted(identifierValue:String):String{
  require(identifier.matches(identifierValue))
  return "\"$identifierValue\""
 }
}
