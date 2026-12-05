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
import com.googlecode.tesseract.android.TessBaseAPI;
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
  if(!clean.matches("[\\p{IsArabic}\\p{M} ]+"))throw new IllegalArgumentException("Mixed/unknown cell requires review");
  String[] words=clean.split(" ");java.util.Collections.reverse(java.util.Arrays.asList(words));
  return String.join(" ",words);
 }
 static void rtl(Canvas canvas,String value,int x,int y,int width,float size){
  TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setColor(Color.BLACK);paint.setTextSize(size);
  StaticLayout layout=StaticLayout.Builder.obtain(value,0,value.length(),paint,width)
   .setTextDirection(TextDirectionHeuristics.RTL).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
  canvas.save();canvas.translate(x,y);layout.draw(canvas);canvas.restore();
 }
 @Test public void noActiveNetwork(){
  android.net.ConnectivityManager cm=(android.net.ConnectivityManager)target().getSystemService(Context.CONNECTIVITY_SERVICE);
  assertNotNull(cm);
  assertNull("Probe still has an active network; offline evidence not established",cm.getActiveNetwork());
 }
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
    String logicalLeft=visualArabicCell(actualLeft),logicalRight=visualArabicCell(actualRight);
    boolean arabic=logicalLeft.equals(left)&&logicalRight.equals(right);
    Log.i(TAG,"PDF api="+android.os.Build.VERSION.SDK_INT+" positions="+positioned+" whole_page_exact="+wholePageArabic+" exact_cells="+arabic+" elapsed_ms="+(SystemClock.elapsedRealtime()-start));
    // Only this generated synthetic fixture is logged; no owner documents are used.
    Log.i(TAG,"PDF synthetic diagnostic whole="+value+" left="+actualLeft+" right="+actualRight);
    assertTrue("Latin position separation failed",positioned);
    assertEquals("Wrong left cell",left,logicalLeft);
    assertEquals("Wrong right cell",right,logicalRight);
   }
  } finally {f.delete();}
 }
 private Bitmap row(String value,boolean moderate){
  Bitmap b=Bitmap.createBitmap(820,130,Bitmap.Config.ARGB_8888);
  Canvas c=new Canvas(b);c.drawColor(Color.WHITE);rtl(c,value,30,24,760,48);
  if(!moderate)return b;
  Bitmap small=Bitmap.createScaledBitmap(b,615,98,true);b.recycle();
  Matrix m=new Matrix();m.postRotate(2f);
  Bitmap tilted=Bitmap.createBitmap(small,0,0,small.getWidth(),small.getHeight(),m,true);small.recycle();
  Bitmap white=Bitmap.createBitmap(tilted.getWidth(),tilted.getHeight(),Bitmap.Config.ARGB_8888);
  Canvas out=new Canvas(white);out.drawColor(Color.WHITE);out.drawBitmap(tilted,0,0,null);tilted.recycle();
  return white;
 }
 // Fixed, content-independent preprocessing. Estimate line angle from ink
 // projection, rotate back, crop ink and add a white border. No expected name
 // or OCR text is consulted during preprocessing.
 private Bitmap prepare(Bitmap src){
  int w=src.getWidth(),h=src.getHeight();
  int[] pixels=new int[w*h];src.getPixels(pixels,0,w,0,0,w,h);
  double bestScore=-1,bestSlope=0;
  for(int step=-16;step<=16;step++){
   double slope=Math.tan(Math.toRadians(step*0.25));int[] bins=new int[h+200];
   for(int y=0;y<h;y+=2)for(int x=0;x<w;x+=2){
    int p=pixels[y*w+x];if(Color.red(p)+Color.green(p)+Color.blue(p)<420){
     int b=(int)Math.round(y-slope*(x-w/2.0))+100;
     if(b>=0&&b<bins.length)bins[b]++;
    }
   }
   double score=0;for(int n:bins)score+=(double)n*n;
   if(score>bestScore){bestScore=score;bestSlope=slope;}
  }
  Bitmap rotated=Bitmap.createBitmap(w+100,h+100,Bitmap.Config.ARGB_8888);
  Canvas rc=new Canvas(rotated);rc.drawColor(Color.WHITE);rc.translate(rotated.getWidth()/2f,rotated.getHeight()/2f);
  rc.rotate((float)-Math.toDegrees(Math.atan(bestSlope)));rc.drawBitmap(src,-w/2f,-h/2f,new Paint(Paint.FILTER_BITMAP_FLAG));
  int rw=rotated.getWidth(),rh=rotated.getHeight();
  int[] p=new int[rw*rh];rotated.getPixels(p,0,rw,0,0,rw,rh);
  int l=rw,t=rh,r=-1,b=-1;
  for(int y=0;y<rh;y++)for(int x=0;x<rw;x++){
   int c=p[y*rw+x];if(Color.red(c)+Color.green(c)+Color.blue(c)<510){l=Math.min(l,x);r=Math.max(r,x);t=Math.min(t,y);b=Math.max(b,y);}
  }
  if(r<l||b<t){rotated.recycle();return src.copy(Bitmap.Config.ARGB_8888,false);}
  int cw=r-l+1,ch=b-t+1;float scale=Math.min(3f,Math.max(1f,70f/ch));
  int ow=Math.round(cw*scale)+48,oh=Math.round(ch*scale)+48;
  Bitmap out=Bitmap.createBitmap(ow,oh,Bitmap.Config.ARGB_8888);
  Canvas c=new Canvas(out);c.drawColor(Color.WHITE);
  c.drawBitmap(rotated,new Rect(l,t,r+1,b+1),new Rect(24,24,ow-24,oh-24),new Paint(Paint.FILTER_BITMAP_FLAG));
  rotated.recycle();return out;
 }
 private String recognize(TessBaseAPI tess,Bitmap raw,Bitmap prepared){
  // Fixed candidate set. Select by engine confidence only, never the expected label.
  String best="";int score=-1;
  Bitmap[] images={raw,prepared};
  int[] modes={TessBaseAPI.PageSegMode.PSM_SINGLE_LINE,TessBaseAPI.PageSegMode.PSM_RAW_LINE};
  for(Bitmap image:images)for(int mode:modes){
   tess.setPageSegMode(mode);tess.setImage(image);
   String value=norm(tess.getUTF8Text());int confidence=tess.meanConfidence();tess.clear();
   if(!value.isEmpty()&&confidence>score){best=value;score=confidence;}
  }
  return best;
 }
 private int[] measure(String kind,String[] names,String corpus,boolean preprocess) throws Exception {
  File base=new File(target().getCacheDir(),"spike-"+kind);
  File dir=new File(base,"tessdata");assertTrue(dir.mkdirs()||dir.isDirectory());
  File model=new File(dir,"ara.traineddata");
  Context instrumentation=InstrumentationRegistry.getInstrumentation().getContext();
  try(InputStream in=instrumentation.getAssets().open(kind+"/ara.traineddata");OutputStream out=new FileOutputStream(model)){
   byte[] buf=new byte[8192];int n;long total=0;
   while((n=in.read(buf))!=-1){total+=n;assertTrue(total<=15000000);out.write(buf,0,n);}
  }
  TessBaseAPI tess=new TessBaseAPI();int[] correct={0,0};long start=SystemClock.elapsedRealtime();
  long basePss=Debug.getPss(),peak=basePss;
  try{
   assertTrue("Arabic model init failed: "+kind,tess.init(base.getAbsolutePath(),"ara"));
   tess.setVariable("user_defined_dpi","300");
   tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
   for(int quality=0;quality<2;quality++){
    for(String name:names){
     Bitmap raw=row(name,quality==1);
     Bitmap image=preprocess?prepare(raw):raw;
     try{
      String value=recognize(tess,raw,image);
      if(value.equals(norm(name)))correct[quality]++;
      else Log.i(TAG,"OCR synthetic mismatch corpus="+corpus+" model="+kind+" prepared="+preprocess+" quality="+quality+" expected="+name+" got="+value);
      peak=Math.max(peak,Debug.getPss());
      tess.clear();
     } finally {if(image!=raw)image.recycle();raw.recycle();}
    }
   }
   Log.i(TAG,String.format(Locale.ROOT,"OCR api=%d model=%s corpus=%s prepared=%b model_bytes=%d clean=%d/%d moderate=%d/%d elapsed_ms=%d sampled_pss_delta_kib=%d",
    android.os.Build.VERSION.SDK_INT,kind,corpus,preprocess,model.length(),correct[0],names.length,correct[1],names.length,SystemClock.elapsedRealtime()-start,Math.max(0,peak-basePss)));
  } finally {tess.recycle();model.delete();dir.delete();base.delete();}
  return correct;
 }
 @Test public void compareArabicFastAndBest() throws Exception {
  // Artificial labels, not extracted or copied from any real roster.
  String[] names={
   "نور النموذج التجريبي","سليم الصف الاختباري","هدى المثال الاصطناعي","رامي الاختبار الأول","منى الاختبار الثاني",
   "نادر النموذج الثالث","علي الصف الرابع","سارة المثال الخامس","ريم التحقق السادس","بدر المثال السابع",
   "أمل النموذج الثامن","ياسر المثال التاسع","ربى السجل العاشر","سمية النموذج الحادي","كريم الصف الثاني عشر",
   "مرام المثال الجديد","زين النموذج الوهمي","سعد الاختبار المحلي","ليلى السجل الافتراضي","مروان المثال الأخير"
  };
  // Fixed new labels, separate from the first development corpus. No real names/records.
  String[] heldout={
   "زهراء التجربة ألف","أيمن المعمل باء","باسل المثال جيم","رغد الاختبار دال","مها الدفعة هاء",
   "غيث التجربة واو","شذى المثال زاي","فارس التحقق حاء","جنى النموذج طاء","زياد السجل ياء",
   "آلاء اختبار كاف","جواد التجربة لام","رنا النموذج ميم","فهد المثال نون","إياد التحقق سين",
   "دعاء الصف عين","هناء التجربة فاء","عمار النموذج صاد","مريم المثال قاف","سامي التحقق راء"
  };
  int[] fast=measure("fast",names,"development",true),best=measure("best",names,"development",true);
  // Model choice is based only on development results, with preference for the lighter model.
  boolean fastOk=fast[0]>=19&&fast[1]>=18,bestOk=best[0]>=19&&best[1]>=18;
  String choice=fastOk?"fast":"best";
  int[] fastValidation=measure("fast",heldout,"heldout",true);
  int[] bestValidation=measure("best",heldout,"heldout",true);
  int[] selected=choice.equals("fast")?fastValidation:bestValidation;
  assertTrue("No model passed unchanged 95%/90% thresholds on development and selected-model heldout corpus",
    (fastOk||bestOk)&&selected[0]>=19&&selected[1]>=18);
 }
}
