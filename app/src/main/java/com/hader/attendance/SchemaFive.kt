package com.hader.attendance
import androidx.sqlite.db.SupportSQLiteDatabase

/** V4's student rows retain historical group-roster semantics. No scope inferred from names. */
internal object SchemaFive{
 fun install(db:SupportSQLiteDatabase)=emitTriggers{db.execSQL(it)}
 internal fun emitTriggers(emit:(String)->Unit){
  emit("CREATE TRIGGER IF NOT EXISTS hader_student_scope_insert BEFORE INSERT ON Students WHEN NEW.enrollmentScope NOT IN ('GROUP_REGULAR','SUBJECT_ONLY') BEGIN SELECT RAISE(ABORT,'Invalid enrollment scope'); END")
  emit("CREATE TRIGGER IF NOT EXISTS hader_student_scope_immutable BEFORE UPDATE OF enrollmentScope ON Students WHEN OLD.enrollmentScope<>NEW.enrollmentScope BEGIN SELECT RAISE(ABORT,'Enrollment scope cannot be changed implicitly'); END")
 }
}
