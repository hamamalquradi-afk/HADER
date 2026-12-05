package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
class NavigationStateTest {
 @Test fun nestedParentRestoresSearchAndPosition(){
  val n=NavigationState()
  val terms=Route(Page.TERMS)
  val list=Route(Page.SCHEDULES,term="term")
  val detail=Route(Page.SCHEDULE_DETAIL,term="term",id="schedule")
  n.visit(terms);n.visit(list);n.remember(Position(120,3,-8));n.visit(detail)
  assertEquals(list,n.previous!!.route)
  assertEquals(Position(120,3,-8),n.visit(list).position)
  assertEquals(terms,n.previous!!.route)
  n.visit(terms);assertEquals(Page.HOME,n.previous!!.route.page)
 }
 @Test fun refreshAndSearchReplaceRatherThanPush(){
  val n=NavigationState();val r=Route(Page.STUDENTS,query="synthetic")
  n.visit(r);n.remember(Position(10,1,-3));assertEquals(Position(10,1,-3),n.visit(r).position)
  n.visit(r.copy(query="new"));assertEquals(Page.HOME,n.previous!!.route.page)
  assertEquals(Position(),n.current.position)
  n.visit(Route(Page.HOME));assertNull(n.previous)
 }
 @Test fun previewNeverPersistedAndQueriesRedacted(){
  val n=NavigationState();n.visit(Route(Page.STUDENTS,query="private"));n.visit(Route(Page.IMPORT_PREVIEW))
  val saved=n.safeEntries();assertEquals(2,saved.size);assertEquals("",saved.last().route.query)
  val restored=NavigationState();restored.restore(saved);assertEquals(Page.STUDENTS,restored.current.route.page)
  assertEquals(Page.HOME,restored.previous!!.route.page)
 }
 @Test fun revisionReplacesDetail(){
  val n=NavigationState();val list=Route(Page.SCHEDULES,term="t")
  n.visit(list);n.visit(Route(Page.SCHEDULE_DETAIL,term="t",id="old"))
  n.visit(Route(Page.SCHEDULE_DETAIL,term="t",id="new"))
  assertEquals(list,n.previous!!.route);n.visit(list);assertEquals(Page.HOME,n.previous!!.route.page)
 }
 @Test fun homeRefreshPreservesScrollButHomeResetDropsChildren(){
  val n=NavigationState();n.remember(Position(150,0,0))
  assertEquals(150,n.visit(Route(Page.HOME)).position.scroll)
  n.visit(Route(Page.STUDENTS));n.visit(Route(Page.HOME))
  assertNull(n.previous);assertEquals(Position(),n.current.position)
 }
 @Test fun configurationRetainsSearchInMemoryButProcessRestoreRedacts(){
  val n=NavigationState();val r=Route(Page.STUDENTS,query="00007")
  n.visit(r);n.remember(Position(41,2,-4));n.visit(Route(Page.IMPORT_PREVIEW))
  val restored=NavigationState();restored.restore(n.retainedEntries(),inMemory=true)
  assertEquals(r,restored.current.route);assertEquals(Position(41,2,-4),restored.current.position)
  assertEquals(Page.HOME,restored.previous!!.route.page)
  val process=NavigationState();process.restore(n.safeEntries());assertEquals("",process.current.route.query)
  try{process.restore(n.retainedEntries());fail("Sensitive query accepted from serialized state")}
  catch(_:IllegalArgumentException){}
 }
 @Test fun restoreRejectsTransientRoute(){
  val n=NavigationState()
  try{n.restore(listOf(RouteEntry(Route(Page.HOME)),RouteEntry(Route(Page.IMPORT_PREVIEW))));fail("Transient preview restored")}
  catch(_:IllegalArgumentException){}
 }
}
