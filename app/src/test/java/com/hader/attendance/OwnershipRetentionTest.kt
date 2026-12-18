package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class OwnershipRetentionTest {
 @Test fun projectsExactTypesAndBytesInLocalToIncomingDirection(){
  val sql=OwnershipRetention.missingRowsQuery("AttendanceRecords",listOf("id","proof"))
  assertTrue(sql.contains("typeof(\"proof\"),CASE WHEN typeof(\"proof\")='text' THEN CAST(\"proof\" AS BLOB)"))
  assertTrue(sql.contains("FROM retained.\"AttendanceRecords\" EXCEPT SELECT"))
  assertTrue(sql.endsWith("FROM main.\"AttendanceRecords\") LIMIT 1"))
 }
 @Test fun rejectsMalformedIdentifiersAndAmbiguousColumns(){
  for(table in listOf("retained.Users","Users; DELETE", "x\"","")){
   assertThrows(IllegalArgumentException::class.java){OwnershipRetention.missingRowsQuery(table,listOf("id"))}
  }
  assertThrows(IllegalArgumentException::class.java){OwnershipRetention.missingRowsQuery("Users",listOf("id","id"))}
  assertThrows(IllegalArgumentException::class.java){OwnershipRetention.missingRowsQuery("Users",listOf("id","x\""))}
  assertThrows(IllegalArgumentException::class.java){OwnershipRetention.missingRowsQuery("Users",emptyList())}
 }
}
