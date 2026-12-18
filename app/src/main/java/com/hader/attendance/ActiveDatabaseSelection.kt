package com.hader.attendance

internal object ActiveDatabaseSelection {
 private val restoredName=Regex("hader-restored-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.db")

 fun resolve(restored:String?,exists:(String)->Boolean):String =
  if(restored==null)"hader.db" else requireRestored(restored,exists)

 fun requireRestored(name:String,exists:(String)->Boolean):String{
  check(restoredName.matches(name)){"اسم قاعدة البيانات المستعادة غير صالح"}
  check(exists(name)){"تعذر العثور على قاعدة البيانات المستعادة. لم تُنشأ قاعدة بديلة."}
  return name
 }
}
