package com.hader.attendance

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.room.migration.Migration
import android.content.Context

// Branch-only Room model used to compare generated fresh-install DDL with
// the migrated staging database. HaderDatabase still opens Schema 3.
@Entity(tableName="StudyGroups")
internal data class V4StudyGroup(@PrimaryKey val id:String, val name:String, val ownerKey:String, val createdAt:Long,val program:String?,val level:String?)
@Entity(tableName="Roles")
internal data class V4Role(@PrimaryKey val id:String)
@Entity(tableName="Permissions")
internal data class V4Permission(@PrimaryKey val id:String)
@Entity(tableName="Users", foreignKeys=[ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),ForeignKey(entity=V4Role::class,parentColumns=["id"],childColumns=["role"])], indices=[Index("groupId"),Index("role"),Index(value=["groupId","publicKey"],unique=true)])
internal data class V4User(@PrimaryKey val id:String,val groupId:String,val name:String,val role:String,val publicKey:String?,val active:Boolean,val createdAt:Long)
@Entity(tableName="Students",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("userId",unique=true),Index(value=["groupId","universityId"],unique=true),Index(value=["groupId","name"])])
internal data class V4Student(@PrimaryKey val id:String,val userId:String,val groupId:String,val name:String,val universityId:String,val active:Boolean)
@Entity(tableName="Teachers",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("userId",unique=true),Index(value=["groupId","name"])])
internal data class V4Teacher(@PrimaryKey val id:String,val userId:String,val groupId:String,val name:String,val active:Boolean)
@Entity(tableName="AcademicTerms",foreignKeys=[ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],indices=[Index("groupId")])
internal data class V4AcademicTerm(@PrimaryKey val id:String,val groupId:String,val name:String,val status:String,val createdAt:Long)
@Entity(tableName="Subjects",foreignKeys=[ForeignKey(entity=V4AcademicTerm::class,parentColumns=["id"],childColumns=["termId"])],indices=[Index("termId"),Index(value=["termId","name"],unique=true)])
internal data class V4Subject(@PrimaryKey val id:String,val termId:String,val name:String,val active:Boolean,val membershipMode:String)
@Entity(tableName="Delegations",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"]),ForeignKey(entity=V4Permission::class,parentColumns=["id"],childColumns=["permissionId"]),ForeignKey(entity=V4Subject::class,parentColumns=["id"],childColumns=["subjectId"])],indices=[Index("userId"),Index("permissionId"),Index("subjectId")])
internal data class V4Delegation(@PrimaryKey val id:String,val userId:String,val permissionId:String,val subjectId:String?,val active:Boolean,val createdAt:Long)
@Entity(tableName="WeeklySchedules",foreignKeys=[ForeignKey(entity=V4AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["actorId"])],indices=[Index("actorId"),Index("baseScheduleId"),Index(value=["termId","weekStart","revision"],unique=true)])
internal data class V4WeeklySchedule(@PrimaryKey val id:String,val termId:String,val weekStart:String,val revision:Int,val status:String,val actorId:String,val updatedAt:Long,val baseScheduleId:String?,val approvedAt:Long?)
@Entity(tableName="Lectures",foreignKeys=[ForeignKey(entity=V4WeeklySchedule::class,parentColumns=["id"],childColumns=["scheduleId"]),ForeignKey(entity=V4Subject::class,parentColumns=["id"],childColumns=["subjectId"])],indices=[Index(value=["scheduleId","date","startMinute"]),Index("subjectId"),Index(value=["scheduleId","logicalId"],unique=true)])
internal data class V4Lecture(@PrimaryKey val id:String,val scheduleId:String,val subjectId:String?,val date:String,val startMinute:Int,val endMinute:Int,val status:String,val logicalId:String,val eventType:String,val title:String?,val subjectLabelSnapshot:String?)
@Entity(tableName="DeviceBindings",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index("userId",unique=true),Index("publicKey",unique=true)])
internal data class V4DeviceBinding(@PrimaryKey val id:String,val userId:String,val publicKey:String,val revision:Long,val updatedAt:Long,@ColumnInfo(defaultValue="1") val active:Boolean=true)
@Entity(tableName="DeviceRevocations",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index(value=["userId","revision"],unique=true)])
internal data class V4DeviceRevocation(@PrimaryKey val id:String,val userId:String,val revokedKey:String,val revision:Long,val reason:String,val signedNotice:String,val createdAt:Long)
@Entity(tableName="AuditLogs",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["actorId"])],indices=[Index("actorId"),Index("createdAt")])
internal data class V4AuditLog(@PrimaryKey val id:String,val actorId:String,val operation:String,val targetId:String,val reason:String,val createdAt:Long)
@Entity(tableName="AttendanceSessions",foreignKeys=[ForeignKey(entity=V4Lecture::class,parentColumns=["id"],childColumns=["lectureId"])],indices=[Index("lectureId")])
internal data class V4AttendanceSession(@PrimaryKey val id:String,val lectureId:String,val createdAt:Long,val status:String)
@Entity(tableName="AttendanceRecords",foreignKeys=[ForeignKey(entity=V4AttendanceSession::class,parentColumns=["id"],childColumns=["sessionId"]),ForeignKey(entity=V4Student::class,parentColumns=["id"],childColumns=["studentId"])],indices=[Index("studentId"),Index(value=["sessionId","studentId"],unique=true)])
internal data class V4AttendanceRecord(@PrimaryKey val id:String,val sessionId:String,val studentId:String,val status:String,val createdAt:Long)
@Entity(tableName="EnrollmentChallenges",foreignKeys=[ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"])],indices=[Index("userId")])
internal data class V4EnrollmentChallenge(@PrimaryKey val id:String,val userId:String,val nonce:String,val expiresAt:Long,val consumed:Boolean)
@Entity(tableName="OwnershipTransfers",foreignKeys=[ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["candidateId"])],indices=[Index("groupId"),Index("candidateId")])
internal data class V4OwnershipTransfer(@PrimaryKey val id:String,val groupId:String,val candidateId:String,val signedOffer:String,val status:String,val createdAt:Long)

@Entity(tableName="Subgroups", foreignKeys=[ForeignKey(entity=V4AcademicTerm::class,parentColumns=["id"],childColumns=["termId"])], indices=[Index("termId"),Index(value=["termId","labelKey"],unique=true)])
internal data class V4Subgroup(@PrimaryKey val id:String,val termId:String,val label:String,val labelKey:String,val active:Boolean,val createdAt:Long)

@Entity(tableName="StudentSubgroups", primaryKeys=["studentId","subgroupId","validFrom"],
    foreignKeys=[ForeignKey(entity=V4Student::class,parentColumns=["id"],childColumns=["studentId"]),ForeignKey(entity=V4Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"])],
    indices=[Index(value=["subgroupId","validUntil"]),Index(value=["studentId","validUntil"])])
internal data class V4StudentSubgroup(val studentId:String,val subgroupId:String,val validFrom:Long,val validUntil:Long?)

@Entity(tableName="SubjectMemberships", primaryKeys=["studentId","subjectId","validFrom"],
    foreignKeys=[ForeignKey(entity=V4Student::class,parentColumns=["id"],childColumns=["studentId"]),ForeignKey(entity=V4Subject::class,parentColumns=["id"],childColumns=["subjectId"])],
    indices=[Index(value=["subjectId","validUntil"]),Index(value=["studentId","validUntil"])])
internal data class V4SubjectMembership(val studentId:String,val subjectId:String,val validFrom:Long,val validUntil:Long?,val enrollmentType:String)

@Entity(tableName="SubjectTeachers", primaryKeys=["subjectId","teacherId","validFrom"],
    foreignKeys=[ForeignKey(entity=V4Subject::class,parentColumns=["id"],childColumns=["subjectId"]),ForeignKey(entity=V4Teacher::class,parentColumns=["id"],childColumns=["teacherId"])],
    indices=[Index(value=["teacherId","validUntil"]),Index(value=["subjectId","validUntil"])])
internal data class V4SubjectTeacher(val subjectId:String,val teacherId:String,val validFrom:Long,val validUntil:Long?,val origin:String)

@Entity(tableName="Rooms", foreignKeys=[ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"])],
    indices=[Index("groupId"),Index(value=["groupId","labelKey"],unique=true)])
internal data class V4Room(@PrimaryKey val id:String,val groupId:String,val label:String,val labelKey:String,val active:Boolean,val createdAt:Long)

@Entity(tableName="LectureAssignments",
    foreignKeys=[ForeignKey(entity=V4Lecture::class,parentColumns=["id"],childColumns=["lectureId"]),
        ForeignKey(entity=V4Teacher::class,parentColumns=["id"],childColumns=["teacherId"]),
        ForeignKey(entity=V4Room::class,parentColumns=["id"],childColumns=["roomId"]),
        ForeignKey(entity=V4Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"])],
    indices=[Index("lectureId"),Index("teacherId"),Index("roomId"),Index("subgroupId")])
internal data class V4LectureAssignment(@PrimaryKey val id:String,val lectureId:String,val teacherId:String?,val roomId:String?,
    val subgroupId:String?,val teacherLabelSnapshot:String?,val roomLabelSnapshot:String?,val subgroupLabelSnapshot:String?)

@Entity(tableName="ImportBatches",
    foreignKeys=[ForeignKey(entity=V4StudyGroup::class,parentColumns=["id"],childColumns=["groupId"]),
        ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["actorId"]),
        ForeignKey(entity=V4AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),
        ForeignKey(entity=V4WeeklySchedule::class,parentColumns=["id"],childColumns=["scheduleId"])],
    indices=[Index(value=["groupId","createdAt"]),Index("actorId"),Index("termId"),Index("scheduleId"),
        Index(value=["groupId","kind","targetKey","planSha256"],unique=true)])
internal data class V4ImportBatch(@PrimaryKey val id:String,val groupId:String,val actorId:String,val kind:String,val format:String,
    val sourceSha256:String,val profileVersion:String,val targetKey:String,val termId:String?,val scheduleId:String?,
    val planSha256:String?,val totalCount:Int,val selectedCount:Int,val savedCount:Int,val rejectedCount:Int,
    val status:String,val createdAt:Long,val confirmedAt:Long?)

@Entity(tableName="ImportItems",
    foreignKeys=[ForeignKey(entity=V4ImportBatch::class,parentColumns=["id"],childColumns=["batchId"]),
        ForeignKey(entity=V4Student::class,parentColumns=["id"],childColumns=["studentId"]),
        ForeignKey(entity=V4Teacher::class,parentColumns=["id"],childColumns=["teacherId"]),
        ForeignKey(entity=V4Subject::class,parentColumns=["id"],childColumns=["subjectId"]),
        ForeignKey(entity=V4Lecture::class,parentColumns=["id"],childColumns=["lectureId"]),
        ForeignKey(entity=V4Subgroup::class,parentColumns=["id"],childColumns=["subgroupId"]),
        ForeignKey(entity=V4AcademicTerm::class,parentColumns=["id"],childColumns=["termId"]),
        ForeignKey(entity=V4User::class,parentColumns=["id"],childColumns=["userId"])],
    indices=[Index("batchId"),Index("studentId"),Index("teacherId"),Index("subjectId"),
        Index("lectureId"),Index("subgroupId"),Index("termId"),Index("userId")])
internal data class V4ImportItem(@PrimaryKey val id:String,val batchId:String,val sourcePage:Int?,val sourceRow:Int?,val sourceCell:String?,
    val resolution:String,val reasonCode:String?,val candidateName:String?,val candidateNumber:String?,val studentId:String?,
    val teacherId:String?,val subjectId:String?,val lectureId:String?,val subgroupId:String?,val termId:String?,val userId:String?)

@Database(
    entities = [
        V4StudyGroup::class,V4Role::class,V4Permission::class,
        V4User::class,V4Student::class,V4Teacher::class,
        V4AcademicTerm::class,V4Subject::class,V4Delegation::class,
        V4WeeklySchedule::class,V4Lecture::class,V4DeviceBinding::class,
        V4DeviceRevocation::class,V4AuditLog::class,V4AttendanceSession::class,
        V4AttendanceRecord::class,V4EnrollmentChallenge::class,V4OwnershipTransfer::class,
        V4Subgroup::class,V4StudentSubgroup::class,V4SubjectMembership::class,
        V4SubjectTeacher::class,V4Room::class,V4LectureAssignment::class,
        V4ImportBatch::class,V4ImportItem::class,
    ],
    version = 4,
    exportSchema = true,
)
internal abstract class Schema4ProbeDatabase : RoomDatabase() {
    abstract fun probe(): Schema4ProbeReadDao
    abstract fun legacySchedule(): Schema4LegacyScheduleReadDao
    abstract fun approvalChecks(): Schema4ApprovalCheckDao

    companion object {
        private val probeMigration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                LegacyScheduleV4.applyInTransaction(LegacyScheduleAndroidDatabase(db))
            }
        }

        fun openMigratingProbe(context: Context, name: String, factory: SupportSQLiteOpenHelper.Factory): Schema4ProbeDatabase {
            require(name.startsWith("schema4-probe-")) { "Only isolated test databases are supported" }
            return Room.databaseBuilder(context, Schema4ProbeDatabase::class.java, name)
                .openHelperFactory(factory)
                .addMigrations(probeMigration)
                .build()
        }

        fun freshInMemory(context: Context): Schema4ProbeDatabase =
            Room.inMemoryDatabaseBuilder(context, Schema4ProbeDatabase::class.java)
                .addCallback(object : RoomDatabase.Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val adapter = LegacyScheduleAndroidDatabase(db)
                        Schema4MembershipDraft.installGuards(adapter)
                        Schema4ImportHistoryDraft.installGuards(adapter)
                        Schema4ScheduleAssignmentGuards.install(adapter)
                        Schema4ScheduleHistoryGuards.install(adapter)
                    }
                }).build()
    }
}

@Dao
internal interface Schema4ProbeReadDao {
    @Query("SELECT count(*) FROM Subjects")
    fun subjectCount(): Int
}
