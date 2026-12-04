package com.hader.attendance

/** Monotonic clock foundation only. No attendance sessions are started in Phase 02. */
object SessionClock {
 fun mark():Long=android.os.SystemClock.elapsedRealtime()
 fun elapsedSince(mark:Long):Long=(android.os.SystemClock.elapsedRealtime()-mark).coerceAtLeast(0)
}
