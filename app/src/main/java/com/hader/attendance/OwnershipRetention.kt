package com.hader.attendance

import android.database.Cursor

/** Conservative comparison: local rows omitted or changed by an incoming snapshot require reconciliation. */
internal object OwnershipRetention {
 private val identifier=Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")

 data class Column(val name:String,val primaryKeyRank:Int)

 private data class Representation(val scopeColumn:String,val ignored:Set<String>)
 private val grantRepresentation=mapOf(
  "StudyGroups" to Representation("id",setOf("createdAt")),
  "Users" to Representation("id",setOf("createdAt")),
  "DeviceBindings" to Representation("userId",setOf("id","updatedAt")),
  "Delegations" to Representation("userId",setOf("id","createdAt"))
 )

 /** Only use after both snapshots proved the exact active recipient, not for an ordinary retention comparison. */
 fun differingEnrollmentTables(tables:Set<String>,groupId:String,userId:String,
  query:(String,Array<String>)->Cursor):List<String>{
  require(tables.isNotEmpty()&&tables.size<=64&&groupId.isNotBlank()&&userId.isNotBlank())
  return tables.sorted().filter{table->
   val incoming=columns({query(it,emptyArray())},"main",table)
   val local=columns({query(it,emptyArray())},"retained",table)
   if(incoming!=local)true
   else{
    val names=local.map(Column::name)
    val scope=grantRepresentation[table]
    if(scope==null)query(missingRowsQuery(table,names),emptyArray()).use{it.moveToFirst()}
    else{
     val args=arrayOf(if(table=="StudyGroups")groupId else userId)
     query(grantRowsQuery(table,names,false),args).use{it.moveToFirst()}||
      query(grantRowsQuery(table,names,true),args).use{it.moveToFirst()}
    }
   }
  }
 }

 internal fun grantRowsQuery(table:String,columns:List<String>,reverseScoped:Boolean):String{
  val representation=requireNotNull(grantRepresentation[table])
  require(columns.size in 1..128&&columns.distinct().size==columns.size)
  require(representation.scopeColumn in columns&&columns.containsAll(representation.ignored))
  val target=quoted(table)
  val own="CAST(${quoted(representation.scopeColumn)} AS BLOB)=CAST(?1 AS BLOB)"
  val projection=columns.joinToString(","){name->
   val column=quoted(name)
   val value=if(name in representation.ignored)"(CASE WHEN $own THEN NULL ELSE $column END)" else column
   typed(value)
  }
  val positions=(1..(2*columns.size)).joinToString(",")
  // Count identical normalized grants so duplicate tuples cannot be silently collapsed by EXCEPT.
  val allowedRedaction=if(table=="Users"&&!reverseScoped)projectedUserRedaction(columns) else null
  fun rows(schema:String)="SELECT $projection,count(*) FROM $schema.$target AS projectionRow"+
   (if(reverseScoped)" WHERE $own" else if(schema=="retained"&&allowedRedaction!=null)
    " WHERE NOT ($allowedRedaction)" else "")+" GROUP BY $positions"
  val from=if(reverseScoped)"main" else "retained"
  val to=if(reverseScoped)"retained" else "main"
  return "SELECT 1 FROM (${rows(from)} EXCEPT ${rows(to)}) LIMIT 1"
 }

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

 /**
  * Enrollment projects other users without device keys. A retained NULL may therefore stand
  * for the same authoritative, actively bound source user. Never excuse a local key/binding,
  * missing source user, changed role/scope/fields, or the receiving deputy's own identity.
  */
 private fun projectedUserRedaction(columns:List<String>):String{
  require(columns.containsAll(listOf("id","groupId","role","publicKey","active")))
  val same=columns.filterNot{it=="publicKey"}.joinToString(" AND "){name->
   val col=quoted(name)
   "typeof(authoritative.$col)=typeof(projectionRow.$col) AND "+
    "(CASE WHEN typeof(projectionRow.$col)='text' THEN CAST(authoritative.$col AS BLOB) ELSE authoritative.$col END) IS "+
    "(CASE WHEN typeof(projectionRow.$col)='text' THEN CAST(projectionRow.$col AS BLOB) ELSE projectionRow.$col END)"
  }
  return """projectionRow.id<>?1 AND projectionRow.publicKey IS NULL AND projectionRow.active=1 AND projectionRow.role IN ('STUDENT','TEACHER','DEPUTY')
   AND NOT EXISTS(SELECT 1 FROM retained.DeviceBindings localBinding WHERE localBinding.userId=projectionRow.id)
   AND EXISTS(SELECT 1 FROM main.Users authoritative JOIN main.DeviceBindings sourceBinding
    ON sourceBinding.userId=authoritative.id
    WHERE authoritative.id=projectionRow.id AND authoritative.publicKey IS NOT NULL AND length(authoritative.publicKey)>0
    AND sourceBinding.active=1 AND sourceBinding.revision>0
    AND CAST(sourceBinding.publicKey AS BLOB)=CAST(authoritative.publicKey AS BLOB) AND $same)"""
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
   typed(quoted(name))
  }
  return "SELECT 1 FROM (SELECT $projection FROM retained.$target EXCEPT SELECT $projection FROM main.$target) LIMIT 1"
 }

 // Keep integer, real, text and BLOB distinct and compare TEXT as bytes, not collations.
 private fun typed(col:String)="typeof($col),CASE WHEN typeof($col)='text' THEN CAST($col AS BLOB) ELSE $col END"

 private fun quoted(identifierValue:String):String{
  require(identifier.matches(identifierValue))
  return "\"$identifierValue\""
 }
}
