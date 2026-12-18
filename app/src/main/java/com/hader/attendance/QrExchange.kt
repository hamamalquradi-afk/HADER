package com.hader.attendance

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.Camera
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.WriterException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.Executors

internal object QrExchange {
 const val RESULT="com.hader.attendance.QR_TEXT"
 fun matrix(value:String):com.google.zxing.common.BitMatrix? {
  if(!QrInput.accepts(value))return null
  return try{QRCodeWriter().encode(value,BarcodeFormat.QR_CODE,768,768)}catch(_:WriterException){null}
   catch(_:IllegalArgumentException){null}
 }
 fun bitmap(value:String):Bitmap? {
  val matrix=matrix(value)?:return null
  val size=matrix.width
  val pixels=IntArray(size*size){i->if(matrix[i%size,i/size])Color.BLACK else Color.WHITE}
  return Bitmap.createBitmap(pixels,size,size,Bitmap.Config.ARGB_8888)
 }
 fun decodeFrame(bytes:ByteArray,width:Int,height:Int):String? {
  if(!QrInput.hasUsableFrame(width,height,bytes.size))return null
  return try{
   val yuv=PlanarYUVLuminanceSource(bytes,width,height,0,0,width,height,false)
   QRCodeReader().decode(BinaryBitmap(HybridBinarizer(yuv))).text?.takeIf(QrInput::accepts)
  }catch(_:ReaderException){null}catch(_:IllegalArgumentException){null}
 }
}

@Suppress("DEPRECATION")
class QrScannerActivity:Activity(),SurfaceHolder.Callback {
 private lateinit var surface:SurfaceView
 private val decoder=Executors.newSingleThreadExecutor()
 private var camera:Camera?=null
 private var surfaceReady=false
 private var resumed=false

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  surface=SurfaceView(this)
  surface.holder.addCallback(this)
  setContentView(LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   addView(TextView(context).apply{text="وجّه الكاميرا إلى رمز حاضر";textSize=18f})
   addView(surface,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f))
  })
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
   requestPermissions(arrayOf(Manifest.permission.CAMERA),1)
 }

 override fun onResume(){super.onResume();resumed=true;startCamera()}
 override fun onPause(){resumed=false;stopCamera();super.onPause()}
 override fun onDestroy(){decoder.shutdownNow();super.onDestroy()}
 override fun surfaceCreated(holder:SurfaceHolder){surfaceReady=true;startCamera()}
 override fun surfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int)=Unit
 override fun surfaceDestroyed(holder:SurfaceHolder){surfaceReady=false;stopCamera()}
 override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,results:IntArray){
  super.onRequestPermissionsResult(requestCode,permissions,results)
  if(requestCode==1&&results.firstOrNull()==PackageManager.PERMISSION_GRANTED)startCamera() else finish()
 }

 private fun startCamera(){
  if(!resumed||!surfaceReady||camera!=null||checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return
  try{
   val index=(0 until Camera.getNumberOfCameras()).firstOrNull{
    val info=Camera.CameraInfo()
    Camera.getCameraInfo(it,info)
    info.facing==Camera.CameraInfo.CAMERA_FACING_BACK
   }?:throw IllegalStateException()
   val c=Camera.open(index)
   camera=c
   c.setErrorCallback{_,source->if(camera===source&&!isFinishing)cameraUnavailable()}
   val info=Camera.CameraInfo()
   Camera.getCameraInfo(index,info)
   c.setDisplayOrientation(info.orientation)
   val params=c.parameters
   if(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in params.supportedFocusModes.orEmpty()){
    params.focusMode=Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
    c.parameters=params
   }
   c.setPreviewDisplay(surface.holder)
   c.startPreview()
   scan(c)
  }catch(_:Exception){cameraUnavailable()}
 }

 private fun cameraUnavailable(){
  stopCamera()
  if(isFinishing)return
  Toast.makeText(this,"تعذر تشغيل الكاميرا؛ استخدم لصق النص",Toast.LENGTH_LONG).show()
  finish()
 }

 private fun scan(c:Camera){
  if(camera!==c||!resumed)return
  QrCameraCalls.rearm(::cameraUnavailable){
   val size=c.parameters.previewSize
   c.setOneShotPreviewCallback{bytes,source->
    if(camera!==source||!resumed||isFinishing)return@setOneShotPreviewCallback
    if(bytes==null||!QrInput.hasUsableFrame(size.width,size.height,bytes.size)){
     // A rejected frame must not consume the only registered callback.
     scan(c)
     return@setOneShotPreviewCallback
    }
    decoder.execute{
     val text=QrExchange.decodeFrame(bytes,size.width,size.height)
     runOnUiThread{
      if(!isFinishing&&camera===c&&resumed){
       if(text!=null){
        setResult(RESULT_OK,Intent().putExtra(QrExchange.RESULT,text))
        finish()
       }else scan(c)
      }
     }
    }
   }
  }
 }

 private fun stopCamera(){
  val c=camera?:return
  camera=null
  QrCameraCalls.close({c.setPreviewCallback(null);c.setErrorCallback(null)},c::stopPreview,c::release)
 }
}
