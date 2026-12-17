package com.auranav.app

import android.Manifest
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
 private var sensorReady=false
 private var lastScan=0L
 private var lastIdentify="Object identification not started."
 @Volatile private var readCaptureRequested=false
 private var lastReadText=""
 private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
 private val actions=mutableListOf<View>()
 private var selectedAction=0
 private var lastSpoken=0L
 private var lastMessage=""
 private var buffer=""
 private var foreground=false
 private val usbAction="com.auranav.app.USB_PERMISSION"
 private var detector:ObjectDetector?=null
 private var modelLoadFailed=false
 private fun getDetector():ObjectDetector?{
  if(detector!=null)return detector
  if(modelLoadFailed)return null
  return try{
   val opts=ObjectDetector.ObjectDetectorOptions.builder()
    .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite0.tflite").build())
    .setRunningMode(RunningMode.IMAGE)
    .setScoreThreshold(0.55f)
    .setMaxResults(4)
    .build()
   ObjectDetector.createFromOptions(this,opts).also{detector=it}
  }catch(e:Exception){modelLoadFailed=true;runOnUiThread{report("Object recognition model unavailable.")};null}
 }
 private val cameraPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ if(it && foreground && (mode=="Camera" || mode=="USB" || mode=="Text")) startCamera() else report("Camera unavailable") }
 private val speech=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){ result -> result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { command(it) } }
 private val receiver=object:BroadcastReceiver(){ override fun onReceive(c:Context,i:Intent){ if(i.action==usbAction && i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false) && foreground) connectUsb() else if(i.action==UsbManager.ACTION_USB_DEVICE_DETACHED){ closeUsb(); mode="Camera";report("Sensor unit disconnected. Phone-only object identification active.");if(tab=="Home"||tab=="Explore")render() } } }
 private val watchdog=object:Runnable{override fun run(){
 if(foreground){
  val manager=getSystemService(USB_SERVICE) as UsbManager
  if(port==null && UsbSerialProber.getDefaultProber().findAllDrivers(manager).isNotEmpty())connectUsb()
  if(sensorReady && SystemClock.elapsedRealtime()-lastPacket>2500){sensorReady=false;report("Sensor readings stopped. Distance unavailable.");if(tab=="Home"||tab=="Explore")render()}
 }
 handler.postDelayed(this,1500)
}}


 private var tab="Welcome"
 private var lastStatus="AURA is ready."
 private val white=Color.rgb(25,28,25)
 private val panel=Color.rgb(41,49,40)
 private val black=Color.rgb(245,247,239)
 private val accent=Color.rgb(230,245,108)
 private val darkText=Color.rgb(23,29,21)
 private val mid=Color.rgb(192,203,190)
 private lateinit var nav:LinearLayout
 private lateinit var scroller:ScrollView
 private var gestureX=0f
 private var gestureY=0f
 private var gestureDownTime=0L
 private var tapStreak=0
 private var firstTapAt=0L
 private var lastTapAt=0L
 private var swipeOnly=false
 private var gestureActivating=false
 private var lastSwipeDirection=""
 private var lastSwipeAt=0L
 private var gesturePending:Runnable?=null
 private var doubleTapPending:Runnable?=null
 private val deferredClickTasks=mutableListOf<Runnable>()
 private var focusedView:View?=null
 private val pages=listOf("Home","Explore","Navigate","Transport","Emergency")
 private fun gradient(c:Int,r:Int=18):android.graphics.drawable.GradientDrawable=android.graphics.drawable.GradientDrawable().apply{setColor(c);cornerRadius=r.dp().toFloat()}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  window.statusBarColor=white;window.navigationBarColor=white
  window.decorView.systemUiVisibility=0
  tts=TextToSpeech(this){ready=it==TextToSpeech.SUCCESS;if(ready)tts?.language=Locale.getDefault()}
  ContextCompat.registerReceiver(this,receiver,IntentFilter(usbAction).apply{addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)},ContextCompat.RECEIVER_NOT_EXPORTED)
  val outer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(white)}
  scroller=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
  root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(18.dp(),14.dp(),18.dp(),18.dp());setBackgroundColor(white)}
  scroller.addView(root)
  outer.addView(scroller,LinearLayout.LayoutParams(-1,0,1f))
  nav=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;setBackgroundColor(white);setPadding(6.dp(),8.dp(),6.dp(),8.dp())}
  outer.addView(nav,LinearLayout.LayoutParams(-1,-2))
  setContentView(outer)
  ViewCompat.setOnApplyWindowInsetsListener(outer){v,i->val b=i.getInsets(WindowInsetsCompat.Type.systemBars());v.setPadding(b.left,b.top,b.right,b.bottom);i}
  preview=PreviewView(this).apply{visibility=View.GONE}
  tab=if(getPreferences(MODE_PRIVATE).getBoolean("onboarded",false))"Home" else "Welcome"
  swipeOnly=getPreferences(MODE_PRIVATE).getBoolean("swipe_only",false)
  render();handler.post(watchdog)
 }

 private fun touchExploration()=(getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled
 private fun speakSelection(v:View){
  val label=v.contentDescription?.toString()?.removeSuffix(" tab")
    ?: (v as? TextView)?.text?.toString()
    ?: "Selected option"
  say(label,true)
 }
 private fun announceTab(){
  say(tab+" tab. "+if(swipeOnly)"Swipe navigation on." else "Touch navigation on.",true)
  if(swipeOnly)focusFirstAction()
 }
 private fun focusFirstAction(){
  if(actions.isEmpty())return
  selectedAction=0;focusedView=actions[0]
  focusedView?.isSelected=true
  focusedView?.requestFocus()
  focusedView?.let{ speakSelection(it) }
 }
 private fun selectByDirection(dir:String){
  if(actions.isEmpty()){say("No selectable controls.",true);return}
  val old=focusedView?.takeIf{actions.contains(it)}?:actions[0]
  if(focusedView==null){focusedView=old;selectedAction=actions.indexOf(old);speakSelection(old);return}
  val origin=IntArray(2);old.getLocationOnScreen(origin)
  val ox=origin[0]+old.width/2f;val oy=origin[1]+old.height/2f
  var best:View?=null;var bestCost=Float.MAX_VALUE
  for(candidate in actions){
   if(candidate===old || !candidate.isShown || candidate.width==0 || candidate.height==0)continue
   val pos=IntArray(2);candidate.getLocationOnScreen(pos)
   val dx=pos[0]+candidate.width/2f-ox
   val dy=pos[1]+candidate.height/2f-oy
   val primary=when(dir){"right"->dx;"left"->-dx;"down"->dy;else->-dy}
   if(primary<=10f)continue
   val cross=if(dir=="left"||dir=="right")kotlin.math.abs(dy) else kotlin.math.abs(dx)
   val cost=primary+cross*2.25f
   if(cost<bestCost){bestCost=cost;best=candidate}
  }
  if(best==null){say("No button "+dir+".",true);return}
  old.isSelected=false
  focusedView=best;selectedAction=actions.indexOf(best)
  best.isSelected=true;best.requestFocus()
  if(best.top<scroller.scrollY || best.bottom>scroller.scrollY+scroller.height){
   scroller.smoothScrollTo(0,(best.top-36.dp()).coerceAtLeast(0))
  }
  speakSelection(best)
 }
 private fun moveTab(dir:String){
  val i=pages.indexOf(tab)
  if(i<0){go("Home");return}
  val next=(i+if(dir=="right")1 else -1).coerceIn(0,pages.lastIndex)
  if(next==i){say("Last available tab.",true);return}
  go(pages[next])
 }
 private fun cancelGesturePending(){
  gesturePending?.let{handler.removeCallbacks(it)}
  gesturePending=null
 }
 private fun toggleSwipe(){
  cancelGesturePending()
  doubleTapPending?.let{handler.removeCallbacks(it)}
  doubleTapPending=null
  deferredClickTasks.forEach{handler.removeCallbacks(it)}
  deferredClickTasks.clear()
  tapStreak=0
  firstTapAt=0L
  lastTapAt=0L
  swipeOnly=!swipeOnly
  getPreferences(MODE_PRIVATE).edit().putBoolean("swipe_only",swipeOnly).apply()
  if(swipeOnly){
   say("Swipe-only mode on. Swipe in any direction to choose a button. Swipe twice left or right to change tabs. Double tap to activate the selected button. Tap five times to return to touch.",true)
   handler.postDelayed({if(swipeOnly)focusFirstAction()},2500)
  }else{
   focusedView?.isSelected=false
   focusedView=null
   say("Touch mode on. Buttons respond to taps.",true)
  }
 }
 private fun scheduleButtonAction(action:()->Unit){
  if(swipeOnly && !touchExploration() && !gestureActivating)return
  if(gestureActivating){action();return}
  if(touchExploration()){action();return}
  val task=object:Runnable{
   override fun run(){deferredClickTasks.remove(this);if(!swipeOnly)action()}
  }
  deferredClickTasks.add(task);handler.postDelayed(task,800)
 }
 private fun activateSelectedByDoubleTap(){
  val target=focusedView?.takeIf{actions.contains(it)}
  if(target==null){focusFirstAction();return}
  gestureActivating=true
  try{target.performClick()}finally{gestureActivating=false}
 }
 private fun gestureAction(dir:String){
  val now=SystemClock.elapsedRealtime()
  if(lastSwipeDirection==dir && now-lastSwipeAt<=620L){
   cancelGesturePending();lastSwipeDirection="";lastSwipeAt=0L
   when(dir){
    "left","right"->moveTab(dir)
    "up"->say("Double tap to activate the selected button.",true)
    "down"->say(lastStatus,true)
   }
  }else{
   cancelGesturePending()
   lastSwipeDirection=dir;lastSwipeAt=now
   val pending=Runnable{
    if(lastSwipeDirection==dir){
     lastSwipeDirection="";lastSwipeAt=0L
     selectByDirection(dir)
    }
   }
   gesturePending=pending;handler.postDelayed(pending,640L)
  }
 }
 override fun dispatchTouchEvent(ev:MotionEvent):Boolean{
  if(touchExploration())return super.dispatchTouchEvent(ev)
  when(ev.actionMasked){
   MotionEvent.ACTION_DOWN->{
    gestureX=ev.x;gestureY=ev.y;gestureDownTime=SystemClock.elapsedRealtime()
    if(swipeOnly)return true
   }
   MotionEvent.ACTION_MOVE->{if(swipeOnly)return true}
   MotionEvent.ACTION_CANCEL->{if(swipeOnly)return true}
   MotionEvent.ACTION_UP->{
    val dx=ev.x-gestureX;val dy=ev.y-gestureY
    val length=kotlin.math.max(kotlin.math.abs(dx),kotlin.math.abs(dy))
    val duration=SystemClock.elapsedRealtime()-gestureDownTime
    if(length<28.dp()&&duration<450){
     val now=SystemClock.elapsedRealtime()
     // Mode-specific thresholds: three taps enter, five taps exit.
     // Wait for a quiet period after the second tap, so a five-tap
     // exit sequence cannot accidentally activate a focused control.
     val gapLimit=if(swipeOnly)500L else 420L
     val spanLimit=if(swipeOnly)2500L else 1200L
     if(tapStreak==0 || now-lastTapAt>gapLimit || now-firstTapAt>spanLimit){
      tapStreak=1;firstTapAt=now
     }else tapStreak++
     lastTapAt=now
     if(swipeOnly){
      if(tapStreak>=3){
       doubleTapPending?.let{handler.removeCallbacks(it)}
       doubleTapPending=null
      }
      if(tapStreak==5){toggleSwipe();return true}
      if(tapStreak==2){
       doubleTapPending?.let{handler.removeCallbacks(it)}
       val task=Runnable{
        doubleTapPending=null
        if(swipeOnly && tapStreak==2){
         tapStreak=0
         activateSelectedByDoubleTap()
        }
       }
       doubleTapPending=task
       handler.postDelayed(task,560L)
      }
      return true
     }
     if(tapStreak==3){toggleSwipe();return true}
    }else{
     tapStreak=0
     if(length>70.dp() && duration<950){
      val dir=if(kotlin.math.abs(dx)>kotlin.math.abs(dy)*1.35f)
         if(dx>0)"right" else "left"
        else if(kotlin.math.abs(dy)>kotlin.math.abs(dx)*1.35f)
         if(dy>0)"down" else "up" else ""
      if(dir.isNotBlank()){
       if(swipeOnly){gestureAction(dir);return true}
       // In touch mode, scrolling and direct taps remain native.
       // Tab changes are permitted only by TWO swipes in swipe-only mode.
      }
     }
     if(swipeOnly)return true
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
  val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(8.dp(),16.dp(),8.dp(),16.dp());background=gradient(panel,15);elevation=0f;isFocusable=true;contentDescription=name;setOnClickListener{scheduleButtonAction(action)}}
  track(box)
  box.addView(TextView(this).apply{text=symbol;textSize=33f;gravity=Gravity.CENTER;setTextColor(accent)})
  box.addView(TextView(this).apply{text=name;textSize=17f;typeface=android.graphics.Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(black);setPadding(0,10.dp(),0,0)})
  return box
 }
 private fun go(t:String){
  cancelGesturePending();lastSwipeDirection="";focusedView=null
  tab=t;render();scroller.scrollTo(0,0)
  announceTab()
 }
 private fun track(v:View){v.isFocusable=true;v.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES;actions.add(v)}
 private fun focusStep(step:Int){if(actions.isEmpty())return;selectedAction=(selectedAction+step+actions.size)%actions.size;val v=actions[selectedAction];v.requestFocus();v.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);say(v.contentDescription?.toString() ?: (v as? TextView)?.text?.toString() ?: "Control",true)}
 private fun activateFocus(){(focusedView?:actions.getOrNull(selectedAction))?.performClick()}
 private fun buttonEvent(id:String,event:String){if(event=="chord"){when(id){"A+B"->go("Explore");"B+C"->go("Navigate");"C+D"->go("Transport");"D+E"->go("Emergency");"A+E"->say(lastStatus,true)};return};if(event=="long"){when(id){"A","D"->go("Home");"B","E"->say(lastStatus,true);"C"->if(mode=="Idle")select("Camera") else select("Idle")};return};when(id){"A"->focusStep(-1);"B"->focusStep(1);"C"->activateFocus();"D"->go("Home");"E"->listen()}}
 private fun toolbar(section:String){
  val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  root.addView(row)
  val back=TextView(this).apply{text="‹";textSize=36f;setTextColor(black);gravity=Gravity.CENTER;contentDescription="Back to home";setPadding(8.dp(),0,18.dp(),0);setOnClickListener{scheduleButtonAction{go("Home")}}}
  row.addView(back)
  row.addView(TextView(this).apply{text=section;textSize=22f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(black)},LinearLayout.LayoutParams(0,-2,1f))
  if(section=="Home"){row.addView(TextView(this).apply{text="⚙";textSize=26f;setTextColor(black);contentDescription="Settings";setPadding(14.dp(),4.dp(),8.dp(),4.dp());setOnClickListener{scheduleButtonAction{go("Settings")}}})}
 }
 private fun showAlert(){status=label(lastStatus,18).apply{setTextColor(black);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}}

 private fun render(){
  root.removeAllViews();nav.removeAllViews();actions.clear();selectedAction=0
  when(tab){
   "Welcome"->{
    root.addView(View(this),LinearLayout.LayoutParams(1,85.dp()))
    heading("AURA NAV",true)
    note("Accessible navigation and environmental awareness")
    button("Get started"){getPreferences(MODE_PRIVATE).edit().putBoolean("onboarded",true).apply();go("Home")}
    note("Large controls, spoken feedback and swipe navigation.")
   }
   "Home"->{
    val header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    root.addView(header)
    val brand=TextView(this).apply{text="AURA NAV";textSize=17f;typeface=android.graphics.Typeface.DEFAULT_BOLD;setTextColor(accent);letterSpacing=.03f}
    header.addView(brand,LinearLayout.LayoutParams(0,60.dp(),1f).apply{gravity=Gravity.CENTER_VERTICAL})
    val settings=TextView(this).apply{text="⚙";textSize=24f;gravity=Gravity.CENTER;setTextColor(mid);contentDescription="Settings";minHeight=56.dp();minWidth=56.dp();setOnClickListener{go("Settings")}}
    track(settings);header.addView(settings)
    note("Choose a function")
    heading("Home",true)
    val menu=listOf(Triple("Explore","◌","Explore"),Triple("Navigate","➤","Navigate"),Triple("Transport","▤","Transport"),Triple("Emergency","♧","Emergency"))
    for(r in 0..1){
      val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
      root.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=10.dp()})
      for(c in 0..1){
        val item=menu[r*2+c]
        row.addView(tile(item.first,item.second){go(item.third)},LinearLayout.LayoutParams(0,148.dp(),1f).apply{marginStart=4.dp();marginEnd=4.dp()})
      }
    }
    if(sensorReady)note("Sensor unit connected • Distance assistance available")
    button("♩  Speak to AURA"){listen()}
   }
   "Explore"->{
    toolbar("Explore")
    heading("Explore",true)
    val modes=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
    root.addView(modes,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=12.dp()})
    listOf("Identify Objects","Read Text").forEachIndexed { i, label ->
      val selected=if(i==0)mode!="Text" else mode=="Text"
      val modeButton=Button(this).apply{
        text=label;isAllCaps=false;textSize=16f;minHeight=60.dp()
        setTextColor(if(selected)darkText else black)
        backgroundTintList=android.content.res.ColorStateList.valueOf(if(selected)accent else panel)
        contentDescription=label+(if(selected)", selected" else "")
        setOnClickListener{scheduleButtonAction{if(i==0){go("Explore");select("Camera")} else {go("Explore");select("Text")}}}
      }
      track(modeButton)
      modes.addView(modeButton,LinearLayout.LayoutParams(0,60.dp(),1f).apply{marginStart=4.dp();marginEnd=4.dp()})
    }
    val viewBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=gradient(panel);setPadding(8.dp(),8.dp(),8.dp(),8.dp())}
    root.addView(viewBox,LinearLayout.LayoutParams(-1,205.dp()).apply{bottomMargin=12.dp()})
    (preview.parent as? android.view.ViewGroup)?.removeView(preview)
    viewBox.addView(preview,LinearLayout.LayoutParams(-1,-1))
    if(mode=="Text"){
      card("Read printed text","Point the camera at a sign, document or label."){
        showAlert()
        button("Read Aloud"){requestTextRead()}
        if(lastReadText.isNotBlank())button("Repeat reading"){say(lastReadText,true)}
        button("Stop camera"){select("Idle")}
      }
    } else {
      card("Identify objects",if(sensorReady)"External sensor active. Distances are separate from camera identification." else "Approximate object labels and direction only."){
        showAlert()
        button(if(mode=="Idle")"Start camera" else "Pause identification"){if(mode=="Idle")select("Camera") else select("Idle")}
        button("Repeat last cue"){say(lastStatus,true)}
      }
      if(sensorReady){
        card("External sensor","Live readings enable additional sensor controls."){
          button("Sensor readings"){select("USB")}
          button("Stop sensor mode"){select("Idle")}
        }
      }
    }
   }
   "Navigate"->{
    toolbar("Navigate");heading("Where to?",true)
    button("Enter destination"){destination()}
    button("My location in Maps"){currentLocation()}
    note("Directions open in Maps. AURA does not independently verify the route.")
   }
   "Transport"->{
    toolbar("Transport");heading("Travel assistance",true)
    button("Find bus or train route"){destination(true)}
    note("Sign and bus-number reading are not yet available. This prototype uses Maps for transit routes.")
   }
   "Emergency"->{
    toolbar("Emergency");heading("Get help",true)
    button("Call emergency services — 112"){launch(Intent(Intent.ACTION_DIAL,Uri.parse("tel:112")))}
    button("Share recent location"){shareLocation()}
    note("Location sharing is not continuous live tracking.")
   }
   else->{
    toolbar("Settings");heading("Accessibility")
    button("Test voice feedback"){say("AURA voice feedback ready.",true)}
    button("Test vibration"){buzz()}
    note("Hardware: A previous, B next, C select, D home, E voice. Requires connected firmware.")
    button(if(swipeOnly)"Turn off swipe-only mode" else "Turn on swipe-only mode"){toggleSwipe()}
    note("Triple tap to enter swipe-only mode; five taps to return to touch. In swipe mode, directional swipes select adjacent buttons; double left/right swipes change tabs; double tap activates the selected control; double down repeats the last message. TalkBack uses Android accessibility gestures.")
    button("Back to home"){go("Home")}
   }
  }
  if(tab!="Welcome" && tab!="Settings" && tab!="Home"){
    button("Ask AURA"){listen()}
  }
  if(tab!="Welcome")note("Experimental aid only. Not a replacement for a cane, guide dog or mobility training.")
  if(tab!="Welcome" && tab!="Settings"){
    val labels=listOf("Home","Explore","Navigate","Transport","Emergency")
    labels.forEach {page->
      val selected=tab==page
      val b=TextView(this).apply{
        text=page;gravity=Gravity.CENTER;textSize=12f;setTextColor(if(selected)accent else mid)
        typeface=if(selected)android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        minHeight=56.dp();minWidth=48.dp();contentDescription=page+" tab"
        setOnClickListener{scheduleButtonAction{go(page)}}
      }
      track(b);nav.addView(b,LinearLayout.LayoutParams(0,56.dp(),1f))
    }
  }
 }
 private fun currentLocation(){
  val i=Intent(Intent.ACTION_VIEW,Uri.parse("geo:0,0?q="))
  launch(i)
 }
 private fun label(s:String,size:Int):TextView=TextView(this).apply{text=s;textSize=size.toFloat();setTextColor(black);setPadding(8,12,8,12);root.addView(this)}
 private fun button(s:String,action:()->Unit){root.addView(Button(this).apply{text=s;textSize=18f;isAllCaps=false;minHeight=64.dp();setTextColor(darkText);backgroundTintList=android.content.res.ColorStateList.valueOf(accent);setOnClickListener{scheduleButtonAction(action)};contentDescription=s;minWidth=48.dp();track(this)},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=8.dp()})}
 private fun Int.dp()=(this*resources.displayMetrics.density).toInt()
 private fun say(s:String,force:Boolean=false){val now=SystemClock.elapsedRealtime();if(ready && (force || (s!=lastMessage && now-lastSpoken>2200))){tts?.speak(s,TextToSpeech.QUEUE_FLUSH,null,"aura");lastMessage=s;lastSpoken=now}}
 private fun report(s:String){lastStatus=s;if(::status.isInitialized && (tab=="Explore"||tab=="Home"))status.text=s;say(s)}
 private fun buzz(){val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;v.vibrate(VibrationEffect.createOneShot(180,VibrationEffect.DEFAULT_AMPLITUDE))}
 private fun select(m:String){
 if(m!="Text")readCaptureRequested=false
 if(m=="Idle"){stopSources();mode="Idle";report("Identification paused.");return}
 mode=if(m=="Hybrid")if(sensorReady)"USB" else "Camera" else m
 if(mode=="USB" && port==null)connectUsb()
 if(mode=="Camera"||mode=="USB"||mode=="Text"){
  report(if(mode=="Text")"Text reader ready. Press Read Aloud to scan." else if(sensorReady)"Camera object categories with external sensor readings." else "Camera identifies approximate categories. No measured distance.")
  if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)startCamera() else cameraPermission.launch(Manifest.permission.CAMERA)
 } else if(mode=="Simulation"){handler.post(simulation)}
}
 private val simulation=object:Runnable{var step=0;override fun run(){if(mode!="Simulation"||!foreground)return;val readings=listOf("SIMULATION: object left, 1.2 metres","SIMULATION: object centre, 0.6 metres","SIMULATION: object right, 2 metres");report(readings[step++%readings.size]);buzz();handler.postDelayed(this,4000)}}
 private fun startCamera(){preview.visibility=View.VISIBLE;val f=ProcessCameraProvider.getInstance(this);f.addListener({if((mode!="Camera"&&mode!="USB"&&mode!="Text")||!foreground)return@addListener;try{cameraProvider=f.get();val p=Preview.Builder().build();p.setSurfaceProvider(preview.surfaceProvider);val a=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();a.setAnalyzer(executor){frame->analyze(frame)};cameraProvider?.unbindAll();cameraProvider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,a)}catch(e:Exception){report("Camera unavailable")}},ContextCompat.getMainExecutor(this))}
 @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)



 private fun requestTextRead(){
  if(mode!="Text"){select("Text")}
  readCaptureRequested=true
  report("Scanning text. Hold the camera steady.")
 }
 private fun scanText(frame:ImageProxy){
  if(!readCaptureRequested){frame.close();return}
  readCaptureRequested=false
  val img=frame.image
  if(img==null){frame.close();runOnUiThread{report("Camera frame unavailable. Try again.")};return}
  try{
   val input=InputImage.fromMediaImage(img,frame.imageInfo.rotationDegrees)
   textRecognizer.process(input)
    .addOnSuccessListener{result->
      val found=result.text.trim()
      runOnUiThread{
        if(mode=="Text"&&foreground){
          if(found.isBlank())report("No readable text found. Adjust the camera and try again.")
          else{
            lastReadText=found.take(1500)
            report("Text captured.")
            say(lastReadText,true)
            if(tab=="Explore")render()
          }
        }
      }
    }
    .addOnFailureListener{runOnUiThread{if(mode=="Text")report("Text recognition failed. Try again.")}}
    .addOnCompleteListener{frame.close()}
  }catch(e:Exception){frame.close();runOnUiThread{report("Unable to read text. Try again.")}}
 }
 private fun analyze(frame:ImageProxy){
  if(mode=="Text"){scanText(frame);return}
  try{
   if(!foreground || (mode!="Camera" && mode!="USB"))return
   val now=SystemClock.elapsedRealtime()
   if(now-lastScan<1800)return
   lastScan=now
   val current=getDetector()?:return
   val raw=frame.toBitmap()
   val degrees=frame.imageInfo.rotationDegrees
   val bitmap=if(degrees!=0){
    val matrix=Matrix().apply{postRotate(degrees.toFloat())}
    android.graphics.Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true)
   }else raw
   val detections=current.detect(BitmapImageBuilder(bitmap).build()).detections()
   val candidates=detections.mapNotNull{d->
    val cat=d.categories().maxByOrNull{it.score()}?:return@mapNotNull null
    if(cat.score()<0.55f)return@mapNotNull null
    val box=d.boundingBox()
    val x=box.centerX()/bitmap.width.coerceAtLeast(1).toFloat()
    val dir=if(x<0.33f)"to your left" else if(x>0.67f)"to your right" else "ahead"
    Triple(cat.categoryName(),dir,cat.score())
   }
   val message=if(candidates.isEmpty())
     "No recognized object in view. This does not mean the path is clear."
    else candidates.sortedByDescending{it.third}.take(2)
      .joinToString(". "){ "Possible "+it.first+" "+it.second }+"."
   lastIdentify=message
   runOnUiThread{if(foreground && (mode=="Camera"||mode=="USB"))report(message)}
  }catch(e:Exception){
   runOnUiThread{if(foreground)report("Object recognition temporarily unavailable.")}
  }finally{frame.close()}
 }
 private fun connectUsb(){
  if(port!=null)return
  val manager=getSystemService(USB_SERVICE) as UsbManager
  val driver=UsbSerialProber.getDefaultProber().findAllDrivers(manager).firstOrNull()?:return
  if(!manager.hasPermission(driver.device)){
   manager.requestPermission(driver.device,PendingIntent.getBroadcast(this,0,Intent(usbAction).setPackage(packageName),PendingIntent.FLAG_IMMUTABLE))
   return
  }
  try{
   val connection=manager.openDevice(driver.device)?:return
   port=driver.ports.first();port!!.open(connection)
   port!!.setParameters(115200,8,UsbSerialPort.STOPBITS_1,UsbSerialPort.PARITY_NONE)
   io=SerialInputOutputManager(port!!,object:SerialInputOutputManager.Listener{
    override fun onNewData(data:ByteArray){handler.post{if(foreground)consume(String(data,Charsets.UTF_8))}}
    override fun onRunError(e:Exception){handler.post{closeUsb();report("Sensor connection lost. Phone-only mode active.");if(tab=="Home"||tab=="Explore")render()}}
   }).also{it.start()}
  }catch(e:Exception){closeUsb()}
 }
 private fun consume(chunk:String){
  buffer+=chunk
  if(buffer.length>8192){buffer="";return}
  while(buffer.contains('\n')){
   val line=buffer.substringBefore('\n');buffer=buffer.substringAfter('\n')
   try{
    val j=JSONObject(line)
    if(j.optString("type")=="button"){buttonEvent(j.optString("id"),j.optString("event"));continue}
    if(!j.has("left")||!j.has("center")||!j.has("right"))continue
    val values=listOf("left","center","right").map{j.getDouble(it)}
    if(values.any{!it.isFinite()||it<=0||it>4000})continue
    lastPacket=SystemClock.elapsedRealtime()
    if(!sensorReady){sensorReady=true;report("External sensor connected. Measured distance available.");if(tab=="Home"||tab=="Explore")render()}
    val min=values.minOrNull()!!
    val dir=listOf("left","centre","right")[values.indexOf(min)]
    if(mode=="USB"||mode=="Camera"){
     if(min<1500)report("External sensor: obstacle $dir, "+String.format(Locale.US,"%.1f",min/1000)+" metres. Camera classification is separate.")
    }
    if(min<1000 && SystemClock.elapsedRealtime()-lastBuzz>1500){buzz();lastBuzz=SystemClock.elapsedRealtime()}
   }catch(_:Exception){}
  }
 }
 private var lastBuzz=0L
 private fun closeUsb(){try{io?.stop();port?.close()}catch(_:Exception){};io=null;port=null;sensorReady=false;buffer=""}
 private fun stopSources(){handler.removeCallbacks(simulation);cameraProvider?.unbindAll();if(::preview.isInitialized)preview.visibility=View.GONE}
 private fun launch(i:Intent){try{startActivity(i)}catch(_:Exception){report("No compatible application installed")}}
 private fun listen(){try{speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PROMPT,"Say camera, USB, simulation, stop, repeat, or navigate to a place"))}catch(_:Exception){report("Speech recognition unavailable")}}
 private fun command(s:String){val c=s.lowercase(Locale.ROOT);when{c.startsWith("navigate to ")->navigate(s.substring(12));c=="camera"->select("Camera");c=="usb"->select("USB");c=="simulation"->select("Simulation");c=="stop"->select("Idle");c=="repeat"->say(lastStatus,true);c=="hybrid"->select("Hybrid");else->report("Command not recognised")}}
 private fun destination(transit:Boolean=false){val input=EditText(this).apply{hint="Destination";setSingleLine()};android.app.AlertDialog.Builder(this).setTitle("Destination").setView(input).setPositiveButton("Open maps"){_,_->navigate(input.text.toString(),transit)}.setNegativeButton("Cancel",null).show()}
 private fun navigate(s:String,transit:Boolean=false){if(s.isBlank())return;val url="https://www.google.com/maps/dir/?api=1&destination="+Uri.encode(s)+"&travelmode="+(if(transit)"transit" else "walking");launch(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}
 private fun shareLocation(){if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),5);report("Grant location permission, then try again");return};val lm=getSystemService(LOCATION_SERVICE) as android.location.LocationManager;val loc=try{lm.getProviders(true).mapNotNull{lm.getLastKnownLocation(it)}.maxByOrNull{it.elapsedRealtimeNanos}}catch(_:Exception){null};if(loc==null||SystemClock.elapsedRealtimeNanos()-loc.elapsedRealtimeNanos>120_000_000_000L){report("No recent location available. Open maps and try again.");return};launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"My last known location: https://maps.google.com/?q=${loc.latitude},${loc.longitude}"),"Share location"))}
 private fun homeRole(){if(Build.VERSION.SDK_INT>=29){val r=getSystemService(RoleManager::class.java);if(r.isRoleAvailable(RoleManager.ROLE_HOME)&&!r.isRoleHeld(RoleManager.ROLE_HOME)){launch(r.createRequestRoleIntent(RoleManager.ROLE_HOME));return}};launch(Intent(Settings.ACTION_HOME_SETTINGS))}
 override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean=super.onKeyDown(keyCode,event)
 override fun onStart(){super.onStart();foreground=true}
 override fun onStop(){foreground=false;stopSources();closeUsb();mode="Idle";lastStatus="Detection stopped while app is away";super.onStop()}
 override fun onDestroy(){doubleTapPending?.let{handler.removeCallbacks(it)};cancelGesturePending();deferredClickTasks.forEach{handler.removeCallbacks(it)};handler.removeCallbacksAndMessages(null);unregisterReceiver(receiver);stopSources();closeUsb();detector?.close();textRecognizer.close();executor.shutdown();tts?.shutdown();super.onDestroy()}
}
class HomeActivity:MainActivity()
