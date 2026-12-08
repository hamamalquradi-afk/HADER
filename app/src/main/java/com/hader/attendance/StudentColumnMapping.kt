package com.hader.attendance

import java.io.InputStream

internal const val STUDENT_MAPPING_REQUEST=62

/** Explicit indices; missing ID remains unresolved, never an invented identity. */
internal data class StudentColumnMapping(val nameColumn:Int,val idColumn:Int?){
 fun checked(headers:List<String>):Pair<Int,Int>{
  require(nameColumn in headers.indices&&allowed(headers[nameColumn])){"اختر عمود اسم صالحًا"}
  require(idColumn==null||(idColumn in headers.indices&&idColumn!=nameColumn&&allowed(headers[idColumn]))){"اختر عمود رقم جامعي مختلفًا وصالحًا"}
  return nameColumn to (idColumn?:-1)
 }
 companion object{
  private val blocked=setOf("grade","grades","score","scores","mark","marks","signature","signatures","stamp","stamps",
   "row","row number","row_number","index","serial","serial number","serial_number","sequence","no","number of row",
   "الدرجة","الدرجات","درجة","المجموع","العلامة","العلامات","التوقيع","التوقيعات","توقيع","الختم","الأختام","رقم الصف","رقم التسلسل","التسلسل","م")
   .map(ImportReviewDisplay::searchKey).toSet()
  fun allowed(header:String):Boolean{
   val key=ImportReviewDisplay.searchKey(header)
   return key.isNotEmpty()&&key !in blocked&&header.length<=4096&&header.none{it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}
  }
 }
}

/** Shared bounded RAM-only source. Raw bytes are private and never persisted. */
internal class StructuredMappingInput private constructor(val headers:List<String>,private val bytes:ByteArray,val format:String){
 fun open()=bytes.inputStream()
 fun metadata()=ImportSourceMeta.from(bytes,format).copy(profileVersion="structured-mapped-v1")
 companion object{
  fun read(input:InputStream,format:String):StructuredMappingInput{
   val bytes=StudentImport.bytes(input)
   return StructuredMappingInput(StudentImport.mappingHeaders(bytes,format).toList(),bytes,format)
  }
 }
}
internal class StudentMappingDraft private constructor(val scope:ImportScope,private val input:StructuredMappingInput){
 val headers get()=input.headers
 fun project(mapping:StudentColumnMapping,existing:Set<String>):StudentReview{
  mapping.checked(headers)
  val rows=StudentImport.candidates(input.open(),input.format,mapping)
  return StudentReview(scope,rows,existing,input.metadata())
 }
 companion object{
  fun read(scope:ImportScope,input:InputStream,format:String)=StudentMappingDraft(scope,StructuredMappingInput.read(input,format))
 }
}
