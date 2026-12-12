package com.auranav.app

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.util.SerialInputOutputManager
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

open class MainActivity : ComponentActivity() {
 private val handler=Handler(Looper.getMainLooper())
 private val executor=Executors.newSingleThreadExecutor()
 private var tts:TextToSpeech?=null
 private var ready=false
 private lateinit var root:LinearLayout
 private lateinit var status:TextView
 private lateinit var preview:PreviewView
 private var mode="Idle"
 private var cameraProvider:ProcessCameraProvider?=null
 private var port:UsbSerialPort?=null
 private var io:SerialInputOutputManager?=null
 private var lastPacket=0L
 private var lastSpoken=0L
 private var lastMessage=""
 private var buffer=""
 private var foreground=false
 private val usbAction="com.auranav.app.USB_PERMISSION"
 private val detector=ObjectDetection.getClient(ObjectDetectorOptions.Builder().setDetectorMode(ObjectDetectorOptions.STREAM_MODE).enableMultipleObjects().build())
 private val cameraPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ if(it && foreground && mode=="Camera") startCamera() else report("Camera unavailable") }
 private val speech=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){ result -> result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { command(it) } }
 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ if(i.action==usbAction && i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false) && foreground && mode=="USB") connectUsb() else if(i.action==UsbManager.ACTION_USB_DEVICE_DETACHED && mode=="USB"){ closeUsb(); report("USB disconnected. Detection unavailable.") } } }
 private val watchdog=object:Runnable{override fun run(){if(foreground && mode=="USB" && port!=null && SystemClock.elapsedRealtime()-lastPacket>2500) report("Sensor data unavailable. Stop and check connection.");handler.postDelayed(this,1000)}}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  tts=TextToSpeech(this){ ready=it==TextToSpeech.SUCCESS; if(ready) tts?.language=Locale.getDefault() }
  ContextCompat.registerReceiver(this,receiver,IntentFilter(usbAction).apply{addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)},ContextCompat.RECEIVER_NOT_EXPORTED)
  val scroll=ScrollView(this);root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,24,24,24);setBackgroundColor(Color.rgb(16,22,25))};scroll.addView(root);setContentView(scroll)
  ViewCompat.setOnApplyWindowInsetsListener(scroll){v,insets-> val b=insets.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);insets}
  label("AURA NAV",32);label("Accessible navigation companion",18)
  status=label("Idle • Choose a mode",22);status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
  label("Experimental aid. Not a substitute for a cane, guide dog or mobility training.",16)
  button("Automatic hybrid detection"){select("Hybrid")};button("Phone camera • object cues"){select("Camera")};button("USB-C sensor detection"){select("USB")};button("Simulation • fictional readings"){select("Simulation")};button("Stop detection"){select("Idle")}
  preview=PreviewView(this).apply{visibility=View.GONE};root.addView(preview,LinearLayout.LayoutParams(-1,420))
  button("Speak a command or destination"){listen()};button("Repeat last alert"){say(status.text.toString(),true)}
  button("Navigate to destination"){destination()};button("Public transport directions"){destination(true)};button("Share current location"){shareLocation()};button("Emergency dialler"){launch(Intent(Intent.ACTION_DIAL,Uri.parse("tel:112")))}
  button("Phone dialler"){launch(Intent(Intent.ACTION_DIAL))};button("Messages"){launch(Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:")))};button("Android settings"){launch(Intent(Settings.ACTION_SETTINGS))};button("Set or change home launcher"){homeRole()}
  label("Volume up: repeat alert. Volume down: voice command. Controls work while this screen is active.",16)
  handler.post(watchdog)
 }
 private fun label(s:String,size:Int):TextView=TextView(this).apply{text=s;textSize=size.toFloat();setTextColor(Color.WHITE);setPadding(8,12,8,12);root.addView(this)}
 private fun button(s:String,action:()->Unit){root.addView(Button(this).apply{text=s;textSize=18f;isAllCaps=false;minHeight=64.dp();setTextColor(Color.BLACK);backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(200,244,93));setOnClickListener{action()}},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=8.dp()})}
 private fun Int.dp()=(this*resources.displayMetrics.density).toInt()
 private fun say(s:String,force:Boolean=false){val now=SystemClock.elapsedRealtime();if(ready && (force || (s!=lastMessage && now-lastSpoken>2200))){tts?.speak(s,TextToSpeech.QUEUE_FLUSH,null,"aura");lastMessage=s;lastSpoken=now}}
 private fun report(s:String){status.text=s;say(s)}
 private fun buzz(){val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;v.vibrate(VibrationEffect.createOneShot(180,VibrationEffect.DEFAULT_AMPLITUDE))}
 private fun select(m:String){stopSources();mode=m;when(m){"Hybrid"->{val usb=getSystemService(USB_SERVICE) as UsbManager;if(UsbSerialProber.getDefaultProber().findAllDrivers(usb).isNotEmpty()) select("USB") else select("Camera")};"Camera"->{report("Camera object cues only. Distance unknown.");if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)startCamera() else cameraPermission.launch(Manifest.permission.CAMERA)};"USB"->connectUsb();"Simulation"->{report("SIMULATION. Fictional data only.");handler.post(simulation)};else->report("Detection stopped")}}
 private val simulation=object:Runnable{var step=0;override fun run(){if(mode!="Simulation"||!foreground)return;val readings=listOf("SIMULATION: object left, 1.2 metres","SIMULATION: object centre, 0.6 metres","SIMULATION: object right, 2 metres");report(readings[step++%readings.size]);buzz();handler.postDelayed(this,4000)}}
 private fun startCamera(){preview.visibility=View.VISIBLE;val f=ProcessCameraProvider.getInstance(this);f.addListener({if(mode!="Camera"||!foreground)return@addListener;try{cameraProvider=f.get();val p=Preview.Builder().build();p.setSurfaceProvider(preview.surfaceProvider);val a=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();a.setAnalyzer(executor){frame->analyze(frame)};cameraProvider?.unbindAll();cameraProvider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,a)}catch(e:Exception){report("Camera unavailable")}},ContextCompat.getMainExecutor(this))}
 @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
 private fun analyze(frame:ImageProxy){val img=frame.image;if(img==null){frame.close();return};val rotation=frame.imageInfo.rotationDegrees;val width=if(rotation%180==0)frame.width else frame.height;detector.process(InputImage.fromMediaImage(img,rotation)).addOnSuccessListener{objects->if(mode=="Camera"&&foreground){val obj=objects.maxByOrNull{it.boundingBox.width()*it.boundingBox.height()};if(obj==null)report("Camera: no object reported. Path not verified.") else {val x=obj.boundingBox.centerX().toFloat()/width;val dir=if(x<0.33)"left" else if(x>0.66)"right" else "centre";report("Camera: object $dir. Distance unknown.")}}}.addOnFailureListener{if(mode=="Camera")report("Camera analysis unavailable")}.addOnCompleteListener{frame.close()}}
 private fun connectUsb(){val manager=getSystemService(USB_SERVICE) as UsbManager;val driver=UsbSerialProber.getDefaultProber().findAllDrivers(manager).firstOrNull();if(driver==null){report("No supported USB serial device. Choose camera or simulation.");return};if(!manager.hasPermission(driver.device)){manager.requestPermission(driver.device,PendingIntent.getBroadcast(this,0,Intent(usbAction).setPackage(packageName),PendingIntent.FLAG_IMMUTABLE));report("Waiting for USB permission");return};try{val connection=manager.openDevice(driver.device)?:error("No connection");port=driver.ports.first();port!!.open(connection);port!!.setParameters(115200,8,UsbSerialPort.STOPBITS_1,UsbSerialPort.PARITY_NONE);lastPacket=SystemClock.elapsedRealtime();io=SerialInputOutputManager(port!!,object:SerialInputOutputManager.Listener{override fun onNewData(data:ByteArray){handler.post{if(mode=="USB"&&foreground)consume(String(data,Charsets.UTF_8))}};override fun onRunError(e:Exception){handler.post{if(mode=="USB"){closeUsb();report("USB connection lost")}}}}).also{it.start()};report("USB connected. Waiting for sensor data.")}catch(e:Exception){closeUsb();report("USB connection failed")}}
 private fun consume(chunk:String){buffer+=chunk;if(buffer.length>8192){buffer="";return};while(buffer.contains('\n')){val line=buffer.substringBefore('\n');buffer=buffer.substringAfter('\n');try{val j=JSONObject(line);val values=listOf("left","center","right").map{j.getDouble(it)};if(values.any{!it.isFinite()||it<=0||it>4000})continue;lastPacket=SystemClock.elapsedRealtime();val min=values.minOrNull()!!;val dir=listOf("left","centre","right")[values.indexOf(min)];report("USB: nearest reported object $dir, ${String.format(Locale.US,"%.1f",min/1000)} metres");if(min<1000 && SystemClock.elapsedRealtime()-lastBuzz>1500){buzz();lastBuzz=SystemClock.elapsedRealtime()}}catch(_:Exception){}}}
 private var lastBuzz=0L
 private fun closeUsb(){try{io?.stop();port?.close()}catch(_:Exception){};io=null;port=null;buffer=""}
 private fun stopSources(){handler.removeCallbacks(simulation);cameraProvider?.unbindAll();if(::preview.isInitialized)preview.visibility=View.GONE;closeUsb()}
 private fun launch(i:Intent){try{startActivity(i)}catch(_:Exception){report("No compatible application installed")}}
 private fun listen(){try{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT,"Say camera, USB, simulation, stop, repeat, or navigate to a place"))}catch(_:Exception){report("Speech recognition unavailable")}}
 private fun command(s:String){val c=s.lowercase(Locale.ROOT);when{c.startsWith("navigate to ")->navigate(s.substring(12));c=="camera"->select("Camera");c=="usb"->select("USB");c=="simulation"->select("Simulation");c=="stop"->select("Idle");c=="repeat"->say(status.text.toString(),true);c=="hybrid"->select("Hybrid");else->report("Command not recognised")}}
 private fun destination(transit:Boolean=false){val input=EditText(this).apply{hint="Destination";setSingleLine()};android.app.AlertDialog.Builder(this).setTitle("Destination").setView(input).setPositiveButton("Open maps"){_,_->navigate(input.text.toString(),transit)}.setNegativeButton("Cancel",null).show()}
 private fun navigate(s:String,transit:Boolean=false){if(s.isBlank())return;val url="https://www.google.com/maps/dir/?api=1&destination="+Uri.encode(s)+"&travelmode="+(if(transit)"transit" else "walking");launch(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}
 private fun shareLocation(){if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),5);report("Grant location permission, then try again");return};val lm=getSystemService(LOCATION_SERVICE) as android.location.LocationManager;val loc=try{lm.getProviders(true).mapNotNull{lm.getLastKnownLocation(it)}.maxByOrNull{it.elapsedRealtimeNanos}}catch(_:Exception){null};if(loc==null||SystemClock.elapsedRealtimeNanos()-loc.elapsedRealtimeNanos>120_000_000_000L){report("No recent location available. Open maps and try again.");return};launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"My last known location: https://maps.google.com/?q=${loc.latitude},${loc.longitude}"),"Share location"))}
 private fun homeRole(){if(Build.VERSION.SDK_INT>=29){val r=getSystemService(RoleManager::class.java);if(r.isRoleAvailable(RoleManager.ROLE_HOME)&&!r.isRoleHeld(RoleManager.ROLE_HOME)){launch(r.createRequestRoleIntent(RoleManager.ROLE_HOME));return}};launch(Intent(Settings.ACTION_HOME_SETTINGS))}
 override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean{if(event.repeatCount==0){when(keyCode){KeyEvent.KEYCODE_VOLUME_UP->{say(status.text.toString(),true);return true};KeyEvent.KEYCODE_VOLUME_DOWN->{listen();return true}}};return super.onKeyDown(keyCode,event)}
 override fun onStart(){super.onStart();foreground=true}
 override fun onStop(){foreground=false;stopSources();mode="Idle";status.text="Detection stopped while app is away";super.onStop()}
 override fun onDestroy(){handler.removeCallbacksAndMessages(null);unregisterReceiver(receiver);stopSources();detector.close();executor.shutdown();tts?.shutdown();super.onDestroy()}
}
class HomeActivity:MainActivity()
