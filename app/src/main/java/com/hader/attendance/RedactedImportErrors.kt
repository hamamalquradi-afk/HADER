package com.hader.attendance

internal const val IMPORT_ERROR_EXPORT_REQUEST=61

/** RAM-only review reference, never persisted to a Bundle or emitted to the CSV. */
internal sealed class ImportErrorPreview {
 abstract val scope:ImportScope
 class Students(val review:StudentReview):ImportErrorPreview(){override val scope get()=review.scope}
 class Catalog(val review:CatalogReview):ImportErrorPreview(){override val scope get()=review.draft.context.scope}
}
internal class ImportErrorExportRequest(val route:Route,val preview:ImportErrorPreview)

internal fun decideImportErrorExportResult(
 selected:Boolean,uriAvailable:Boolean,busy:Boolean,pending:ImportErrorExportRequest?,
 active:ImportErrorPreview?,route:Route,actorId:String?
):ImportPickerDecision{
 if(!selected)return ImportPickerDecision.IGNORE
 if(!uriAvailable||busy||pending==null||active==null||pending.preview!==active||
  route.page!=Page.IMPORT_PREVIEW||pending.route!=route||actorId!=active.scope.actorId)return ImportPickerDecision.RETRY
 return ImportPickerDecision.OPEN
}

/** Only fixed messages, numeric row coordinates and fixed resolution codes may cross this boundary. */
internal object RedactedImportErrorsCsv{
 private data class Reason(val category:String,val text:String)
 private val fallback=Reason("validation_error","خطأ تحقق يتطلب المراجعة")
 private val allowed=mapOf(
  "اسم ناقص أو غير صالح" to "invalid_name",
  "رقم جامعي ناقص أو غير صالح" to "invalid_university_id",
  "رقم موجود في المجموعة" to "existing_id",
  "رقم مكرر في الكشف" to "duplicate_id",
  "اسم الدكتور ناقص أو غير صالح" to "invalid_teacher",
  "أكثر من دكتور مطابق؛ اختر الهوية" to "ambiguous_teacher",
  "الدكتور غير مرتبط؛ يلزم تأكيد مستقل" to "unlinked_teacher",
  "اسم دكتور موجود أو مشابه؛ راجع الهوية" to "existing_teacher",
  "اسم دكتور مكرر في الكشف" to "duplicate_teacher",
  "اسم المادة ناقص أو غير صالح" to "invalid_subject",
  "مادة موجودة أو مشابهة في الفصل" to "existing_subject",
  "اسم مادة مكرر في الكشف" to "duplicate_subject",
  "اختر اسم دكتور موجود ومطابق" to "unlinked_teacher",
  "المادة تحتاج ربطًا أو تحديدًا" to "unlinked_subject",
  "ربط المادة بالدكتور غير مؤكد" to "ambiguous_assignment",
  "تاريخ خارج الأسبوع المحدد أو غير صالح" to "invalid_date",
  "وقت غير صالح؛ استخدم HH:mm" to "invalid_time",
  "القاعة تحتاج تحديدًا (100 حرف كحد أقصى)" to "invalid_room",
  "تعارض مع محاضرة موجودة في المسودة" to "schedule_conflict",
  "صف مكرر" to "duplicate_row",
  "تعارض وقت؛ يحتاج مراجعة" to "schedule_conflict"
 ).map{(message,category)->message to Reason(category,message)}.toMap()
 private data class ErrorRow(val sourceRow:Int,val selected:Boolean,val issues:List<String>)
 private fun quote(value:String)="\""+value.replace("\"","\"\"")+"\""
 private fun encode(rows:List<ErrorRow>):ByteArray=buildString{
  append(listOf("source_row","source_page","error_category","validation_reason","resolution_status").joinToString(","){quote(it)}).append("\r\n")
  for(row in rows.sortedBy{it.sourceRow}){
   require(row.sourceRow>0)
   // Unknown issue strings are intentionally discarded, not escaped or copied.
   for(reason in row.issues.map{allowed[it]?:fallback}.distinct()){
    val status=if(row.selected)"selected_needs_review" else "unselected_needs_review"
    append(listOf(row.sourceRow.toString(),"",reason.category,reason.text,status).joinToString(","){quote(it)}).append("\r\n")
   }
  }
 }.toByteArray(Charsets.UTF_8)
 fun students(review:StudentReview):ByteArray{
  val issues=review.issues()
  return encode(review.rows.map{ErrorRow(it.sourceRow,it.selected,issues[it.sourceRow].orEmpty())})
 }
 fun catalog(rows:List<CatalogCandidate>):ByteArray=encode(rows.map{ErrorRow(it.sourceRow,it.selected,it.issues)})
}

/** Close the destination, then verify exact bytes; never claim success on a short write. */
internal fun writeVerifiedImportErrors(prepare:()->ByteArray,openOutput:()->java.io.OutputStream?,openInput:()->java.io.InputStream?){
 val bytes=prepare()
 require(bytes.isNotEmpty())
 requireNotNull(openOutput()){"تعذر فتح وجهة التصدير"}.use{it.write(bytes);it.flush()}
 requireNotNull(openInput()){"تعذر التحقق من تقرير الأخطاء"}.use{input->
  val buffer=ByteArray(8192);var offset=0
  while(offset<bytes.size){
   val n=input.read(buffer,0,minOf(buffer.size,bytes.size-offset))
   require(n>0){"تقرير الأخطاء المحفوظ ناقص أو فارغ"}
   for(i in 0 until n)require(buffer[i]==bytes[offset+i]){"محتوى التقرير غير مطابق"}
   offset+=n
  }
  require(input.read()==-1){"محتوى التقرير غير مطابق"}
 }
}
