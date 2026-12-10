package com.hader.attendance

import java.io.InputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import java.nio.charset.CodingErrorAction

data class ImportRow(val name:String,val number:String)
data class ImportIssue(val row:Int,val reason:String)
data class ImportPreview(val rows:List<ImportRow>,val issues:List<ImportIssue>)
object StudentImport {
 private const val MAX=8*1024*1024
 internal fun bytes(input:InputStream,limit:Int=MAX):ByteArray {
  val out=ByteArrayOutputStream();val buf=ByteArray(8192)
  while(true){val n=input.read(buf);if(n<0)break;require(n>0){"تعذر قراءة الملف"};require(out.size()+n<=limit){"الملف أكبر من الحد المسموح"};out.write(buf,0,n)}
  return out.toByteArray()
 }
 internal fun readTable(input:InputStream,format:String):List<List<String>>{
  val raw=bytes(input);ImportSourceGuard.verify(raw,format)
  val table=when(format.lowercase()){ "csv"->csv(Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(raw)).toString().removePrefix("\uFEFF")); "xlsx"->xlsx(raw);else->error("الصيغ المدعومة CSV وXLSX فقط") }
  require(table.isNotEmpty()){"الملف فارغ"}
  return table
 }
 internal fun readMappedCatalogTable(input:InputStream,format:String,columns:(List<String>)->Set<Int>):List<List<String>>{
  val raw=bytes(input);ImportSourceGuard.verify(raw,format)
  return when(format.lowercase(java.util.Locale.ROOT)){
   "xlsx"->xlsx(raw,catalogProject=columns).also{require(it.isNotEmpty()){"الملف فارغ"}}
   "csv"->readTable(raw.inputStream(),"csv").also{columns(it.first())}
   else->throw IllegalArgumentException("الصيغ المدعومة CSV وXLSX فقط")
  }
 }
 private fun studentColumns(line:List<String>):Pair<Int,Int>{
  val header=line.map{it.trim().lowercase(java.util.Locale.ROOT)}
  val names=header.indices.filter{header[it] in listOf("name","full_name","الاسم","الاسم الكامل")}
  val ids=header.indices.filter{header[it] in listOf("university_id","student_id","الرقم الجامعي")}
  require(names.size==1&&ids.size==1){"حدد عمودًا واحدًا للاسم وعمودًا واحدًا للرقم الجامعي"}
  return names.single() to ids.single()
 }
 internal fun mappingHeaders(raw:ByteArray,format:String):List<String>{
  ImportSourceGuard.verify(raw,format)
  val table=when(format.lowercase(java.util.Locale.ROOT)){
   "csv"->readTable(raw.inputStream(),"csv")
   "xlsx"->xlsx(raw,headerOnly=true)
   else->throw IllegalArgumentException("الصيغ المدعومة CSV وXLSX فقط")
  }
  return requireNotNull(table.firstOrNull()?.takeIf{it.isNotEmpty()}){"الصف الأول لا يحتوي عناوين أعمدة"}
 }
 internal fun candidates(input:InputStream,format:String,mapping:StudentColumnMapping?=null):List<ReviewRow>{
  fun columnsFor(header:List<String>)=mapping?.checked(header)?:studentColumns(header)
  var columns:Pair<Int,Int>?=null
  val table=if(format.lowercase()=="xlsx"){
   xlsx(bytes(input)){header->columnsFor(header).also{columns=it}}
  }else readTable(input,format)
  require(table.isNotEmpty()){"الملف فارغ"}
  val (name,id)=columns?:columnsFor(table.first())
  return table.drop(1).mapIndexedNotNull{i,line->
   val n=line.getOrElse(name){""};val no=line.getOrElse(id){""}
   if(n.isBlank()&&no.isBlank())null else ReviewRow(i+2,n,no)
  }
 }
 fun read(input:InputStream,format:String,existing:Set<String>):ImportPreview{
  val table=readTable(input,format)
  val header=table.first().map{it.trim().lowercase(java.util.Locale.ROOT)}
  val ni=header.indexOfFirst{it in listOf("name","full_name","الاسم","الاسم الكامل")}
  val ii=header.indexOfFirst{it in listOf("university_id","student_id","الرقم الجامعي")}
  require(ni>=0&&ii>=0){"العناوين المطلوبة: الاسم والرقم الجامعي أو name,university_id"}
  val used=existing.toMutableSet();val rows=mutableListOf<ImportRow>();val issues=mutableListOf<ImportIssue>()
  table.drop(1).forEachIndexed{i,line->
   if(line.all{it.isBlank()})return@forEachIndexed
   try{val name=Rules.name(line.getOrElse(ni){""});val no=Rules.universityId(line.getOrElse(ii){""});require(used.add(no)){"رقم جامعي مكرر"};rows.add(ImportRow(name,no))}
   catch(e:IllegalArgumentException){issues.add(ImportIssue(i+2,e.message?:"صف غير صالح"))}
  }
  return ImportPreview(rows,issues)
 }
 internal fun csv(s:String):List<List<String>>{
  val result=mutableListOf<List<String>>();val row=mutableListOf<String>();val cell=StringBuilder();var quoted=false;var closed=false;var i=0
  fun finishCell(){require(row.size<128){"أعمدة كثيرة"};row.add(cell.toString());cell.setLength(0);closed=false}
  fun finishRow(){finishCell();require(result.size<5001){"الحد 5000 صف بيانات"};result.add(row.toList());row.clear()}
  while(i<s.length){val c=s[i++]
   if(quoted){if(c=='"'){if(i<s.length&&s[i]=='"'){cell.append('"');i++}else{quoted=false;closed=true}}else cell.append(c)}
   else when(c){
    '"'->{require(cell.isEmpty()&&!closed){"علامة اقتباس غير صالحة"};quoted=true}
    ','->finishCell()
    '\r','\n'->{if(c=='\r'&&i<s.length&&s[i]=='\n')i++;finishRow()}
    else->{require(!closed){"بيانات بعد الاقتباس"};cell.append(c)}
   }
   require(cell.length<=4096){"خلية طويلة"}
  }
  require(!quoted){"اقتباس غير مغلق"};if(cell.isNotEmpty()||row.isNotEmpty()||closed)finishRow()
  return result
 }
 private fun xml(data:ByteArray):Element{
  // Reject DTD/entity declarations before parsing, with XML parser hardening.
  val value=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(data)).toString()
  require(!value.contains("<!DOCTYPE",true)&&!value.contains("<!ENTITY",true)&&!value.contains('\u0000')){"XML غير آمن"}
  val factory=DocumentBuilderFactory.newInstance().apply{
   isNamespaceAware=true
   // Some Android XML providers do not expose these optional flags; declaration rejection and resolver remain mandatory.
   try{setFeature("http://xml.org/sax/features/external-general-entities",false)}catch(_:javax.xml.parsers.ParserConfigurationException){}
   try{setFeature("http://xml.org/sax/features/external-parameter-entities",false)}catch(_:javax.xml.parsers.ParserConfigurationException){}
   isExpandEntityReferences=false
  }
  val parser=factory.newDocumentBuilder()
  parser.setEntityResolver{_,_->throw org.xml.sax.SAXException("External entities forbidden")}
  return parser.parse(ByteArrayInputStream(value.toByteArray(Charsets.UTF_8))).documentElement
 }
 private fun elements(e:Element,tag:String):List<Element>{
  val n=e.getElementsByTagNameNS("*",tag);return (0 until n.length).map{n.item(it) as Element}
 }
 private fun text(e:Element,tag:String)=elements(e,tag).joinToString(""){it.textContent}
 private class StudentIdNumberFormats(private val styles:Element?){
  private fun children(e:Element?,tag:String):List<Element>{
   if(e==null)return emptyList()
   return (0 until e.childNodes.length).mapNotNull{e.childNodes.item(it) as? Element}
    .filter{(it.localName?:it.tagName)==tag}
  }
  private fun plain(value:String)=value.isEmpty()||value=="0"||value=="1"
  private fun checked(ok:Boolean){require(ok){"استخدم تنسيق نص للرقم الجامعي"}}
  private fun section(tag:String):Element?{
   val sections=children(styles,tag)
   checked(sections.size<=1)
   return sections.singleOrNull()
  }
  private val cellFormats by lazy{children(section("cellXfs"),"xf")}
  private val baseFormats by lazy{children(section("cellStyleXfs"),"xf")}
  private val custom by lazy{
   val entries=children(section("numFmts"),"numFmt")
   checked(entries.size<=4096)
   val pairs=entries.map{it.getAttribute("numFmtId") to it.getAttribute("formatCode")}
   checked(pairs.map{it.first}.toSet().size==pairs.size)
   pairs.toMap()
  }
  fun display(value:String,style:String):String{
   if(styles==null){checked(style.isEmpty());return value}
   checked((styles.localName?:styles.tagName)=="styleSheet"&&cellFormats.size in 1..4096)
   val idx=if(style.isEmpty())0 else style.toIntOrNull()?:-1
   val cell=requireNotNull(cellFormats.getOrNull(idx)){"استخدم تنسيق نص للرقم الجامعي"}
   val fmt=cell.getAttribute("numFmtId")
   val parent=cell.getAttribute("xfId")
   if(parent.isNotEmpty()){
    val index=parent.toIntOrNull()?:-1
    val base=requireNotNull(baseFormats.getOrNull(index)){"استخدم تنسيق نص للرقم الجامعي"}
    val parentFmt=base.getAttribute("numFmtId")
    checked(parentFmt.isEmpty()||parentFmt=="0"||parentFmt==fmt)
   }
   val applyNumberFormat=cell.getAttribute("applyNumberFormat")
   checked(applyNumberFormat in listOf("","0","false","1","true"))
   if(applyNumberFormat in listOf("0","false"))checked(plain(fmt))
   if(plain(fmt)){
    checked(fmt !in custom)
    return value
   }
   val code=custom[fmt]
   checked((fmt.toIntOrNull()?:-1)>=164&&code!=null&&code.length in 1..80&&code.all{it=='0'})
   return value.padStart(requireNotNull(code).length,'0')
  }
 }
 private fun xlsx(raw:ByteArray,headerOnly:Boolean=false,catalogProject:((List<String>)->Set<Int>)?=null,project:((List<String>)->Pair<Int,Int>)?=null):List<List<String>>{
  ImportSourceGuard.verify(raw,"xlsx")
  require(raw.size>=22&&raw[0]==80.toByte()&&raw[1]==75.toByte()){"ملف XLSX تالف"}
  val end=(raw.size-22 downTo maxOf(0,raw.size-65557)).firstOrNull{i->raw[i]==80.toByte()&&raw[i+1]==75.toByte()&&raw[i+2]==5.toByte()&&raw[i+3]==6.toByte()&&i+22+(raw[i+20].toInt() and 255)+256*(raw[i+21].toInt() and 255)==raw.size}
  require(end!=null){"أرشيف XLSX ناقص"}
  val files=mutableMapOf<String,ByteArray>();val names=mutableSetOf<String>();var total=0;var count=0
  ZipInputStream(ByteArrayInputStream(raw)).use{zip->
   while(true){val entry=zip.nextEntry?:break;require(++count<=256){"ملف XLSX معقد"}
    val name=entry.name;require(names.add(name)&&!name.startsWith("/")&&!name.split('/').contains(".."))
    val data=bytes(zip,MAX-total);total+=data.size
    if(!entry.isDirectory&&name.endsWith(".xml")||!entry.isDirectory&&name.endsWith(".rels")){require(files.put(name,data)==null){"ملف مكرر داخل XLSX"}}
    zip.closeEntry()
   }
  }
  val workbook=xml(requireNotNull(files["xl/workbook.xml"]){"ملف XLSX تالف"})
  val first=elements(workbook,"sheet").firstOrNull()?:error("لا توجد ورقة")
  val rid=first.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id")
  val links=elements(xml(requireNotNull(files["xl/_rels/workbook.xml.rels"])),"Relationship")
  val rel=links.firstOrNull{it.getAttribute("Id")==rid}?:error("ورقة غير صالحة")
  val studentIdFormats by lazy{
   val styleLinks=links.filter{it.getAttribute("Type").endsWith("/styles")}
   require(styleLinks.size<=1&&styleLinks.all{
    it.getAttribute("TargetMode")!="External"&&it.getAttribute("Target") in setOf("styles.xml","/xl/styles.xml")
   }){"استخدم تنسيق نص للرقم الجامعي"}
   require(styleLinks.isEmpty()||"xl/styles.xml" in files){"استخدم تنسيق نص للرقم الجامعي"}
   StudentIdNumberFormats(files["xl/styles.xml"]?.let(::xml))
  }
  require(rel.getAttribute("TargetMode")!="External");val target=rel.getAttribute("Target")
  val path=if(target.startsWith("/"))target.removePrefix("/") else "xl/"+target
  require(path.startsWith("xl/worksheets/")&&!path.split('/').contains(".."))
  val strings=files["xl/sharedStrings.xml"]?.let{elements(xml(it),"si").map{v->text(v,"t")}}?:emptyList()
  val sheet=xml(requireNotNull(files[path]){"ورقة غير موجودة"})
  val rows=elements(sheet,"row");require(rows.size<=5001)
  val table=mutableListOf<List<String>>();var expected=1
  var selected:Pair<Int,Int>?=null
  var catalogSelected:Set<Int>?=null
  rows.forEach{row->
   val num=row.getAttribute("r").toIntOrNull()?:expected
   require(num>=expected&&num<=5001)
   if(headerOnly&&num!=1)throw IllegalArgumentException("الصف الأول لا يحتوي عناوين أعمدة")
   while(expected<num){table.add(emptyList());expected++}
   val cells=mutableListOf<String>();val seen=mutableSetOf<Int>()
   elements(row,"c").forEach cell@{c->
    val ref=c.getAttribute("r");val col=ref.takeWhile{it in 'A'..'Z'}.fold(0){a,b->a*26+(b-'A'+1)}-1
    require(col in 0..127&&seen.add(col)){"عمود غير صالح"}
    while(cells.size<=col)cells.add("")
    require(elements(c,"f").isEmpty()){"الصيغ الحسابية غير مدعومة؛ استخدم قيمًا نصية"}
    val chosen=selected
    if((chosen!=null&&col!=chosen.first&&col!=chosen.second)||(catalogSelected?.let{col !in it}==true)){
     require(c.textContent.length<=4096)
     return@cell
    }
    val v=text(c,"v");cells[col]=when(c.getAttribute("t")){
     "s"->strings.getOrNull(v.toIntOrNull()?:-1)?:error("نص مشترك غير صالح")
     "inlineStr"->text(c,"t")
     "str"->v
     "", "n"->{
      require(v.isEmpty()||v.matches(Regex("[0-9]+"))){"استخدم تنسيق نص للرقم الجامعي"}
      if(v.isNotEmpty()&&chosen!=null&&col==chosen.second)studentIdFormats.display(v,c.getAttribute("s")) else v
     }
     else->error("نوع خلية غير مدعوم")
    };require(cells[col].length<=4096)
   };table.add(cells)
   if(headerOnly&&num==1)return table
   if(num==1){selected=project?.invoke(cells);catalogSelected=catalogProject?.invoke(cells)}
   expected++
  }
  return table
 }
}
