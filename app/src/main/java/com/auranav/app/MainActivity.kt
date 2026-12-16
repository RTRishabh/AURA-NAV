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


 private var tab="Welcome"
 private var lastStatus="AURA is ready."
 private val white=Color.rgb(248,248,248)
 private val panel=Color.rgb(235,235,235)
 private val black=Color.rgb(34,34,34)
 private val mid=Color.rgb(105,105,105)
 private lateinit var nav:LinearLayout
 private lateinit var scroller:ScrollView
 private var gestureX=0f
 private var gestureY=0f
 private val pages=listOf("Home","Explore","Navigate","Transport","Emergency")
 private fun gradient(c:Int,r:Int=18):android.graphics.drawable.GradientDrawable=android.graphics.drawable.GradientDrawable().apply{setColor(c);cornerRadius=r.dp().toFloat()}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  window.statusBarColor=white;window.navigationBarColor=black
  window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
  tts=TextToSpeech(this){ready=it==TextToSpeech.SUCCESS;if(ready)tts?.language=Locale.getDefault()}
  ContextCompat.registerReceiver(this,receiver,IntentFilter(usbAction).apply{addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)},ContextCompat.RECEIVER_NOT_EXPORTED)
  val outer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(white)}
  scroller=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(18.dp(),14.dp(),18.dp(),18.dp());setBackgroundColor(white)}
  scroller.addView(root)
  outer.addView(scroller,LinearLayout.LayoutParams(-1,0,1f))
  nav=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setBackgroundColor(black);setPadding(6.dp(),8.dp(),6.dp(),8.dp())}
  outer.addView(nav,LinearLayout.LayoutParams(-1,-2))
  setContentView(outer)
  ViewCompat.setOnApplyWindowInsetsListener(outer){v,i->val b=i.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);i}
  preview=PreviewView(this).apply{visibility=View.GONE}
  tab=if(getPreferences(MODE_PRIVATE).getBoolean("onboarded",false))"Home" else "Welcome"
  render();handler.post(watchdog)
 }
 override fun dispatchTouchEvent(ev:android.view.MotionEvent):Boolean{
  when(ev.actionMasked){
   android.view.MotionEvent.ACTION_DOWN->{gestureX=ev.x;gestureY=ev.y}
   android.view.MotionEvent.ACTION_UP->{
    val dx=ev.x-gestureX;val dy=ev.y-gestureY
    if(kotlin.math.abs(dx)>85.dp() && kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.6f){
     val i=pages.indexOf(tab)
     if(i>=0){val next=(i+if(dx<0)1 else -1).coerceIn(0,pages.lastIndex);if(next!=i){go(pages[next]);return true}}
    }
   }
  }
  return super.dispatchTouchEvent(ev)
 }
 private fun heading(s:String,large:Boolean=false){
  TextView(this).apply{text=s;textSize=if(large)31f else 22f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(black);setPadding(8.dp(),10.dp(),8.dp(),12.dp());root.addView(this)}
 }
 private fun note(s:String){
  TextView(this).apply{text=s;textSize=15f;setTextColor(mid);setPadding(8.dp(),6.dp(),8.dp(),11.dp());root.addView(this)}
 }
 private fun card(name:String="",detail:String="",inside:()->Unit){
  val old=root
  val c=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(12.dp(),12.dp(),12.dp(),12.dp());background=gradient(panel)}
  old.addView(c,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=12.dp()})
  root=c
  if(name.isNotEmpty())heading(name)
  if(detail.isNotEmpty())note(detail)
  inside();root=old
 }
 private fun tile(name:String, symbol:String,action:()->Unit):LinearLayout{
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(8.dp(),16.dp(),8.dp(),16.dp());background=gradient(Color.WHITE,15);elevation=2.dp().toFloat();isFocusable=true;contentDescription=name;setOnClickListener{action()}}
  box.addView(TextView(this).apply{text=symbol;textSize=33f;gravity=Gravity.CENTER;setTextColor(black)})
  box.addView(TextView(this).apply{text=name;textSize=17f;typeface=android.graphics.Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(black);setPadding(0,10.dp(),0,0)})
  return box
 }
 private fun go(t:String){tab=t;render();scroller.scrollTo(0,0)}
 private fun toolbar(section:String){
  val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  root.addView(row)
  val back=TextView(this).apply{text="‹";textSize=36f;setTextColor(black);gravity=Gravity.CENTER;contentDescription="Back to home";setPadding(8.dp(),0,18.dp(),0);setOnClickListener{go("Home")}}
  row.addView(back)
  row.addView(TextView(this).apply{text=section;textSize=22f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(black)},LinearLayout.LayoutParams(0,-2,1f))
  if(section=="Home"){row.addView(TextView(this).apply{text="⚙";textSize=26f;setTextColor(black);contentDescription="Settings";setPadding(14.dp(),4.dp(),8.dp(),4.dp());setOnClickListener{go("Settings")}})}
 }
 private fun showAlert(){status=label(lastStatus,18).apply{setTextColor(black);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}}
 private fun render(){
  root.removeAllViews();nav.removeAllViews()
  when(tab){
   "Welcome"->{
    root.addView(android.view.View(this),LinearLayout.LayoutParams(1,80.dp()))
    val logo=TextView(this).apply{text="AN";textSize=42f;gravity=Gravity.CENTER;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(Color.WHITE);background=gradient(black,16)}
    val l=LinearLayout.LayoutParams(100.dp(),100.dp()).apply{gravity=Gravity.CENTER_HORIZONTAL;bottomMargin=25.dp()}
    root.addView(logo,l)
    val name=TextView(this).apply{text="AURA NAV";textSize=34f;gravity=Gravity.CENTER;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(black)}
    root.addView(name)
    val desc=TextView(this).apply{text="Assistive Navigation\nfor Everyday Mobility";textSize=18f;gravity=Gravity.CENTER;setTextColor(mid);setPadding(20.dp(),16.dp(),20.dp(),48.dp())}
    root.addView(desc)
    button("Get Started  →"){getPreferences(MODE_PRIVATE).edit().putBoolean("onboarded",true).apply();go("Home")}
    note("◖))  Voice guided  •  Swipe to move between sections")
   }
   "Home"->{
    toolbar("Home")
    heading("AURA NAV",true)
    note("Choose where you want to go.")
    val grid=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    root.addView(grid)
    val data=listOf(Triple("Explore","▣","Explore"),Triple("Navigate","⌖","Navigate"),Triple("Transport","▤","Transport"),Triple("Emergency","⚠","Emergency"))
    for(i in 0..1){
     val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
     grid.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=12.dp()})
     for(j in 0..1){
      val d=data[i*2+j]
      row.addView(tile(d.first,d.second){go(d.third)},LinearLayout.LayoutParams(0,154.dp(),1f).apply{marginStart=5.dp();marginEnd=5.dp()})
     }
    }
    root.addView(android.view.View(this),LinearLayout.LayoutParams(1,16.dp()))
    button("🎙  Ask AURA"){listen()}
    note("Swipe left to Explore  →")
   }
   "Explore"->{
    toolbar("Explore")
    val frame=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(8.dp(),8.dp(),8.dp(),8.dp());background=gradient(Color.rgb(152,152,152),18)}
    root.addView(frame,LinearLayout.LayoutParams(-1,285.dp()).apply{bottomMargin=12.dp()})
    val corners=TextView(this).apply{text="⌜                                 ⌝";textSize=25f;setTextColor(Color.WHITE);gravity=Gravity.CENTER}
    frame.addView(corners)
    (preview.parent as? android.view.ViewGroup)?.removeView(preview)
    frame.addView(preview,LinearLayout.LayoutParams(-1,0,1f))
    val bottom=TextView(this).apply{text="⌞                                 ⌟";textSize=25f;setTextColor(Color.WHITE);gravity=Gravity.CENTER}
    frame.addView(bottom)
    card("Object awareness","Camera cues do not measure distance."){showAlert()}
    val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER}
    root.addView(actions)
    val options=listOf("▣ Camera","Ⅱ Pause","⌁ Sensor")
    options.forEachIndexed{idx,s->
     val b=Button(this).apply{text=s;textSize=14f;isAllCaps=false;setTextColor(Color.WHITE);backgroundTintList=android.content.res.ColorStateList.valueOf(black);setOnClickListener{when(idx){0->select("Camera");1->select("Idle");else->select("USB")}}}
     actions.addView(b,LinearLayout.LayoutParams(0,58.dp(),1f).apply{marginStart=3.dp();marginEnd=3.dp()})
    }
    card("Additional modes"){
     button("Automatic hybrid detection"){select("Hybrid")}
     button("Simulation · fictional obstacle cues"){select("Simulation")}
    }
   }
   "Navigate"->{
    toolbar("Navigate")
    card {
     button("⌖  Your location"){currentLocation()}
     button("⚑  Enter destination"){destination()}
    }
    button("Start Navigation  ▶"){destination()}
    card("Spoken direction · map app"){
     showAlert()
     note("Walking directions open in your installed mapping application.")
    }
   }
   "Transport"->{
    toolbar("Transport")
    root.addView(android.view.View(this),LinearLayout.LayoutParams(1,12.dp()))
    button("▤  Find a Bus"){destination(true)}
    button("▣  Read Signage"){go("Explore");select("Camera");report("Camera object mode is not a validated text or bus-number reader.")}
    button("⌁  Plan Route"){destination(true)}
    card("Spoken transit support"){
     showAlert()
     note("Transit lookup opens Maps. Live bus arrivals and sign reading are not yet implemented.")
    }
   }
   "Emergency"->{
    toolbar("Emergency")
    val siren=TextView(this).apply{text="♟";textSize=82f;gravity=Gravity.CENTER;setTextColor(black);setPadding(0,24.dp(),0,24.dp());background=gradient(panel)}
    root.addView(siren,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=16.dp()})
    button("☎  Call for Help · 112"){launch(Intent(Intent.ACTION_DIAL,Uri.parse("tel:112")))}
    button("⌖  Share Live Location"){shareLocation()}
    button("♧  Emergency Contacts"){launch(Intent(Intent.ACTION_DIAL))}
    note("Location sharing uses the most recent available position; it is not continuous live tracking.")
    showAlert()
   }
   else->{
    toolbar("Settings")
    heading("Accessibility settings")
    card("Voice and vibration"){
     button("Test spoken guidance"){say("AURA NAV voice assistance is ready.",true)}
     button("Test vibration"){buzz()}
     button("Voice command"){listen()}
    }
    card("Physical controls","Volume up repeats your last alert. Volume down starts speech recognition."){
     button("Android settings"){launch(Intent(Settings.ACTION_SETTINGS))}
     button("Configure home launcher"){homeRole()}
    }
    showAlert()
   }
  }
  if(tab!="Welcome" && tab!="Home" && tab!="Settings"){
   root.addView(android.view.View(this),LinearLayout.LayoutParams(1,10.dp()))
   button("🎙  Ask AURA"){listen()}
   button("◖))  Repeat guidance"){say(lastStatus,true)}
  }
  if(tab!="Welcome"){note("Prototype only. Not a substitute for a cane, guide dog or mobility training.")}
  if(tab!="Welcome" && tab!="Settings"){
   val labels=listOf("Home","Explore","Navigate","Transport","Emergency")
   val marks=listOf("⌂","▣","⌖","▤","✚")
   labels.forEachIndexed{i,page->
    val selected=tab==page
    val item=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;isFocusable=true;contentDescription=page;setPadding(0,6.dp(),0,6.dp());setOnClickListener{go(page)}}
    item.addView(TextView(this).apply{text=marks[i];textSize=21f;gravity=Gravity.CENTER;setTextColor(if(selected)Color.WHITE else Color.LTGRAY)})
    item.addView(TextView(this).apply{text=page;textSize=10f;gravity=Gravity.CENTER;setTextColor(if(selected)Color.WHITE else Color.LTGRAY)})
    nav.addView(item,LinearLayout.LayoutParams(0,-2,1f))
   }
  }
 }
 private fun currentLocation(){
  val i=Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="))
  launch(i)
 }
 private fun label(s:String,size:Int):TextView=TextView(this).apply{text=s;textSize=size.toFloat();setTextColor(black);setPadding(8,12,8,12);root.addView(this)}
 private fun button(s:String,action:()->Unit){root.addView(Button(this).apply{text=s;textSize=18f;isAllCaps=false;minHeight=64.dp();setTextColor(Color.WHITE);backgroundTintList=android.content.res.ColorStateList.valueOf(black);setOnClickListener{action()}},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=8.dp()})}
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
 private fun command(s:String){val c=s.lowercase(Locale.ROOT);when{c.startsWith("navigate to ")->navigate(s.substring(12));c=="camera"->select("Camera");c=="usb"->select("USB");c=="simulation"->select("Simulation");c=="stop"->select("Idle");c=="repeat"->say(lastStatus,true);c=="hybrid"->select("Hybrid");else->report("Command not recognised")}}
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
