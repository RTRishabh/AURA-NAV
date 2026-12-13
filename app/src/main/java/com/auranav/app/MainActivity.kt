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

 private var tab="Explore"
 private var lastStatus="Ready to assist."
 private val ink=Color.rgb(16,18,17)
 private val panel=Color.rgb(35,40,37)
 private val lime=Color.rgb(228,245,107)
 private val muted=Color.rgb(178,188,180)
 private lateinit var nav:LinearLayout
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  window.statusBarColor=ink;window.navigationBarColor=ink
  tts=TextToSpeech(this){ready=it==TextToSpeech.SUCCESS;if(ready)tts?.language=Locale.getDefault()}
  ContextCompat.registerReceiver(this,receiver,IntentFilter(usbAction).apply{addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)},ContextCompat.RECEIVER_NOT_EXPORTED)
  val outer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(ink)}
  val scroll=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(18.dp(),12.dp(),18.dp(),18.dp());setBackgroundColor(ink)}
  scroll.addView(root);outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  nav=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setBackgroundColor(panel);setPadding(7.dp(),7.dp(),7.dp(),7.dp())}
  outer.addView(nav);setContentView(outer)
  ViewCompat.setOnApplyWindowInsetsListener(outer){v,insets->val i=insets.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(i.left,i.top,i.right,i.bottom);insets}
  preview=PreviewView(this).apply{visibility=View.GONE}
  render();handler.post(watchdog)
 }
 private fun shape(color:Int):android.graphics.drawable.GradientDrawable=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=20.dp().toFloat()}
 private fun title(s:String,big:Boolean=false){TextView(this).apply{text=s;textSize=if(big)29f else 21f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE);setPadding(7.dp(),6.dp(),7.dp(),10.dp());root.addView(this)}}
 private fun hint(s:String){label(s,15).setTextColor(muted)}
 private fun card(name:String,desc:String="",body:()->Unit){
  val old=root;val holder=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(13.dp(),12.dp(),13.dp(),13.dp());background=shape(panel)}
  old.addView(holder,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=12.dp()})
  root=holder;title(name);if(desc.isNotBlank())hint(desc);body();root=old
 }
 private fun go(t:String){tab=t;render()}
 private fun render(){
  root.removeAllViews();nav.removeAllViews()
  val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  root.addView(header)
  header.addView(TextView(this).apply{text="AURA / NAV";textSize=16f;letterSpacing=.16f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(lime)},LinearLayout.LayoutParams(0,-2,1f))
  header.addView(TextView(this).apply{text="⚙  Settings";textSize=15f;setTextColor(Color.WHITE);setPadding(12.dp(),14.dp(),8.dp(),14.dp());setOnClickListener{go("Settings")}})
  when(tab){
   "Explore"->{
    hint("EXPLORE  /  SPATIAL AWARENESS");title("Understand your surroundings.",true)
    hint("Voice-first object cues, haptics and external sensor awareness.")
    card("Detection status","Live feedback appears here"){
     status=label(lastStatus,20).apply{setTextColor(lime);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
     if(mode!="Idle")button("■  Stop detection"){select("Idle")}
    }
    card("Start exploring","Choose how AURA detects surrounding objects."){
     button("✦  Automatic hybrid detection"){select("Hybrid")}
     button("◎  Phone camera object cues"){select("Camera")}
     button("⌁  USB-C external sensor"){select("USB")}
     button("▷  Practice simulation"){select("Simulation")}
     (preview.parent as? android.view.ViewGroup)?.removeView(preview)
     root.addView(preview,LinearLayout.LayoutParams(-1,230.dp()))
    }
    card("Quick actions"){
     button("➤  Start navigation"){go("Navigate")}
     button("▤  Public transport help"){go("Transport")}
    }
   }
   "Navigate"->{
    hint("NAVIGATE  /  WAYFINDING");title("Where would you like to go?",true)
    card("Plan a journey","Open walking directions in Maps."){
     button("➤  Enter destination"){destination()}
     button("↗  Share last known location"){shareLocation()}
    }
    card("Spatial assistance","Use detection while planning a trip."){
     status=label(lastStatus,19).apply{setTextColor(lime)}
     button("✦  Hybrid awareness"){select("Hybrid")}
     button("▷  Practise obstacle cues"){select("Simulation")}
     if(mode!="Idle")button("■  Stop detection"){select("Idle")}
    }
   }
   "Transport"->{
    hint("TRANSPORT  /  INDEPENDENT TRAVEL");title("Find your connection.",true)
    card("Journey planning","Use public transport directions."){
     button("▤  Plan bus or train journey"){destination(true)}
     button("🎙  Ask AURA"){listen()}
    }
    card("Station practice","Fictional readings for jury demonstration."){
     button("▷  Run simulation"){select("Simulation")}
     status=label(lastStatus,19).apply{setTextColor(lime)}
     if(mode!="Idle")button("■  Stop simulation"){select("Idle")}
    }
    card("Explore your surroundings","Camera provides object cues, not verified bus-number recognition."){
     button("◎  Open camera mode"){go("Explore");select("Camera")}
    }
   }
   "Emergency"->{
    hint("EMERGENCY  /  GET HELP");title("Help is within reach.",true)
    card("Emergency assistance","Opens your dialler without placing a call automatically."){
     button("✚  Emergency services · 112"){launch(Intent(Intent.ACTION_DIAL,Uri.parse("tel:112")))}
     button("↗  Share recent location"){shareLocation()}
    }
    card("Contact someone"){
     button("▤  Write a message"){launch(Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:")))}
     button("◉  Open dialler"){launch(Intent(Intent.ACTION_DIAL))}
    }
    status=label(lastStatus,17).apply{setTextColor(lime)}
   }
   else->{
    hint("SETTINGS  /  ACCESSIBILITY");title("Personalise your experience.",true)
    card("Audio and haptics"){
     button("◉  Test spoken guidance"){say("AURA NAV voice assistance ready.",true)}
     button("⌁  Test vibration"){buzz()}
     button("🎙  Voice command"){listen()}
    }
    card("Physical controls","While AURA is on screen, volume up repeats and volume down opens voice commands."){
     button("⚙  Android settings"){launch(Intent(Settings.ACTION_SETTINGS))}
     button("⌂  Set home launcher"){homeRole()}
    }
    status=label(lastStatus,16).apply{setTextColor(lime)}
   }
  }
  card("Speak to AURA","Voice assistance from anywhere in the app."){
   button("🎙  Speak a command"){listen()}
   button("↻  Repeat guidance"){say(lastStatus,true)}
   hint("Volume up: repeat  •  Volume down: voice")
  }
  hint("EXPERIMENTAL ASSISTIVE PROTOTYPE. Not a substitute for a cane, guide dog or mobility training.")
  val tabs=listOf("Explore","Navigate","Transport","Emergency")
  val icons=listOf("◉","➤","▤","✚")
  for(i in tabs.indices){
   val t=tabs[i]
   val item=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(1.dp(),9.dp(),1.dp(),9.dp());background=shape(if(tab==t)Color.rgb(56,65,44)else panel);isFocusable=true;contentDescription=t+" tab";setOnClickListener{go(t)}}
   item.addView(TextView(this).apply{text=icons[i];textSize=23f;gravity=Gravity.CENTER;setTextColor(if(tab==t)lime else muted)})
   item.addView(TextView(this).apply{text=t;textSize=12f;gravity=Gravity.CENTER;setTextColor(if(tab==t)lime else Color.WHITE)})
   nav.addView(item,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=2.dp();marginEnd=2.dp()})
  }
 }
 private fun label(s:String,size:Int):TextView=TextView(this).apply{text=s;textSize=size.toFloat();setTextColor(Color.WHITE);setPadding(8,12,8,12);root.addView(this)}
 private fun button(s:String,action:()->Unit){root.addView(Button(this).apply{text=s;textSize=18f;isAllCaps=false;minHeight=64.dp();setTextColor(Color.BLACK);backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(200,244,93));setOnClickListener{action()}},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=8.dp()})}
 private fun Int.dp()=(this*resources.displayMetrics.density).toInt()
 private fun say(s:String,force:Boolean=false){val now=SystemClock.elapsedRealtime();if(ready && (force || (s!=lastMessage && now-lastSpoken>2200))){tts?.speak(s,TextToSpeech.QUEUE_FLUSH,null,"aura");lastMessage=s;lastSpoken=now}}
 private fun report(s:String){lastStatus=s;if(::status.isInitialized)status.text=s;say(s)}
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
 override fun onStop(){foreground=false;stopSources();mode="Idle";lastStatus="Detection stopped while app is away";if(::status.isInitialized)status.text=lastStatus;super.onStop()}
 override fun onDestroy(){handler.removeCallbacksAndMessages(null);unregisterReceiver(receiver);stopSources();detector.close();executor.shutdown();tts?.shutdown();super.onDestroy()}
}
class HomeActivity:MainActivity()
