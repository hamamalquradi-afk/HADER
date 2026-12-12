package com.hader.attendance

internal object AttendanceRules {
 const val OPEN="OPEN"
 const val CLOSED="CLOSED"
 const val PENDING="PENDING"
 const val PRESENT="PRESENT"
 const val LATE="LATE"
 const val ABSENT="ABSENT"
 const val EXCUSED="EXCUSED"
 val finalStates=listOf(PRESENT,LATE,ABSENT,EXCUSED)
 const val WINDOW_MINUTES=30
 private const val WINDOW_MILLIS=WINDOW_MINUTES*60_000L

 fun status(openedAt:Long,markedAt:Long):String {
  require(openedAt>=0&&markedAt>=openedAt){"وقت الجهاز يسبق بداية الجلسة"}
  return if(markedAt-openedAt<WINDOW_MILLIS)PRESENT else LATE
 }
}

internal data class AttendanceEntry(val student:Student,val record:AttendanceRecord)
internal data class AttendanceView(val lecture:Lecture,val session:AttendanceSession?,val rows:List<AttendanceEntry>)

internal data class AttendanceArchiveEntry(val lecture:Lecture,val subject:String,val session:AttendanceSession,val ownStatus:String?=null)
