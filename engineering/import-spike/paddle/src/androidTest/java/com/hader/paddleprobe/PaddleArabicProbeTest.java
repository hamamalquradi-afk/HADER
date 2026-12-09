package com.hader.paddleprobe;

import android.content.Context;
import android.graphics.*;
import android.os.Debug;
import android.os.SystemClock;
import android.text.*;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Isolated synthetic cropped-line experiment, not a production OCR pipeline. */
@RunWith(AndroidJUnit4.class)
public class PaddleArabicProbeTest {
 private Context testContext(){return InstrumentationRegistry.getInstrumentation().getContext();}
 private byte[] asset(String name,int cap)throws Exception{
  try(InputStream in=testContext().getAssets().open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()){
   byte[] b=new byte[8192];int n;
   while((n=in.read(b))!=-1){assertTrue(n>0&&out.size()+n<=cap);out.write(b,0,n);}return out.toByteArray();
  }
 }
 private Bitmap row(String text,boolean moderate){
  Bitmap b=Bitmap.createBitmap(820,130,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(b);c.drawColor(Color.WHITE);
  TextPaint p=new TextPaint(Paint.ANTI_ALIAS_FLAG);p.setColor(Color.BLACK);p.setTextSize(48);p.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
  StaticLayout l=StaticLayout.Builder.obtain(text,0,text.length(),p,760).setTextDirection(TextDirectionHeuristics.RTL).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
  c.save();c.translate(30,24);l.draw(c);c.restore();
  if(!moderate)return b;
  Bitmap small=Bitmap.createScaledBitmap(b,615,98,true);b.recycle();
  Matrix matrix=new Matrix();matrix.postRotate(2f);
  Bitmap tilted=Bitmap.createBitmap(small,0,0,small.getWidth(),small.getHeight(),matrix,true);small.recycle();
  Bitmap white=Bitmap.createBitmap(tilted.getWidth(),tilted.getHeight(),Bitmap.Config.ARGB_8888);Canvas dst=new Canvas(white);dst.drawColor(Color.WHITE);dst.drawBitmap(tilted,0,0,null);tilted.recycle();return white;
 }
 private FloatBuffer input(Bitmap src,int width){
  int w=src.getWidth(),h=src.getHeight();assertTrue((long)w*h<=4000000);
  int[] pix=new int[w*h];src.getPixels(pix,0,w,0,0,w,h);
  int x0=w,y0=h,x1=-1,y1=-1;
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){int q=pix[y*w+x];if(Color.red(q)+Color.green(q)+Color.blue(q)<540){x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=Math.max(y1,y);}}
  assertTrue("empty crop",x1>=x0&&y1>=y0);
  x0=Math.max(0,x0-4);y0=Math.max(0,y0-4);x1=Math.min(w-1,x1+4);y1=Math.min(h-1,y1+4);
  int fitted=(int)Math.ceil(48.0*(x1-x0+1)/(y1-y0+1));
  assertTrue("line too wide; split explicitly",fitted<=width);
  Bitmap scaled=Bitmap.createBitmap(width,48,Bitmap.Config.ARGB_8888);
  Canvas c=new Canvas(scaled);c.drawColor(Color.WHITE);c.drawBitmap(src,new Rect(x0,y0,x1+1,y1+1),new Rect(0,0,fitted,48),new Paint(Paint.FILTER_BITMAP_FLAG));
  int[] cells=new int[width*48];scaled.getPixels(cells,0,width,0,0,width,48);scaled.recycle();
  float[] data=new float[3*width*48];int plane=width*48;
  for(int i=0;i<plane;i++){if(i%width>=fitted)continue;int q=cells[i];data[i]=Color.blue(q)/127.5f-1;data[i+plane]=Color.green(q)/127.5f-1;data[i+2*plane]=Color.red(q)/127.5f-1;}
  return FloatBuffer.wrap(data);
 }
 private String decode(float[][] scores,JSONArray chars)throws Exception{
  StringBuilder out=new StringBuilder();int previous=-1;
  for(float[] step:scores){
   assertEquals("model dictionary width",chars.length()+1,step.length);
   int best=0;for(int j=0;j<step.length;j++){assertTrue(Float.isFinite(step[j]));if(step[j]>step[best])best=j;}
   if(best!=0&&best!=previous)out.append(chars.getString(best-1));previous=best;
  }
  // Model-specific visual-to-logical CTC decoding (not a generic PDF reorder).
  // Preserve runs of Latin letters and digits, including Arabic digits.
  String raw=out.toString();ArrayList<String> runs=new ArrayList<>();StringBuilder ltr=new StringBuilder();
  raw.codePoints().forEach(cp->{boolean keep=(cp>='a'&&cp<='z')||(cp>='A'&&cp<='Z')||Character.isDigit(cp)||" :*./%+-".indexOf(cp)>=0;
   if(keep)ltr.appendCodePoint(cp);else{if(ltr.length()>0){runs.add(ltr.toString());ltr.setLength(0);}runs.add(new String(Character.toChars(cp)));}
  });
  if(ltr.length()>0)runs.add(ltr.toString());Collections.reverse(runs);return String.join("",runs).trim();
 }
 private String infer(OrtEnvironment env,OrtSession session,JSONArray chars,Bitmap bitmap)throws Exception{
  String name=session.getInputNames().iterator().next();TensorInfo info=(TensorInfo)session.getInputInfo().get(name).getInfo();long[] shape=info.getShape();
  assertEquals(4,shape.length);assertTrue(shape[0]==1||shape[0]<0);assertEquals(3,shape[1]);assertEquals(48,shape[2]);
  int width=shape[3]>0?(int)shape[3]:960;assertTrue(width>=160&&width<=960);
  try(OnnxTensor x=OnnxTensor.createTensor(env,input(bitmap,width),new long[]{1,3,48,width});OrtSession.Result result=session.run(Collections.singletonMap(name,x))){
   Object value=result.get(0).getValue();assertTrue(value instanceof float[][][]);float[][][] output=(float[][][])value;assertEquals(1,output.length);assertTrue(output[0].length>0&&output[0].length<=1000);return decode(output[0],chars);
  }
 }
 @Test public void arabicHeldoutAccuracy()throws Exception{
  Context target=InstrumentationRegistry.getInstrumentation().getTargetContext();
  assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED,target.checkSelfPermission(android.Manifest.permission.INTERNET));
  byte[] model=asset("model.onnx",15000000);JSONArray chars=new JSONArray(new String(asset("dictionary.json",65536),StandardCharsets.UTF_8));
  JSONObject corpus=new JSONObject(new String(asset("corpus.json",65536),StandardCharsets.UTF_8));
  OrtEnvironment env=OrtEnvironment.getEnvironment();
  try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
   opts.setIntraOpNumThreads(2);opts.setInterOpNumThreads(1);
   try(OrtSession session=env.createSession(model,opts)){
    int[][] counts=new int[2][2];long started=SystemClock.elapsedRealtime(),base=Debug.getPss(),peak=base;
    String[] sets={"names","heldout"};
    for(int k=0;k<2;k++)for(int quality=0;quality<2;quality++){
     JSONArray labels=corpus.getJSONArray(sets[k]);assertEquals(20,labels.length());
     for(int i=0;i<labels.length();i++){
      String expected=labels.getString(i);Bitmap b=row(expected,quality==1);
      try{String actual=infer(env,session,chars,b);if(expected.equals(actual))counts[k][quality]++;peak=Math.max(peak,Debug.getPss());}finally{b.recycle();}
     }
    }
    Log.i("HADER-PADDLE","development="+counts[0][0]+"/20,"+counts[0][1]+"/20 heldout="+counts[1][0]+"/20,"+counts[1][1]+"/20 elapsed_ms="+(SystemClock.elapsedRealtime()-started)+" sampled_pss_delta_kib="+Math.max(0,peak-base)+" model_bytes="+model.length);
    assertTrue("Unchanged 95%/90% gates on both corpora",counts[0][0]>=19&&counts[0][1]>=18&&counts[1][0]>=19&&counts[1][1]>=18);
   }
  }
 }
}
