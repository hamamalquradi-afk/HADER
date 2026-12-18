package com.hader.attendance

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.Executor

/** BLE only transports the signed challenge and proof. The administration service validates both. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal class BluetoothAttendance(private val context:Context,private val worker:Executor):AutoCloseable{
 private val manager=context.getSystemService(BluetoothManager::class.java)
 private val main=Handler(Looper.getMainLooper())
 @Volatile private var server:BluetoothGattServer?=null
 private var client:BluetoothGatt?=null
 private var advertising:AdvertiseCallback?=null
 private var scanner:ScanCallback?=null
 @Volatile private var generation=0

 private fun enqueue(operation:Int,action:()->Unit)=BleCallbackGate.enqueue(worker,{generation==operation},action)

 fun host(authorize:()->Unit,issue:()->String,accept:(String)->Unit,events:(String)->Unit){
  close()
  val adapter=requireNotNull(manager?.adapter?.takeIf{it.isEnabled}){"فعّل البلوتوث أولًا"}
  val advertiser=requireNotNull(adapter.bluetoothLeAdvertiser){"هذا الجهاز لا يدعم إعلان BLE"}
  val operation=generation
  val pending=mutableMapOf<String,ByteArray>()
  // Android can queue a callback before Bluetooth is disabled or permission is revoked.
  fun respond(active:BluetoothGattServer,device:BluetoothDevice,requestId:Int,status:Int,offset:Int,value:ByteArray?){
   if(generation!=operation)return
   try{
    active.sendResponse(device,requestId,status,offset,value)
   }catch(e:RuntimeException){
    if(e !is SecurityException&&e !is IllegalStateException)throw e
    main.post{
     if(generation!=operation)return@post
     close()
     events("توقف الحضور عبر البلوتوث؛ تحقق من تشغيل البلوتوث وصلاحياته ثم أعد المحاولة")
    }
   }
  }

  val callback=object:BluetoothGattServerCallback(){
   override fun onServiceAdded(status:Int,service:BluetoothGattService){
    main.post{
     if(generation!=operation)return@post
     if(status!=BluetoothGatt.GATT_SUCCESS){events("تعذر فتح خدمة الحضور");close();return@post}
     val ad=object:AdvertiseCallback(){
      override fun onStartSuccess(settingsInEffect:AdvertiseSettings){if(generation==operation)events("الحضور عبر البلوتوث متاح")}
      override fun onStartFailure(errorCode:Int){if(generation==operation){events("تعذر إعلان الحضور عبر البلوتوث");close()}}
     }
     advertising=ad
     try{advertiser.startAdvertising(
      AdvertiseSettings.Builder().setConnectable(true).setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).build(),
      AdvertiseData.Builder().addServiceUuid(ParcelUuid(SERVICE)).build(),ad)
     }catch(_:Exception){events("تعذر إعلان الحضور عبر البلوتوث");close()}
    }
   }

   override fun onCharacteristicReadRequest(device:BluetoothDevice,requestId:Int,offset:Int,characteristic:BluetoothGattCharacteristic){
    enqueue(operation){
     val active=server?:return@enqueue
     if(characteristic.uuid!=CHALLENGE||offset<0){
      respond(active,device,requestId,BluetoothGatt.GATT_FAILURE,offset,null)
      return@enqueue
     }
     val address=device.address
     val bytes=try{
      authorize()
      if(offset==0){
       require(address in pending||pending.size<MAX_CLIENTS)
       issue().toByteArray(Charsets.US_ASCII).also{require(it.size in 1..MAX_ATTRIBUTE);pending[address]=it}
      }else requireNotNull(pending[address])
     }catch(_:Exception){pending.remove(address);null}
     if(bytes==null||offset>=bytes.size)
      respond(active,device,requestId,BluetoothGatt.GATT_FAILURE,offset,null)
     else respond(active,device,requestId,BluetoothGatt.GATT_SUCCESS,offset,bytes.copyOfRange(offset,bytes.size))
    }
   }

   override fun onCharacteristicWriteRequest(device:BluetoothDevice,requestId:Int,characteristic:BluetoothGattCharacteristic,
     preparedWrite:Boolean,responseNeeded:Boolean,offset:Int,value:ByteArray){
    enqueue(operation){
     val active=server?:return@enqueue
     try{
      val original=pending.remove(device.address)
      authorize()
      require(characteristic.uuid==PROOF&&!preparedWrite&&responseNeeded&&offset==0&&original!=null&&value.size in 1..MAX_ATTRIBUTE)
      val proof=String(value,Charsets.US_ASCII)
      val prefix="HADER-ATTEND-PROOF-v1|"+String(original,Charsets.US_ASCII)+"|"
      require(proof.startsWith(prefix))
      if(generation!=operation)return@enqueue
      accept(proof)
     }catch(_:Exception){
      if(responseNeeded)respond(active,device,requestId,BluetoothGatt.GATT_FAILURE,0,null)
      return@enqueue
     }
     respond(active,device,requestId,BluetoothGatt.GATT_SUCCESS,0,null)
     main.post{if(generation==operation)events("تم تسجيل إثبات حضور عبر البلوتوث")}
    }
   }

   override fun onConnectionStateChange(device:BluetoothDevice,status:Int,newState:Int){
    if(newState==BluetoothProfile.STATE_DISCONNECTED)enqueue(operation){pending.remove(device.address)}
   }
  }
  val gatt=requireNotNull(manager.openGattServer(context,callback)){"تعذر فتح خادم البلوتوث"}
  server=gatt
  val service=BluetoothGattService(SERVICE,BluetoothGattService.SERVICE_TYPE_PRIMARY)
  service.addCharacteristic(BluetoothGattCharacteristic(CHALLENGE,BluetoothGattCharacteristic.PROPERTY_READ,BluetoothGattCharacteristic.PERMISSION_READ))
  service.addCharacteristic(BluetoothGattCharacteristic(PROOF,BluetoothGattCharacteristic.PROPERTY_WRITE,BluetoothGattCharacteristic.PERMISSION_WRITE))
  try{check(gatt.addService(service)){"تعذر بدء حضور البلوتوث"}}
  catch(e:Exception){close();throw e}
 }

 fun find(found:(List<BluetoothDevice>)->Unit,failed:(String)->Unit){
  close()
  val operation=generation
  val scan=requireNotNull(manager?.adapter?.takeIf{it.isEnabled}?.bluetoothLeScanner){"فعّل البلوتوث أولًا"}
  val devices=linkedMapOf<String,BluetoothDevice>()
  val callback=object:ScanCallback(){
   override fun onScanResult(callbackType:Int,result:ScanResult){if(generation==operation&&devices.size<MAX_CLIENTS)devices[result.device.address]=result.device}
   override fun onScanFailed(errorCode:Int){if(generation==operation){close();failed("تعذر البحث عن جلسات البلوتوث")}}
  }
  scanner=callback
  try{scan.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()),
   ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback)}
  catch(e:Exception){close();throw e}
  main.postDelayed({
   if(generation==operation){
    close()
    found(devices.values.toList())
   }
  },5000)
 }

 fun submit(device:BluetoothDevice,proof:(String)->String,done:(Boolean)->Unit){
  close()
  val operation=generation
  fun finish(ok:Boolean){main.post{if(generation==operation){close();done(ok)}}}
  // Permission or adapter state can change between any two Android GATT callbacks.
  fun request(next:()->Boolean){
   BleCallbackGate.request({generation==operation},next){finish(false)}
  }
  val callback=object:BluetoothGattCallback(){
   private var mtu=23
   override fun onConnectionStateChange(gatt:BluetoothGatt,status:Int,newState:Int){
    if(generation!=operation)return
    if(status==BluetoothGatt.GATT_SUCCESS&&newState==BluetoothProfile.STATE_CONNECTED){
     request{gatt.requestMtu(517)}
    }else if(newState==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS)finish(false)
   }
   override fun onMtuChanged(gatt:BluetoothGatt,mtu:Int,status:Int){
    this.mtu=mtu
    request{status==BluetoothGatt.GATT_SUCCESS&&gatt.discoverServices()}
   }
   override fun onServicesDiscovered(gatt:BluetoothGatt,status:Int){
    request{
     if(status!=BluetoothGatt.GATT_SUCCESS)false
     else gatt.getService(SERVICE)?.getCharacteristic(CHALLENGE)?.let{gatt.readCharacteristic(it)}==true
    }
   }
   override fun onCharacteristicRead(gatt:BluetoothGatt,value:BluetoothGattCharacteristic,status:Int){
    read(gatt,value.uuid,value.value,status)
   }
   override fun onCharacteristicRead(gatt:BluetoothGatt,value:BluetoothGattCharacteristic,bytes:ByteArray,status:Int){
    read(gatt,value.uuid,bytes,status)
   }
   private fun read(gatt:BluetoothGatt,id:UUID,bytes:ByteArray?,status:Int){
    if(generation!=operation)return
    if(status!=BluetoothGatt.GATT_SUCCESS||id!=CHALLENGE||bytes==null||bytes.size !in 1..MAX_ATTRIBUTE){finish(false);return}
    enqueue(operation){
     try{
      val signed=proof(String(bytes,Charsets.US_ASCII)).toByteArray(Charsets.US_ASCII)
      require(signed.size in 1..minOf(mtu-3,MAX_ATTRIBUTE))
      request{
       val endpoint=gatt.getService(SERVICE)?.getCharacteristic(PROOF)?:return@request false
       endpoint.value=signed
       endpoint.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
       gatt.writeCharacteristic(endpoint)
      }
     }catch(_:Exception){finish(false)}
    }
   }
   override fun onCharacteristicWrite(gatt:BluetoothGatt,value:BluetoothGattCharacteristic,status:Int){
    finish(value.uuid==PROOF&&status==BluetoothGatt.GATT_SUCCESS)
   }
  }
  client=device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
  if(client==null)finish(false)
  main.postDelayed({if(generation==operation)finish(false)},20_000)
 }

 override fun close(){
  generation++
  val adapter=manager?.adapter
  scanner?.let{runCatching{adapter?.bluetoothLeScanner?.stopScan(it)}};scanner=null
  advertising?.let{runCatching{adapter?.bluetoothLeAdvertiser?.stopAdvertising(it)}};advertising=null
  client?.let{runCatching{it.disconnect()};runCatching{it.close()}};client=null
  server?.let{runCatching{it.close()}};server=null
 }

 private companion object{
  val SERVICE:UUID=UUID.fromString("5baae02c-d87c-41b7-a24b-88561fb4e504")
  val CHALLENGE:UUID=UUID.fromString("fa2c56f2-764c-4530-9752-deacade1bbda")
  val PROOF:UUID=UUID.fromString("6cbcd452-e89b-41dc-963b-867184f56c17")
  const val MAX_CLIENTS=12
  const val MAX_ATTRIBUTE=512
 }
}
