package com.hader.spike;

import android.content.Context;
import android.graphics.RectF;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripperByArea;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Independent synthetic fixtures, not a production PDF reader or generic table detector. */
@RunWith(AndroidJUnit4.class)
public class SharedPdfTest {
 private Context target(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
 private Context test(){return InstrumentationRegistry.getInstrumentation().getContext();}
 private File asset(String name)throws Exception{
  File f=new File(target().getCacheDir(),name);
  try(InputStream in=test().getAssets().open(name);OutputStream out=new FileOutputStream(f)){
   byte[] b=new byte[8192];int n;long total=0;
   while((n=in.read(b))!=-1){total+=n;if(total>25L*1024*1024)throw new IOException("Fixture too large");out.write(b,0,n);}
  }
  java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
  try(InputStream in=new FileInputStream(f)){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)digest.update(b,0,n);}
  StringBuilder hash=new StringBuilder();
  for(byte b:digest.digest())hash.append(String.format(Locale.ROOT,"%02x",b&255));
  boolean match=false;
  try(BufferedReader reader=new BufferedReader(new InputStreamReader(test().getAssets().open("SHA256SUMS"),java.nio.charset.StandardCharsets.UTF_8))){
   String line;while((line=reader.readLine())!=null)if(line.equals(hash+"  "+name))match=true;
  }
  assertTrue("Fixture hash mismatch",match);Log.i("HaderSpike","Shared PDF "+name+" SHA256="+hash);
  return f;
 }
 @Before public void setup(){EngineProbeTest.assertOffline(target());PDFBoxResourceLoader.init(target());}
 @After public void offline(){EngineProbeTest.assertOffline(target());}
 private PDDocument openSupported(File f)throws IOException{
  // Strict supported-fixture preflight, not comprehensive PDF security sandbox.
  if(f.length()<12||f.length()>25L*1024*1024)throw new IOException("Size outside limits");
  try(RandomAccessFile in=new RandomAccessFile(f,"r")){
   byte[] head=new byte[5];in.readFully(head);
   if(!Arrays.equals(head,"%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII)))throw new IOException("Not PDF");
   int n=(int)Math.min(1024,f.length());byte[] tail=new byte[n];in.seek(f.length()-n);in.readFully(tail);
   if(!new String(tail,java.nio.charset.StandardCharsets.US_ASCII).trim().endsWith("%%EOF"))throw new IOException("Truncated PDF");
  }
  PDDocument d=PDDocument.load(f);
  if(d.isEncrypted()||d.getNumberOfPages()<1||d.getNumberOfPages()>50){d.close();throw new IOException("Unsupported PDF");}
  return d;
 }
 private PDFTextStripperByArea regions(Object... args)throws IOException{
  PDFTextStripperByArea s=new PDFTextStripperByArea();s.setSortByPosition(true);
  for(int i=0;i<args.length;i+=2)s.addRegion((String)args[i],(RectF)args[i+1]);
  return s;
 }
 private String cell(PDFTextStripperByArea s,String key){return s.getTextForRegion(key).trim();}
 @Test public void sharedArabicMultipage()throws Exception{
  File f=asset("weasy-arabic.pdf");
  try(PDDocument d=openSupported(f)){
   assertEquals(2,d.getNumberOfPages());
   String[] expected={"طالب نموذج ألف","طالبة نموذج باء"},ids={"00007","00008"};
   for(int i=0;i<2;i++){
    EngineProbeTest.ArabicOrder order=EngineProbeTest.pageOrder(d.getPage(i),new RectF(360,10,710,75),"كشف تجريبي");
    PDFTextStripperByArea s=regions("name",new RectF(250,85,710,155),"id",new RectF(120,85,250,155),"mixed",new RectF(250,230,710,310));
    s.extractRegions(d.getPage(i));
    assertEquals(expected[i],EngineProbeTest.profileCell(cell(s,"name"),order));
    assertEquals(ids[i],cell(s,"id"));
    String mixed=cell(s,"mixed");assertTrue("Mixed fixture not extracted",mixed.contains("Alpha")&&!mixed.isEmpty());
    try{EngineProbeTest.profileCell(mixed,order);fail("Mixed field must route to manual review");}catch(IllegalArgumentException expectedFailure){}
   }
  }finally{f.delete();}
 }
 @Test public void sharedMergedAndOverflow()throws Exception{
  File f=asset("reportlab-grid.pdf");
  try(PDDocument d=openSupported(f)){
   assertEquals(1,d.getNumberOfPages());
   PDFTextStripperByArea s=regions("id",new RectF(120,80,250,160),"idOverflow",new RectF(120,160,250,240),"name",new RectF(250,80,580,160),"day",new RectF(580,80,710,240));
   s.extractRegions(d.getPage(0));
   assertEquals("00009",cell(s,"id"));assertEquals("SYNTHETIC ALPHA",cell(s,"name"));assertEquals("SAT",cell(s,"day"));
   final boolean[] crossed={false};
   PDFTextStripper stripper=new PDFTextStripper(){
    @Override protected void writeString(String text,List<TextPosition> positions)throws IOException{
     float left=Float.MAX_VALUE,right=-Float.MAX_VALUE,y=0;
     for(TextPosition p:positions){left=Math.min(left,p.getXDirAdj());right=Math.max(right,p.getXDirAdj()+p.getWidthDirAdj());y=p.getYDirAdj();}
     if(y>=160&&y<240&&left<120&&right>120)crossed[0]=true;
     super.writeString(text,positions);
    }
   };
   stripper.setSortByPosition(true);stripper.getText(d);
   assertTrue("Overlapping grade must be flagged instead of cleaning a guessed ID",crossed[0]||!cell(s,"idOverflow").matches("[0-9]{5}"));
  }finally{f.delete();}
 }
 @Test public void sharedInvalidAndEncrypted()throws Exception{
  for(String name:new String[]{"corrupt.pdf","encrypted.pdf"}){
   File f=asset(name);
   try{try(PDDocument ignored=openSupported(f)){fail("Unsupported fixture accepted: "+name);}}
   catch(IOException expected){}finally{f.delete();}
  }
 }
}
