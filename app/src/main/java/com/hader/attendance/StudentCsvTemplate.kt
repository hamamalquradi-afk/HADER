package com.hader.attendance

internal const val STUDENT_CSV_TEMPLATE_REQUEST=60
internal const val STUDENT_CSV_TEMPLATE_FILENAME="hader-students-template.csv"

internal enum class StudentTemplateFormat(val mime:String,val filename:String,val savedMessage:String){
 CSV("text/csv",STUDENT_CSV_TEMPLATE_FILENAME,"تم حفظ القالب. اضبط عمود الرقم الجامعي كنص لحفظ الأصفار"),
 XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","hader-students-template.xlsx","تم حفظ قالب Excel. عمود الرقم الجامعي مهيأ كنص لحفظ الأصفار"),
 PDF("application/pdf","hader-students-template.pdf","تم حفظ قالب PDF والتحقق من محتواه");
 fun bytes():ByteArray=when(this){CSV->blankStudentCsvTemplate();XLSX->blankStudentXlsxTemplate();PDF->blankStudentPdfTemplate()}
}

internal data class StudentCsvTemplateRequest(
 val route:Route,val scope:ImportScope,val format:StudentTemplateFormat=StudentTemplateFormat.CSV
)

internal fun blankStudentCsvTemplate():ByteArray="name,university_id\r\n".toByteArray(Charsets.UTF_8)

internal fun decideStudentCsvTemplateResult(
 selected:Boolean,uriAvailable:Boolean,busy:Boolean,
 request:StudentCsvTemplateRequest?,current:ImportPickerScope
):ImportPickerDecision {
 val pending=request?.takeIf{it.route.page==Page.STUDENTS}?.let{ImportPickerScope(it.route,it.scope.actorId)}
 return decideImportPickerResult(selected,uriAvailable,busy,pending,current)
}
