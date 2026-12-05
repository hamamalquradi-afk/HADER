package com.hader.spike;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.os.Debug;
import android.os.SystemClock;
import android.text.*;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.PDFTextStripperByArea;
import com.tom_roush.pdfbox.text.TextPosition;
import java.io.*;
import java.text.Normalizer;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Synthetic feasibility probe only. No HADER database, account, signing or owner files. */
@RunWith(AndroidJUnit4.class)
public class EngineProbeTest {
 private static final String TAG="HaderSpike";
 private Context target(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
 private static String norm(String s){
  return Normalizer.normalize(s,Normalizer.Form.NFKC).replaceAll("\\p{Cf}","").replaceAll("\\s+"," ").trim();
 }
 // Only for an explicitly verified pure-Arabic, visual-word-order PDF profile.
 // Never apply to mixed text, identifiers, times or an unknown document.
 static String visualArabicCell(String value){
  String clean=norm(value);
  if(clean.isEmpty())return clean;
  boolean letter=false;
  for(int i=0;i<clean.length();){
   int cp=clean.codePointAt(i);i+=Character.charCount(cp);
   if(cp==' ')continue;
   int type=Character.getType(cp);
   boolean arabic=Character.UnicodeScript.of(cp)==Character.UnicodeScript.ARABIC;
   if(arabic&&Character.isLetter(cp)){letter=true;continue;}
   if((type==Character.NON_SPACING_MARK||type==Character.COMBINING_SPACING_MARK||type==Character.ENCLOSING_MARK)&&letter)continue;
   throw new IllegalArgumentException("Mixed/unknown cell requires review");
  }
  if(!letter)throw new IllegalArgumentException("No Arabic letters");
  String[] words=clean.split(" ");java.util.Collections.reverse(java.util.Arrays.asList(words));
  return String.join(" ",words);
 }
 // Known-template anchor, NOT an OS-dependent rule or a comparison against
 // expected roster data. A profile without a decisive reference is REVIEW.
 enum ArabicOrder { LOGICAL, VISUAL_WORDS }
 static ArabicOrder detectOrder(String observed,String reference){
  String raw=norm(observed),ref=norm(reference);
  boolean logical=raw.equals(ref),visual=visualArabicCell(raw).equals(ref);
  if(logical==visual)throw new IllegalArgumentException("Ambiguous or unsupported Arabic PDF profile");
  return logical?ArabicOrder.LOGICAL:ArabicOrder.VISUAL_WORDS;
 }
 static ArabicOrder pageOrder(com.tom_roush.pdfbox.pdmodel.PDPage page,RectF bounds,String reference)throws IOException{
  PDFTextStripperByArea s=new PDFTextStripperByArea();
  s.setSortByPosition(true);s.addRegion("anchor",bounds);s.extractRegions(page);
  return detectOrder(s.getTextForRegion("anchor"),reference);
 }
 static String profileCell(String value,ArabicOrder order){
  // Validate pure Arabic in both modes; never reorder mixed IDs or times.
  String reversed=visualArabicCell(value);
  return order==ArabicOrder.VISUAL_WORDS?reversed:norm(value);
 }
 static void rtl(Canvas canvas,String value,int x,int y,int width,float size){
  TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setColor(Color.BLACK);paint.setTextSize(size);
  StaticLayout layout=StaticLayout.Builder.obtain(value,0,value.length(),paint,width)
   .setTextDirection(TextDirectionHeuristics.RTL).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
  canvas.save();canvas.translate(x,y);layout.draw(canvas);canvas.restore();
 }
 static void assertOffline(Context context){
  android.net.ConnectivityManager cm=(android.net.ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
  assertNotNull(cm);
  assertNull("Probe still has an active network; offline evidence not established",cm.getActiveNetwork());
  for(android.net.Network network:cm.getAllNetworks()){
   android.net.NetworkCapabilities caps=cm.getNetworkCapabilities(network);
   assertFalse("Internet-capable network remains",caps!=null&&caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET));
  }
 }
 @Test public void noActiveNetwork(){
  // Require repeated actual device observations, not just settings flags.
  for(int i=0;i<5;i++){assertOffline(target());SystemClock.sleep(500);}
 }
 @Test public void arabicCompatibility(){
  assertEquals("مادة اختبارية",visualArabicCell("اختبارية مادة"));
  assertEquals("أَحمد محمد",visualArabicCell("محمد أَحمد"));
  assertEquals(ArabicOrder.LOGICAL,detectOrder("كشف تجريبي","كشف تجريبي"));
  assertEquals(ArabicOrder.VISUAL_WORDS,detectOrder("تجريبي كشف","كشف تجريبي"));
  assertEquals("مادة اختبارية",profileCell("مادة اختبارية",ArabicOrder.LOGICAL));
  assertEquals("مادة اختبارية",profileCell("اختبارية مادة",ArabicOrder.VISUAL_WORDS));
  for(String anchor:new String[]{"","مجهول تماما","كشف"}){
   try{detectOrder(anchor,"كشف تجريبي");fail("Unknown anchor accepted");}catch(IllegalArgumentException expected){}
  }
  try{detectOrder("كشف","كشف");fail("Ambiguous one-word anchor accepted");}catch(IllegalArgumentException expected){}
  for(String value:new String[]{"مادة 001-A","مادة ١٢٣","08:00","00007","ABC","."}){
   try{visualArabicCell(value);fail("Unexpected mixed or numeric cell acceptance");}
   catch(IllegalArgumentException expected){}
  }
 }
 @org.junit.Before public void networkBefore(){assertOffline(target());}
 @org.junit.After public void networkAfter(){assertOffline(target());}
 @Test public void noNetworkPermission(){
  assertEquals(PackageManager.PERMISSION_DENIED,target().checkSelfPermission("android.permission.INTERNET"));
 }
 @Test public void positionedTextPdf() throws Exception {
  PDFBoxResourceLoader.init(target());
  File f=new File(target().getCacheDir(),"synthetic-grid.pdf");
  String left="مادة اختبارية",right="قاعة نموذجية";
  try {
   PdfDocument pdf=new PdfDocument();
   try {
    PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(720,420,1).create());
    Canvas c=page.getCanvas();c.drawColor(Color.WHITE);
    Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTextSize(22);p.setStyle(Paint.Style.STROKE);
    c.drawRect(10,10,710,200,p);c.drawLine(360,10,360,200,p);c.drawLine(10,80,710,80,p);p.setStyle(Paint.Style.FILL);
    c.drawText("LEFT-01",25,50,p);c.drawText("RIGHT-02",380,50,p);
    rtl(c,left,20,100,300,24);rtl(c,right,375,100,300,24);
    rtl(c,"كشف تجريبي",20,230,300,24);
    pdf.finishPage(page);
    try(OutputStream out=new FileOutputStream(f)){pdf.writeTo(out);}
   } finally {pdf.close();}
   long start=SystemClock.elapsedRealtime();
   final StringBuilder leftTokens=new StringBuilder(),rightTokens=new StringBuilder();
   PDFTextStripper stripper=new PDFTextStripper(){
    @Override protected void processTextPosition(TextPosition pos){
     if(pos.getYDirAdj()<80){
      (pos.getXDirAdj()<360?leftTokens:rightTokens).append(pos.getUnicode());
     }
     super.processTextPosition(pos);
    }
   };
   stripper.setSortByPosition(true);
   try(PDDocument document=PDDocument.load(f)){
    assertEquals(1,document.getNumberOfPages());assertFalse(document.isEncrypted());
    String value=norm(stripper.getText(document));
    boolean positioned=leftTokens.toString().contains("LEFT-01")&&rightTokens.toString().contains("RIGHT-02")
      &&!leftTokens.toString().contains("RIGHT-02")&&!rightTokens.toString().contains("LEFT-01");
    boolean wholePageArabic=value.contains(left)&&value.contains(right);
    // Extract each known fixture cell separately, to avoid cross-column bidi runs.
    // This uses fixed synthetic fixture geometry, not a production template detector.
    PDFTextStripperByArea cells=new PDFTextStripperByArea();
    cells.setSortByPosition(true);
    cells.addRegion("left",new RectF(10,80,360,200));
    cells.addRegion("right",new RectF(360,80,710,200));
    cells.extractRegions(document.getPage(0));
    String actualLeft=norm(cells.getTextForRegion("left")),actualRight=norm(cells.getTextForRegion("right"));
    ArabicOrder order=pageOrder(document.getPage(0),new RectF(10,210,360,300),"كشف تجريبي");
    String logicalLeft=profileCell(actualLeft,order),logicalRight=profileCell(actualRight,order);
    boolean arabic=logicalLeft.equals(left)&&logicalRight.equals(right);
    Log.i(TAG,"PDF api="+android.os.Build.VERSION.SDK_INT+" positions="+positioned+" whole_page_exact="+wholePageArabic+" exact_cells="+arabic+" profile_order="+order+" elapsed_ms="+(SystemClock.elapsedRealtime()-start));
    // Only this generated synthetic fixture is logged; no owner documents are used.
    Log.i(TAG,"PDF synthetic diagnostic whole="+value+" left="+actualLeft+" right="+actualRight);
    assertTrue("Latin position separation failed",positioned);
    assertEquals("Wrong left cell",left,logicalLeft);
    assertEquals("Wrong right cell",right,logicalRight);
   }
  } finally {f.delete();}
 }
}
