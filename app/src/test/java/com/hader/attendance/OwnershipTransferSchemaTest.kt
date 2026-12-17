package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class OwnershipTransferSchemaTest {
 @Test fun transferRecognizesOnlyCompleteCanonicalGuardDefinitions(){
  val definitions=mutableListOf<String>()
  SchemaFour.emitTriggers{definitions.add(it)}
  SchemaFour.emitPeriodGuards{definitions.add(it)}
  SchemaFive.emitTriggers{definitions.add(it)}
  val names=definitions.map{
   OwnershipSnapshotSanitizer.canonicalTransferTrigger(it).removePrefix("CREATE TRIGGER ").substringBefore(' ')
  }
  assertEquals(20,definitions.size)
  assertEquals(definitions.size,names.toSet().size)
  definitions.zip(names).forEach{(sql,name)->
   val stored=sql.replaceFirst("CREATE TRIGGER IF NOT EXISTS ","CREATE TRIGGER ").removeSuffix(";")
   assertTrue(OwnershipSnapshotSanitizer.isApprovedTransferTrigger(name,stored))
   assertFalse(OwnershipSnapshotSanitizer.isApprovedTransferTrigger(name,stored.replace("CREATE TRIGGER ","CREATE TEMP TRIGGER ")))
   assertFalse(OwnershipSnapshotSanitizer.isApprovedTransferTrigger(name,stored.replace(" END"," SELECT 1; END")))
   // A known identifier alone is not trusted.
   assertFalse(OwnershipSnapshotSanitizer.isApprovedTransferTrigger("not_"+name,stored))
  }
 }
}
