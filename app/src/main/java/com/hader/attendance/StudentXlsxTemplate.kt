package com.hader.attendance

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A fixed workbook with no input from users, preferences, or the database. */
internal fun blankStudentXlsxTemplate():ByteArray {
 val ss="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
 val rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
 val packageRel="http://schemas.openxmlformats.org/package/2006/relationships"
 val ct="application/vnd.openxmlformats-officedocument.spreadsheetml"
 val parts=mapOf(
  "[Content_Types].xml" to """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
   <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
   <Default Extension="xml" ContentType="application/xml"/>
   <Override PartName="/xl/workbook.xml" ContentType="$ct.sheet.main+xml"/>
   <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$ct.worksheet+xml"/>
   <Override PartName="/xl/styles.xml" ContentType="$ct.styles+xml"/>
  </Types>""",
  "_rels/.rels" to """<Relationships xmlns="$packageRel">
   <Relationship Id="rId1" Type="$rel/officeDocument" Target="xl/workbook.xml"/>
  </Relationships>""",
  "xl/workbook.xml" to """<workbook xmlns="$ss" xmlns:r="$rel">
   <bookViews><workbookView/></bookViews>
   <sheets><sheet name="الطلاب" sheetId="1" r:id="rId1"/></sheets>
  </workbook>""",
  "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="$packageRel">
   <Relationship Id="rId1" Type="$rel/worksheet" Target="worksheets/sheet1.xml"/>
   <Relationship Id="rId2" Type="$rel/styles" Target="styles.xml"/>
  </Relationships>""",
  "xl/worksheets/sheet1.xml" to """<worksheet xmlns="$ss">
   <sheetViews><sheetView workbookViewId="0" rightToLeft="1"/></sheetViews>
   <cols><col min="1" max="1" width="30" customWidth="1"/><col min="2" max="2" width="21" customWidth="1" style="1"/></cols>
   <sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>الاسم الكامل</t></is></c><c r="B1" s="1" t="inlineStr"><is><t>الرقم الجامعي</t></is></c></row></sheetData>
  </worksheet>""",
  "xl/styles.xml" to """<styleSheet xmlns="$ss">
   <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
   <fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
   <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
   <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
   <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs>
   <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
  </styleSheet>"""
 )
 val bytes=ByteArrayOutputStream()
 ZipOutputStream(bytes).use { zip ->
  for ((name,body) in parts) {
   zip.putNextEntry(ZipEntry(name).apply { time=0L })
   zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"+body).toByteArray(Charsets.UTF_8))
   zip.closeEntry()
  }
 }
 return bytes.toByteArray()
}
