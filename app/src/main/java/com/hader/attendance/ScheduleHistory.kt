package com.hader.attendance

/** Historical labels must never be reconstructed from a mutable catalog. */
internal object ScheduleHistory {
 fun subjectLabel(draft:Boolean,snapshot:String?,current:String?):String =
  if(draft) current?:snapshot?:"مادة" else snapshot?:"اسم المادة التاريخي غير محفوظ"
}
