package com.hader.attendance

import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleHistoryTest {
 @Test fun historicalLabelsNeverFollowCatalogRenames(){
  assertEquals("Original",ScheduleHistory.subjectLabel(false,"Original","Renamed"))
  assertEquals("اسم المادة التاريخي غير محفوظ",ScheduleHistory.subjectLabel(false,null,"Before"))
  assertEquals("اسم المادة التاريخي غير محفوظ",ScheduleHistory.subjectLabel(false,null,"After"))
  assertEquals("اسم المادة التاريخي غير محفوظ",ScheduleHistory.subjectLabel(false,null,null))
 }
 @Test fun draftsPreferCurrentCatalog(){
  assertEquals("New",ScheduleHistory.subjectLabel(true,"Old","New"))
  assertEquals("Old",ScheduleHistory.subjectLabel(true,"Old",null))
  assertEquals("مادة",ScheduleHistory.subjectLabel(true,null,null))
 }
}
