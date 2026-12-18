package com.hader.attendance

/** Legacy Android Camera can throw after permission or camera-service loss. */
internal object QrCameraCalls {
 fun rearm(unavailable:()->Unit,register:()->Unit){
  try{register()}catch(_:RuntimeException){unavailable()}
 }

 fun close(detachCallbacks:()->Unit,stopPreview:()->Unit,release:()->Unit){
  try{detachCallbacks()}catch(_:RuntimeException){}
  try{stopPreview()}catch(_:RuntimeException){}
  try{release()}catch(_:RuntimeException){}
 }
}
