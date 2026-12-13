package com.hader.attendance

internal data class TimetableCatalogProposal(
 val teachers:List<String>,
 val subjects:List<Pair<String,String>>,
 val additionalLinks:List<Pair<String,String>>,
 val jointLectures:List<String>,
){
 val hasChanges get()=teachers.isNotEmpty()||subjects.isNotEmpty()||additionalLinks.isNotEmpty()||jointLectures.isNotEmpty()
}

internal object TimetableCatalogReview {
 fun propose(review:CatalogReview):TimetableCatalogProposal {
  require(review.draft.kind==DraftKind.TIMETABLE)
  val context=review.draft.context
  val chosen=review.rows.filter{it.selected}
  require(chosen.size in 1..5000){"حدد صفًا واحدًا على الأقل"}
  val newTeachers=linkedSetOf<String>()
  val newSubjects=linkedMapOf<String,String>()
  val links=linkedSetOf<Pair<String,String>>()

  fun match(value:String,all:List<CatalogRef>,active:List<CatalogRef>,label:String):CatalogRef?{
   require(value.isNotBlank()&&value.length<=200&&value.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}){"اسم "+label+" غير صالح"}
   val candidates=all.filter{Rules.normalized(it.name)==Rules.normalized(value)}
   if(candidates.isEmpty())return null
   val found=candidates.singleOrNull()
   require(found!=null&&found.name.trim()==value&&active.any{it.id==found.id}){"هوية "+label+" ملتبسة أو مؤرشفة: "+value}
   return found
  }

  for(row in chosen){
   val teacher=row.fields.getValue("teacher")
   val subject=row.fields.getValue("subject")
   val teacherRef=match(teacher,context.allTeachers,context.teachers,"الدكتور")
   val subjectRef=match(subject,context.allSubjects,context.subjects,"المادة")
   if(teacherRef==null)newTeachers.add(teacher)
   if(subjectRef==null){
    val primary=newSubjects.getOrPut(subject){teacher}
    if(primary!=teacher)links.add(subject to teacher)
   }else if(teacherRef==null||!context.teacherLinked(subjectRef,teacherRef.id)){
    links.add(subject to teacher)
   }
  }
  require(newTeachers.groupBy(Rules::normalized).values.none{it.size>1}&&
   newSubjects.keys.groupBy(Rules::normalized).values.none{it.size>1}){"راجع الأسماء الجديدة المتشابهة في الصفوف المحددة"}
  val joint=chosen.groupBy{it.fields-"teacher"}.values.filter{it.size>1}.map{rows->
   require(rows.size<=32&&rows.map{it.fields.getValue("teacher")}.distinct().size==rows.size){"صف مشترك مكرر أو عدد دكاترة كبير"}
   val fields=rows.first().fields
   val room=fields.getValue("room")
   require(context.activeRooms.count{it.name==room}==1){"اختر قاعة نشطة ومعرّفة للمحاضرة المشتركة: "+room}
   listOf(fields.getValue("subject"),fields.getValue("date"),fields.getValue("start"),room,
    rows.joinToString("، "){it.fields.getValue("teacher")}).joinToString(" • ")
  }
  val proposal=TimetableCatalogProposal(newTeachers.toList(),newSubjects.toList(),links.toList(),joint)
  val virtualTeachers=context.teachers+proposal.teachers.mapIndexed{i,name->CatalogRef("proposal-teacher-"+i,name)}
  val byTeacher=virtualTeachers.associateBy{it.name.trim()}
  val virtualSubjects=context.subjects+proposal.subjects.mapIndexed{i,(name,teacher)->
   CatalogRef("proposal-subject-"+i,name,byTeacher.getValue(teacher).id)
  }
  val bySubject=virtualSubjects.associateBy{it.name.trim()}
  val projectedLinks=context.teacherLinks.toMutableMap()
  for((subject,teacher) in proposal.additionalLinks){
   val subjectId=bySubject.getValue(subject).id
   projectedLinks[subjectId]=projectedLinks[subjectId].orEmpty()+byTeacher.getValue(teacher).id
  }
  val projected=context.copy(teachers=virtualTeachers,subjects=virtualSubjects,teacherLinks=projectedLinks)
  review.copy(draft=review.draft.copy(context=projected)).plan(allowJoint=true)
  return proposal
 }
}
