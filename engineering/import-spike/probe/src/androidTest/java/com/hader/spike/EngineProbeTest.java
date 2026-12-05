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
 private static void rtl(Canvas canvas,String value,int x,int y,int width,float size){
  TextPaint paint=new TextPaint(Paint.ANTI_ALIAS_FLAG);paint.setColor(Color.BLACK);paint.setTextSize(size);
  StaticLayout layout=StaticLayout.Builder.obtain(value,0,value.length(),paint,width)
   .setTextDirection(TextDirectionHeuristics.RTL).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
  canvas.save();canvas.translate(x,y);layout.draw(canvas);canvas.restore();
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
    boolean arabic=value.contains(left)&&value.contains(right);
    Log.i(TAG,"PDF api="+android.os.Build.VERSION.SDK_INT+" positions="+positioned+" exact_arabic="+arabic+" elapsed_ms="+(SystemClock.elapsedRealtime()-start));
    assertTrue("Latin position separation failed",positioned);
    assertTrue("Arabic logical text failed; requires parser or fixture investigation",arabic);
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
 private int[] measure(String kind,String[] names) throws Exception {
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
   tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE);
   for(int quality=0;quality<2;quality++){
    for(String name:names){
     Bitmap image=row(name,quality==1);
     try{
      tess.setImage(image);
      String value=norm(tess.getUTF8Text());
      if(value.equals(norm(name)))correct[quality]++;
      peak=Math.max(peak,Debug.getPss());
      tess.clear();
     } finally {image.recycle();}
    }
   }
   Log.i(TAG,String.format(Locale.ROOT,"OCR api=%d model=%s model_bytes=%d clean=%d/%d moderate=%d/%d elapsed_ms=%d sampled_pss_delta_kib=%d",
    android.os.Build.VERSION.SDK_INT,kind,model.length(),correct[0],names.length,correct[1],names.length,SystemClock.elapsedRealtime()-start,Math.max(0,peak-basePss)));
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
  int[] fast=measure("fast",names),best=measure("best",names);
  assertTrue("Neither model met initial clean 95% and moderate 90% exact-field targets",
    (fast[0]>=19&&fast[1]>=18)||(best[0]>=19&&best[1]>=18));
 }
}
