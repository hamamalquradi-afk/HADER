package com.hader.attendance

import androidx.room.*

// Schema 4 foundation. Legacy subject/lecture fields remain compatibility projections.
@Entity(tableName="Subgroups",primaryKeys=["id"],foreignKeys=[ForeignKey(entity=AcademicTerm::class,parentColumns=["id"],childColumns=["termId"])],indices=[Index(value=["termId"]),Index(value=["termId","labelKey"],unique=true)])
data class Subgroup(val id:String,val termId:String,val label:String,val labelKey:String,val active:Boolean,val createdAt:Long)

@Entity(tableName="StudentSubgroups",primaryKeys=["studentId","subgroupId","validFrom"],foreignKeys=[ForeignKey(entity=Student::class,parentColumns=["id"],childColumns=["studentId"]),ForeignKey(entity=Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"])],indices=[Index(value=["subgroupId","validUntil"]),Index(value=["studentId","validUntil"])])
data class StudentSubgroup(val studentId:String,val subgroupId:String,val validFrom:Long,val validUntil:Long?)

@Entity(tableName="SubjectMemberships",primaryKeys=["studentId","subjectId","validFrom"],foreignKeys=[ForeignKey(entity=Student::class,parentColumns=["id"],childColumns=["studentId"]),ForeignKey(entity=Subject::class,parentColumns=["id"],childColumns=["subjectId"])],indices=[Index(value=["subjectId","validUntil"]),Index(value=["studentId","validUntil"])])
data class SubjectMembership(val studentId:String,val subjectId:String,val validFrom:Long,val validUntil:Long?,val enrollmentType:String)

@Entity(tableName="SubjectTeachers",primaryKeys=["subjectId","teacherId","validFrom"],foreignKeys=[ForeignKey(entity=Subject::class,parentColumns=["id"],childColumns=["subjectId"]),ForeignKey(entity=Teacher::class,parentColumns=["id"],childColumns=["teacherId"])],indices=[Index(value=["teacherId","validUntil"]),Index(value=["subjectId","validUntil"])])
data class SubjectTeacher(val subjectId:String,val teacherId:String,val validFrom:Long,val validUntil:Long?,val origin:String)

@Entity(tableName="Rooms",primaryKeys=["id"],foreignKeys=[ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index(value=["groupId"]),Index(value=["groupId","labelKey"],unique=true)])
data class RoomRecord(val id:String,val groupId:String,val label:String,val labelKey:String,val active:Boolean,val createdAt:Long)

@Entity(tableName="LectureAssignments",primaryKeys=["id"],foreignKeys=[ForeignKey(entity=Lecture::class,parentColumns=["id"],childColumns=["lectureId"]),ForeignKey(entity=Teacher::class,parentColumns=["id"],childColumns=["teacherId"]),ForeignKey(entity=RoomRecord::class,parentColumns=["id"],childColumns=["roomId"]),ForeignKey(entity=Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"])],indices=[Index(value=["lectureId"]),Index(value=["teacherId"]),Index(value=["roomId"]),Index(value=["subgroupId"])])
data class LectureAssignment(val id:String,val lectureId:String,val teacherId:String?,val roomId:String?,val subgroupId:String?,val teacherLabelSnapshot:String?,val roomLabelSnapshot:String?,val subgroupLabelSnapshot:String?)

@Entity(tableName="ImportBatches",primaryKeys=["id"],foreignKeys=[ForeignKey(entity=StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["actorId"]),ForeignKey(entity=AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),ForeignKey(entity=WeeklySchedule::class,parentColumns=["id"],childColumns=["scheduleId"])],indices=[Index(value=["groupId","createdAt"]),Index(value=["actorId"]),Index(value=["termId"]),Index(value=["scheduleId"]),Index(value=["groupId","kind","targetKey","planSha256"],unique=true)])
data class ImportBatch(val id:String,val groupId:String,val actorId:String,val kind:String,val format:String,val sourceSha256:String,val profileVersion:String,val targetKey:String,val termId:String?,val scheduleId:String?,val planSha256:String?,val totalCount:Int,val selectedCount:Int,val savedCount:Int,val rejectedCount:Int,val status:String,val createdAt:Long,val confirmedAt:Long?)

@Entity(tableName="ImportItems",primaryKeys=["id"],foreignKeys=[ForeignKey(entity=ImportBatch::class,parentColumns=["id"],childColumns=["batchId"]),ForeignKey(entity=Student::class,parentColumns=["id"],childColumns=["studentId"]),ForeignKey(entity=Teacher::class,parentColumns=["id"],childColumns=["teacherId"]),ForeignKey(entity=Subject::class,parentColumns=["id"],childColumns=["subjectId"]),ForeignKey(entity=Lecture::class,parentColumns=["id"],childColumns=["lectureId"]),ForeignKey(entity=Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"]),ForeignKey(entity=AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),ForeignKey(entity=User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index(value=["batchId"]),Index(value=["studentId"]),Index(value=["teacherId"]),Index(value=["subjectId"]),Index(value=["lectureId"]),Index(value=["subgroupId"]),Index(value=["termId"]),Index(value=["userId"])])
data class ImportItem(val id:String,val batchId:String,val sourcePage:Int?,val sourceRow:Int?,val sourceCell:String?,val resolution:String,val reasonCode:String?,val candidateName:String?,val candidateNumber:String?,val studentId:String?,val teacherId:String?,val subjectId:String?,val lectureId:String?,val subgroupId:String?,val termId:String?,val userId:String?)

