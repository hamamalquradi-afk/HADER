package com.hader.attendance
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class PhaseTwoRulesTest {
 @Test fun weekSaturday(){assertEquals(LocalDate.of(2026,11,28),Rules.week(LocalDate.of(2026,12,4)));assertEquals(LocalDate.of(2026,12,5),Rules.nextWeek(LocalDate.of(2026,12,4)))}
 @Test fun weekThursday(){val w=LocalDate.of(2026,12,5);assertTrue(Rules.validDay(w,w.plusDays(5)));assertFalse(Rules.validDay(w,w.plusDays(6)))}
 @Test fun overlap(){assertTrue(Rules.overlap(480,540,539,600));assertFalse(Rules.overlap(480,540,540,600))}
 @Test fun ownerPermission(){assertTrue(Rules.allowed(Rules.OWNER,"STUDENTS",emptyList()))}
 @Test fun scopedDeputy(){assertTrue(Rules.allowed(Rules.DEPUTY,"SCHEDULES",listOf("SCHEDULES" to "s1"),"s1"));assertFalse(Rules.allowed(Rules.DEPUTY,"SCHEDULES",listOf("SCHEDULES" to "s1"),"s2"));assertFalse(Rules.allowed(Rules.DEPUTY,"GRANT",listOf("GRANT" to null)))}
 @Test fun studentTeacherDenied(){assertFalse(Rules.allowed(Rules.STUDENT,"STUDENTS",emptyList()));assertFalse(Rules.allowed(Rules.TEACHER,"SUBJECTS",emptyList()))}
 @Test fun arabicCsvLeadingZeros(){val p=StudentImport.read("الاسم,الرقم الجامعي\nأحمد,0001\nAli,0002\nأحمد,0001\n,0003".byteInputStream(),"csv",emptySet());assertEquals(listOf("0001","0002"),p.rows.map{it.number});assertEquals(2,p.issues.size)}
 @Test fun quotedCsv(){val p=StudentImport.read("name,university_id\n\"Ali, Ahmed\",001".byteInputStream(),"csv",emptySet());assertEquals("Ali, Ahmed",p.rows.single().name)}
 @Test fun malformedCsv(){assertThrows(IllegalArgumentException::class.java){StudentImport.read("name,university_id\n\"bad,01".byteInputStream(),"csv",emptySet())}}
 @Test fun searchArabic(){assertTrue(Rules.matches("أحمد علي","00001","أحمد"));assertTrue(Rules.matches("أحمد","00001","0000"))}
 @Test fun xlsxRealZip(){
  val stream=ByteArrayOutputStream()
  ZipOutputStream(stream).use{z->mapOf(
   "xl/workbook.xml" to """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Students" sheetId="1" r:id="rId1"/></sheets></workbook>""",
   "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
   "xl/worksheets/sheet1.xml" to """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>name</t></is></c><c r="B1" t="inlineStr"><is><t>university_id</t></is></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>أحمد</t></is></c><c r="B2" t="inlineStr"><is><t>0007</t></is></c></row></sheetData></worksheet>"""
  ).forEach{(n,v)->z.putNextEntry(ZipEntry(n));z.write(v.toByteArray(Charsets.UTF_8));z.closeEntry()}}
  val p=StudentImport.read(ByteArrayInputStream(stream.toByteArray()),"xlsx",emptySet());assertEquals(ImportRow("أحمد","0007"),p.rows.single())
 }
 @Test fun brokenXlsx(){assertThrows(IllegalArgumentException::class.java){StudentImport.read("not a zip".byteInputStream(),"xlsx",emptySet())}}
 @Test fun timezoneBoundary(){val instant=java.time.Instant.parse("2026-12-04T22:00:00Z");assertEquals(LocalDate.of(2026,12,5),Rules.week(instant.atZone(java.time.ZoneId.of("Asia/Aden")).toLocalDate()));assertEquals(LocalDate.of(2026,11,28),Rules.week(instant.atZone(java.time.ZoneOffset.UTC).toLocalDate()))}
 @Test fun rejectXmlDoctype(){val z=ByteArrayOutputStream();ZipOutputStream(z).use{it.putNextEntry(ZipEntry("xl/workbook.xml"));it.write("<!DOCTYPE workbook SYSTEM \"file:///etc/passwd\"><workbook/>".toByteArray());it.closeEntry()};assertThrows(IllegalArgumentException::class.java){StudentImport.read(z.toByteArray().inputStream(),"xlsx",emptySet())}}
}
