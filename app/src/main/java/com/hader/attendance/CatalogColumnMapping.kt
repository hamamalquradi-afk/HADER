package com.hader.attendance

import java.io.InputStream

internal const val CATALOG_MAPPING_REQUEST=63

/** Only the current schema's supported fields; all are required by existing validation. */
internal data class CatalogColumnMapping(val columns:Map<String,Int>){
 fun checked(kind:DraftKind,headers:List<String>):Map<String,Int>{
  require(columns.keys==CatalogDraftReader.fields(kind).toSet()){"حدد جميع الحقول الإجبارية دون حقول إضافية"}
  require(columns.values.toSet().size==columns.size){"لا تستخدم العمود نفسه لحقلين"}
  require(columns.values.all{it in headers.indices&&StudentColumnMapping.allowed(headers[it])}){"عمود غير صالح أو مستبعد"}
  return CatalogDraftReader.fields(kind).associateWith{columns.getValue(it)}
 }
 companion object{
  fun label(field:String)=when(field){
   "teacher"->"اسم الدكتور";"subject"->"اسم المادة";"date"->"التاريخ (YYYY-MM-DD)"
   "start"->"وقت البداية (HH:mm)";"end"->"وقت النهاية (HH:mm)";"room"->"القاعة"
   else->error("حقل غير مدعوم")
  }
  private fun digits(value:String)=buildString{
   for(c in value){val digit=Character.digit(c,10);append(if(digit>=0)('0'.code+digit).toChar()else c)}
  }
  // Date and time are canonical for the existing parser and commit. Names and room codes remain unchanged.
  fun canonicalFields(fields:Map<String,String>)=fields.mapValues{(key,value)->
   if(key in setOf("date","start","end"))digits(value.trim())else value.trim()
  }
 }
}
internal class CatalogMappingDraft private constructor(val kind:DraftKind,val context:CatalogContext,private val input:StructuredMappingInput){
 val headers get()=input.headers
 fun project(mapping:CatalogColumnMapping):CatalogReview{
  mapping.checked(kind,headers)
  return CatalogReview(CatalogDraftReader.read(input.open(),input.format,kind,context,true,mapping),input.metadata())
 }
 companion object{
  fun read(kind:DraftKind,context:CatalogContext,input:InputStream,format:String)=CatalogMappingDraft(kind,context,StructuredMappingInput.read(input,format))
 }
}
