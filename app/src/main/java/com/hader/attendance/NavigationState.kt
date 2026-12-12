package com.hader.attendance

/** UI-only route history. No database writes or credentials. */
internal enum class Page { HOME, JOIN, STUDENTS, CANDIDATES, TEACHERS, TERMS, SUBJECTS, ADMINS, SCHEDULES, SCHEDULE_DETAIL, TODAY, WEEK, AUDIT, IMPORT_HISTORY, SUBGROUPS, SUBGROUP_MEMBERS, SUBJECT_MEMBERS, SUBJECT_TEACHERS, ROOMS, ATTENDANCE, ATTENDANCE_ARCHIVE, IMPORT_PREVIEW }
internal data class Route(val page:Page,val term:String?=null,val id:String?=null,val query:String="",val offset:Int=0)
internal data class Position(val scroll:Int=0,val first:Int=0,val top:Int=0)
internal data class RouteEntry(val route:Route,val position:Position=Position())
internal class NavigationState {
 private val entries=mutableListOf(RouteEntry(Route(Page.HOME)))
 val current get()=entries.last()
 val previous get()=entries.getOrNull(entries.lastIndex-1)
 fun remember(position:Position){entries[entries.lastIndex]=current.copy(position=position)}
 fun visit(route:Route):RouteEntry {
  if(route.page==Page.HOME){if(current.route!=route){entries.clear();entries.add(RouteEntry(route))};return current}
  if(current.route.page==route.page){
   if(current.route!=route)entries[entries.lastIndex]=RouteEntry(route)
   return current
  }
  val ancestor=entries.indexOfLast{it.route==route}
  if(ancestor>=0){while(entries.lastIndex>ancestor)entries.removeAt(entries.lastIndex)}
  else {require(entries.size<32){"تنقل زائد"};entries.add(RouteEntry(route))}
  return current
 }
 // Sensitive queries and transient previews are never put into a saved Bundle.
 fun safeEntries():List<RouteEntry> = entries.takeWhile{it.route.page!=Page.IMPORT_PREVIEW}.map{
  if(it.route.query.isNotEmpty()) RouteEntry(it.route.copy(query="")) else it
 }
 // Non-configuration instance is RAM only; never serialize queries or preview rows.
 fun retainedEntries():List<RouteEntry> = entries.takeWhile{it.route.page!=Page.IMPORT_PREVIEW}.toList()
 fun restore(saved:List<RouteEntry>,inMemory:Boolean=false){
  require(saved.isNotEmpty()&&saved.size<=32&&saved.first().route==Route(Page.HOME))
  require(saved.drop(1).none{it.route.page==Page.HOME||it.route.page==Page.IMPORT_PREVIEW||(!inMemory&&it.route.query.isNotEmpty())})
  entries.clear();entries.addAll(saved)
 }
}
