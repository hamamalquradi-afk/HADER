package com.hader.attendance

/** Order: process transition lock, Room transaction, then short durable marker/selector check. */
internal object DatabaseTransition {
 @Synchronized fun <T> exclusive(action:()->T):T=action()
}
