package com.hader.attendance

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DatabaseTransitionTest {
 @Test fun otherThreadCannotEnterUntilSelectorWorkCompletes(){
  val pool=Executors.newFixedThreadPool(2)
  val entered=CountDownLatch(1)
  val release=CountDownLatch(1)
  val attempted=CountDownLatch(1)
  val completed=CountDownLatch(1)
  try{
   val first=pool.submit {
    DatabaseTransition.exclusive{
     entered.countDown()
     check(release.await(5,TimeUnit.SECONDS))
    }
   }
   assertTrue(entered.await(5,TimeUnit.SECONDS))
   val second=pool.submit{
    attempted.countDown()
    DatabaseTransition.exclusive{completed.countDown()}
   }
   assertTrue(attempted.await(5,TimeUnit.SECONDS))
   assertFalse(completed.await(150,TimeUnit.MILLISECONDS))
   release.countDown()
   first.get(5,TimeUnit.SECONDS)
   second.get(5,TimeUnit.SECONDS)
   assertEquals(0L,completed.count)
  }finally{
   release.countDown()
   pool.shutdownNow()
  }
 }

 @Test fun nestedSameThreadOperationIsReentrant(){
  assertEquals(17,DatabaseTransition.exclusive{DatabaseTransition.exclusive{17}})
 }
}
