package com.hader.attendance

import org.junit.Assert.*
import org.junit.Test

class ActiveDatabaseSelectionTest{
 private val restored="hader-restored-01234567-89ab-4def-89ab-0123456789ab.db"

 @Test fun firstInstallRetainsDefaultDatabase(){
  assertEquals("hader.db",ActiveDatabaseSelection.resolve(null){error("default selection should not require a file")})
 }

 @Test fun selectedRestoreHasToExist(){
  assertEquals(restored,ActiveDatabaseSelection.resolve(restored){it==restored})
  assertThrows(IllegalStateException::class.java){ActiveDatabaseSelection.resolve(restored){false}}
 }

 @Test fun invalidSelectionCannotReachDisk(){
  listOf("","../hader.db","hader.db", "hader-restored-"+"-".repeat(36)+".db").forEach{bad->
   assertThrows(IllegalStateException::class.java){
    ActiveDatabaseSelection.resolve(bad){error("invalid name should not reach storage")}
   }
  }
 }
}
