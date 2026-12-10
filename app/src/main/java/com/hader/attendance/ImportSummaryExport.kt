package com.hader.attendance

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal data class ImportSummaryExportRequest(val route:Route,val scope:ImportScope)

internal enum class ImportSummaryExportDecision { IGNORE, RETRY, WRITE }

internal fun decideImportSummaryExportResult(
 selected:Boolean,uriAvailable:Boolean,busy:Boolean,pending:ImportSummaryExportRequest?,
 currentRoute:Route,currentActorId:String?
):ImportSummaryExportDecision {
 if(!selected)return ImportSummaryExportDecision.IGNORE
 if(!uriAvailable||busy||pending==null||pending.route!=currentRoute||pending.scope.actorId!=currentActorId)
  return ImportSummaryExportDecision.RETRY
 return ImportSummaryExportDecision.WRITE
}

// Resolve scope and encode the full redacted summary before touching the selected destination.
internal fun writeRedactedImportSummary(prepare:()->ByteArray,openDestination:()->OutputStream?) {
 val csv=prepare()
 requireNotNull(openDestination()){"تعذر فتح وجهة التصدير"}.use{
  it.write(csv)
  it.flush()
 }
}

internal object RedactedImportSummaryCsv {
 private val header=listOf("type","format","day","total_count","selected_count","saved_count","rejected_count")
 fun encode(batches:List<ImportBatch>,zone:ZoneId=ZoneId.systemDefault()):ByteArray {
  val lines=ArrayList<String>(batches.size+1)
  lines.add(header.joinToString(","){field(it)})
  batches.filter{it.status=="COMMITTED"}.forEach{batch->
   require(batch.totalCount>=0&&batch.selectedCount in 0..batch.totalCount&&
    batch.savedCount in 0..batch.selectedCount&&batch.rejectedCount in 0..batch.totalCount){"بيانات ملخص الاستيراد غير صالحة"}
   val type=when(batch.kind){
    "STUDENTS"->"students"
    "TEACHERS"->"teachers"
    "SUBJECTS"->"subjects"
    "TIMETABLE"->"timetable"
    else->"other"
   }
   val format=when(batch.format.lowercase(Locale.ROOT)){
    "csv"->"csv"
    "xlsx"->"xlsx"
    else->"other"
   }
   val day=Instant.ofEpochMilli(batch.confirmedAt?:batch.createdAt).atZone(zone).toLocalDate().toString()
   val row=listOf(type,format,day,batch.totalCount.toString(),batch.selectedCount.toString(),
    batch.savedCount.toString(),batch.rejectedCount.toString())
   lines.add(row.joinToString(","){field(it)})
  }
  return (lines.joinToString("\r\n")+"\r\n").toByteArray(Charsets.UTF_8)
 }
 private fun field(value:String)="\"" + value.replace("\"","\"\"") + "\""
}
