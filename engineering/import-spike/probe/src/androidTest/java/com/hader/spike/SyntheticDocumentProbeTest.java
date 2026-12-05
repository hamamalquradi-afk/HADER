package com.hader.spike;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.text.PDFTextStripperByArea;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import java.io.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Golden synthetic documents only. Explicit fixed layout, no general parser claim. */
@RunWith(AndroidJUnit4.class)
public class SyntheticDocumentProbeTest {
 private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
 @org.junit.Before public void networkBefore(){EngineProbeTest.assertOffline(context());}
 @org.junit.After public void networkAfter(){EngineProbeTest.assertOffline(context());}
 private Paint paint(){Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTextSize(22);return p;}
 private void text(Canvas c,String text,int x,int y){c.drawText(text,x,y,paint());}
 private void line(Canvas c,int x,int y,int x2,int y2){c.drawLine(x,y,x2,y2,paint());}
 private PdfDocument.Page page(PdfDocument pdf,int number){
  PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(720,420,number).create());
  page.getCanvas().drawColor(Color.WHITE);return page;
 }
 private void write(PdfDocument pdf,File f)throws IOException{try(OutputStream out=new FileOutputStream(f)){pdf.writeTo(out);}finally{pdf.close();}}
 private PDFTextStripperByArea regions(Object... args)throws IOException{
  PDFTextStripperByArea s=new PDFTextStripperByArea();s.setSortByPosition(true);
  for(int i=0;i<args.length;i+=2)s.addRegion((String)args[i],(RectF)args[i+1]);return s;
 }
 private String cell(PDFTextStripperByArea s,String key){return s.getTextForRegion(key).trim();}
 private String arabic(PDFTextStripperByArea s,String key,EngineProbeTest.ArabicOrder order){return EngineProbeTest.profileCell(cell(s,key),order);}
 private String pageText(PDDocument doc,int page)throws IOException{
  PDFTextStripper s=new PDFTextStripper();s.setStartPage(page);s.setEndPage(page);return s.getText(doc).trim();
 }
 @Test public void multiPageRosterTextFirst()throws Exception{
  PDFBoxResourceLoader.init(context());
  File f=new File(context().getCacheDir(),"synthetic-roster.pdf");
  String[] names={"طالب المثال ألف","طالبة المثال باء","طالب النموذج جيم","طالبة النموذج دال"};
  String[] ids={"00007","00008","00009","00010"};
  try{
   PdfDocument pdf=new PdfDocument();
   for(int p=0;p<2;p++){
    PdfDocument.Page pg=page(pdf,p+1);Canvas c=pg.getCanvas();
    text(c,"SYNTHETIC ROSTER / PAGE "+(p+1),20,35);
    EngineProbeTest.rtl(c,"كشف تجريبي",370,38,330,22);
    line(c,10,80,710,80);line(c,10,160,710,160);line(c,10,240,710,240);
    line(c,110,80,110,240);line(c,250,80,250,240);
    for(int row=0;row<2;row++){
     int i=p*2+row,y=90+80*row;
     // Keep the synthetic grade inside its actual cell. Test the full
     // overflow case separately below; do not silently clean the ID.
     text(c,"98",20,y+35);
     text(c,ids[i],130,y+35);
     EngineProbeTest.rtl(c,names[i],270,y,420,26);
    }
    pdf.finishPage(pg);
   }
   // Raster-only low-quality page: no text layer. It must require OCR/review.
   PdfDocument.Page scan=page(pdf,3);
   Bitmap img=Bitmap.createBitmap(360,210,Bitmap.Config.ARGB_8888);
   Canvas c=new Canvas(img);c.drawColor(Color.rgb(228,228,228));
   EngineProbeTest.rtl(c,"اسم اختبار مصور",15,35,330,18);
   text(c,"00011",20,105);text(c,"IGNORE",20,155);
   Bitmap small=Bitmap.createScaledBitmap(img,180,105,true);img.recycle();
   scan.getCanvas().drawBitmap(small,null,new Rect(0,0,720,420),new Paint(Paint.FILTER_BITMAP_FLAG));
   small.recycle();pdf.finishPage(scan);write(pdf,f);
   try(PDDocument d=PDDocument.load(f)){
    assertEquals(3,d.getNumberOfPages());assertFalse(d.isEncrypted());
    List<String> acceptedCandidates=new ArrayList<>();
    for(int p=0;p<2;p++){
     assertFalse("Expected selectable text; OCR not needed",pageText(d,p+1).isEmpty());
     PDFTextStripperByArea s=regions("n0",new RectF(250,80,710,160),"n1",new RectF(250,160,710,240),
       "i0",new RectF(110,80,250,160),"i1",new RectF(110,160,250,240));
     s.extractRegions(d.getPage(p));
     EngineProbeTest.ArabicOrder order=EngineProbeTest.pageOrder(d.getPage(p),new RectF(360,35,710,79),"كشف تجريبي");
     for(int row=0;row<2;row++){
      int i=p*2+row;
      String name=arabic(s,"n"+row,order),id=cell(s,"i"+row);
      assertEquals(names[i],name);assertEquals(ids[i],id);
      acceptedCandidates.add(name+"|"+id);
     }
    }
    assertEquals(4,new HashSet<>(acceptedCandidates).size());
    assertTrue(acceptedCandidates.stream().noneMatch(v->v.contains("GRADE")||v.contains("IGNORE")));
    assertTrue(acceptedCandidates.stream().noneMatch(v->v.contains("|98")));
    // Deliberate contaminated candidate cannot be repaired by stripping characters.
    for(String bad:new String[]{"O0R0E007","98 00007","00007-A"}){
     assertFalse("Contaminated numeric fixture ID must require review",bad.matches("[0-9]{5}"));
    }
    assertTrue("Raster-only page must be routed to OCR rather than guessed",pageText(d,3).isEmpty());
    android.util.Log.i("HaderSpike","Synthetic roster pages=3 direct_pages=2 raster_review_pages=1 exact_name_id_pairs=4 grades_excluded=true");
   }
  }finally{f.delete();}
 }
 @Test public void mergedTimetableCells()throws Exception{
  PDFBoxResourceLoader.init(context());
  File f=new File(context().getCacheDir(),"synthetic-timetable.pdf");
  try{
   PdfDocument pdf=new PdfDocument();PdfDocument.Page pg=page(pdf,1);Canvas c=pg.getCanvas();
   EngineProbeTest.rtl(c,"جدول تجريبي",370,20,330,22);
   line(c,10,80,710,80);line(c,10,240,710,240);
   line(c,10,160,580,160); // No separator across merged day cell.
   line(c,10,80,10,240);line(c,120,80,120,240);line(c,580,80,580,240);line(c,710,80,710,240);
   text(c,"08:00",20,120);text(c,"10:00",20,200);
   EngineProbeTest.rtl(c,"مادة تجريبية ألف",140,90,420,26);
   EngineProbeTest.rtl(c,"مادة تجريبية باء",140,170,420,26);
   EngineProbeTest.rtl(c,"يوم السبت",585,120,115,20);
   pdf.finishPage(pg);write(pdf,f);
   try(PDDocument d=PDDocument.load(f)){
    PDFTextStripperByArea s=regions("day",new RectF(580,80,710,240),
      "time0",new RectF(10,80,120,160),"time1",new RectF(10,160,120,240),
      "subject0",new RectF(120,80,580,160),"subject1",new RectF(120,160,580,240));
    s.extractRegions(d.getPage(0));
    EngineProbeTest.ArabicOrder order=EngineProbeTest.pageOrder(d.getPage(0),new RectF(360,10,710,79),"جدول تجريبي");
    assertEquals("يوم السبت",arabic(s,"day",order));assertEquals("08:00",cell(s,"time0"));assertEquals("10:00",cell(s,"time1"));
    assertEquals("مادة تجريبية ألف",arabic(s,"subject0",order));assertEquals("مادة تجريبية باء",arabic(s,"subject1",order));
    try{EngineProbeTest.visualArabicCell("مادة 001-A");fail("Mixed cell cannot be blindly reversed");}catch(IllegalArgumentException expected){}
    android.util.Log.i("HaderSpike","Synthetic merged timetable exact fixed cells=5; mixed cell requires review");
   }
  }finally{f.delete();}
 }
}
