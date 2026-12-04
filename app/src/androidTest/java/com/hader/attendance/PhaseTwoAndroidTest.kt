package com.hader.attendance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class PhaseTwoAndroidTest {
 private lateinit var db:HaderDatabase
 private lateinit var svc:Administration
 private lateinit var key:DeviceIdentity
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 @Before fun setup(){db=Room.inMemoryDatabaseBuilder(context,HaderDatabase::class.java).build();key=DeviceIdentity();svc=Administration(db,key);svc.createGroup("Synthetic group","Synthetic owner")}
 @After fun close(){db.close()}
 @Test fun keystoreSignAndReject(){val m=DeviceIdentity.nonce();val s=key.sign(m);assertTrue(DeviceIdentity.verify(key.publicKey,m,s));assertFalse(DeviceIdentity.verify(key.publicKey,m+"x",s));assertEquals(key.publicKey,DeviceIdentity().publicKey)}
 @Test fun students500AndUnique(){svc.importStudents((1..500).map{ImportRow("طالب "+it,it.toString().padStart(5,'0'))});assertEquals(500,svc.students().size);assertEquals(1,svc.students("00001").size);assertThrows(IllegalArgumentException::class.java){svc.addStudent("duplicate","00001")};val s=svc.students("00001").single();svc.updateStudent(s.id,"اسم معدل",s.universityId,false);assertFalse(svc.students("00001").single().active)}
 @Test fun scheduleAndHistory(){val t=svc.createTerm("Term");val teacher=svc.addTeacher("Teacher");val sub=svc.addSubject(t.id,teacher.id,"Subject");val w=LocalDate.of(2026,12,5);val s=svc.newSchedule(t.id,w,false);svc.putLecture(s.id,null,sub.id,w,480,540,"","SCHEDULED");svc.putLecture(s.id,null,sub.id,w,500,600,"","MAKEUP");assertThrows(IllegalArgumentException::class.java){svc.approve(s.id)};val second=svc.lectures(s.id).last();svc.putLecture(s.id,second.id,sub.id,w,500,600,"","CANCELLED");svc.approve(s.id);val next=svc.newSchedule(t.id,w.plusDays(7),true);assertEquals(1,svc.lectures(next.id).size);svc.archiveTerm(t.id);assertEquals("ARCHIVED",svc.terms().single().status);assertTrue(svc.auditLogs().any{it.operation=="ARCHIVE_TERM"})}
 @Test fun rejectionAndDelegation(){val student=svc.addStudent("Synthetic student","001");val c=svc.challenge(student.userId);assertThrows(IllegalArgumentException::class.java){svc.approveDevice(c.id,key.publicKey,"invalid",false)};val d=svc.createDeputy("Deputy",setOf("STUDENTS"));assertTrue(d.active);svc.revokeDeputy(d.id);assertFalse(svc.admins().single().active)}
 @Test fun persistenceAfterClose(){val name="phase2-test-"+java.util.UUID.randomUUID()+".db";try{val disk=Room.databaseBuilder(context,HaderDatabase::class.java,name).build();val s=Administration(disk,key);s.createGroup("Persist","Owner");s.addStudent("Saved","0001");disk.close();val reopened=Room.databaseBuilder(context,HaderDatabase::class.java,name).build();try{assertEquals("Saved",Administration(reopened,key).students().single().name)}finally{reopened.close()}}finally{context.deleteDatabase(name)}}
 @Test fun foreignKeyEnforced(){assertThrows(android.database.sqlite.SQLiteConstraintException::class.java){db.dao().student(Student("bad","missing","missing","Bad","001",true))}}
 @Test fun actualRoleDenial(){val d=db.dao();val a=svc.actor()!!;val g=a.groupId;d.updateUser(a.copy(role=Rules.STUDENT));assertThrows(IllegalArgumentException::class.java){svc.students()};assertThrows(IllegalArgumentException::class.java){svc.createDeputy("No",setOf("STUDENTS"))};assertThrows(IllegalArgumentException::class.java){svc.auditLogs()};assertEquals(g,svc.actor()!!.groupId)}
}
