package com.hader.attendance

internal enum class ImportPickerDecision { IGNORE, RETRY, OPEN }
internal data class ImportPickerScope(val route:Route,val actorId:String?)

internal fun decideImportPickerResult(
 selected:Boolean,uriAvailable:Boolean,busy:Boolean,
 pending:ImportPickerScope?,current:ImportPickerScope
):ImportPickerDecision {
 if(!selected)return ImportPickerDecision.IGNORE
 if(!uriAvailable||busy||pending?.actorId==null||pending!=current)return ImportPickerDecision.RETRY
 return ImportPickerDecision.OPEN
}
