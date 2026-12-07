package com.hader.attendance

internal const val STUDENT_CSV_TEMPLATE_REQUEST=60
internal const val STUDENT_CSV_TEMPLATE_FILENAME="hader-students-template.csv"

internal data class StudentCsvTemplateRequest(val route:Route,val scope:ImportScope)

internal fun blankStudentCsvTemplate():ByteArray="name,university_id\r\n".toByteArray(Charsets.UTF_8)

internal fun decideStudentCsvTemplateResult(
 selected:Boolean,uriAvailable:Boolean,busy:Boolean,
 request:StudentCsvTemplateRequest?,current:ImportPickerScope
):ImportPickerDecision {
 val pending=request?.takeIf{it.route.page==Page.STUDENTS}?.let{ImportPickerScope(it.route,it.scope.actorId)}
 return decideImportPickerResult(selected,uriAvailable,busy,pending,current)
}
