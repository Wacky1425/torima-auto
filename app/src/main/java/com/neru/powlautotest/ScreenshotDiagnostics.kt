package com.neru.powlautotest

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.Display
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Private, bounded visual diagnostics of Torima only. No cloud upload,
 * no MediaProjection, no storage permission and no image-driven auto tapping.
 */
internal class ScreenshotDiagnostics(private val service:PowlAccessibilityService){
 companion object{
  private const val TARGET="jp.co.incrementp.milemobile"
  private const val FOLDER="visual_diagnostics"
  private const val MAX_IMAGES=24
  const val MAX_SAVED_IMAGES=24
  private fun folder(ctx:Context)=File(ctx.cacheDir,FOLDER).also{it.mkdirs()}
  private fun index(ctx:Context)=File(folder(ctx),"index.json")
  private fun entries(ctx:Context):JSONArray=try{
   JSONArray(index(ctx).takeIf{it.exists()}?.readText(Charsets.UTF_8)?:"[]")
  }catch(_:Exception){JSONArray()}
  fun count(ctx:Context):Int=entries(ctx).length()
  /** Insert all retained images into a single diagnostic report ZIP. */
  fun appendToDiagnosticZip(ctx:Context,zip:ZipOutputStream):Int{
   val records=entries(ctx)
   val dir=folder(ctx)
   zip.putNextEntry(ZipEntry("screenshots/index.json"))
   zip.write(records.toString(2).toByteArray(Charsets.UTF_8))
   zip.closeEntry()
   var included=0
   for(i in 0 until records.length()){
    val name=records.optJSONObject(i)?.optString("file").orEmpty()
    if(!Regex("""screen_[0-9]+[.]jpg""").matches(name))continue
    val source=File(dir,name)
    if(!source.isFile)continue
    zip.putNextEntry(ZipEntry("screenshots/$name"))
    source.inputStream().use{it.copyTo(zip)}
    zip.closeEntry()
    included++
   }
   return included
  }

  fun exportInfo(ctx:Context):String=JSONObject().apply{
   put("note","Images remain private until manually shared; detections are visual hypotheses")
   put("images",entries(ctx))
  }.toString(2)
  /** Called only by the user-facing share control. */
  fun createShareZip(ctx:Context):File?{
   val records=entries(ctx)
   if(records.length()==0)return null
   val dir=folder(ctx)
   val result=File(dir,"torima-visual-diagnostics.zip")
   ZipOutputStream(FileOutputStream(result)).use{zip->
    zip.putNextEntry(ZipEntry("index.json"))
    zip.write(records.toString(2).toByteArray(Charsets.UTF_8))
    zip.closeEntry()
    for(i in 0 until records.length()){
     val info=records.optJSONObject(i)?:continue
     val name=info.optString("file")
     if(!Regex("""screen_[0-9]+[.]jpg""").matches(name))continue
     val source=File(dir,name)
     if(!source.isFile)continue
     zip.putNextEntry(ZipEntry(name))
     source.inputStream().use{it.copyTo(zip)}
     zip.closeEntry()
    }
   }
   return result
  }
  fun clear(ctx:Context){
   val dir=folder(ctx)
   dir.listFiles()?.filter{it.name.startsWith("screen_") ||
    it.name=="torima-visual-diagnostics.zip" || it.name=="index.json"}?.forEach{it.delete()}
  }
 }
 private val io=Executors.newSingleThreadExecutor()
 private val captureSchedule=DiagnosticCaptureSchedule()
 private val captureHandler=android.os.Handler(android.os.Looper.getMainLooper())
 private var busy=false
 private var lastRequest=0L
 private var lastProbeRequest=0L
 private var badgeProbeBusy=false
 private var badgeProbeAt=0L
 private fun recordCaptureTimeout(source:String){
  DiagnosticJournal.record(service,"screenshots","capture_timeout",
   JSONObject().put("source",source))
 }

 /**
  * Probe the two tiny header red dots from the FULL DISPLAY, not a cropped
  * application window (whose origin may omit the system status bar).
  * Only runs on a verified Torima foreground. Pixels live in RAM.
  */
 fun probeRewardBadges(done:(RewardBadgeDetector.Result?)->Unit){
  val root=service.rootInActiveWindow
  if(root?.packageName?.toString()!=TARGET || Build.VERSION.SDK_INT<30){
   done(null);return
  }
  val now=SystemClock.elapsedRealtime()
  if(cleanReserved() || !captureSchedule.allowProbe() || badgeProbeBusy || busy || now-badgeProbeAt<1_100L){
   done(null);return
  }
  badgeProbeBusy=true
  badgeProbeAt=now
  val completion=CaptureSlotPolicy.Completion()
  fun deliver(result:RewardBadgeDetector.Result?){
   if(!completion.claim())return
   badgeProbeBusy=false
   done(result)
  }
  captureHandler.postDelayed({
   if(!completion.finished){
    recordCaptureTimeout("badge_probe")
    deliver(null)
   }
  },CaptureSlotPolicy.PROBE_TIMEOUT_MS)
  fun finish(image:Bitmap?){
   if(completion.finished){image?.recycle();return}
   if(image==null){
    deliver(null)
    return
   }
   io.execute{
    val result=try{
     val w=540
     val h=(image.height.toLong()*w/image.width).toInt()
     val scaled=Bitmap.createScaledBitmap(image,w,h,true)
     try{
      val pixels=IntArray(w*h)
      scaled.getPixels(pixels,0,w,0,0,w,h)
      RewardBadgeDetector.detect(pixels,w,h)
     }finally{if(scaled!==image)scaled.recycle()}
    }catch(_:Exception){null}
    finally{image.recycle()}
    service.mainExecutor.execute{
     deliver(result)
    }
   }
  }
  try{
   lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   service.takeScreenshot(Display.DEFAULT_DISPLAY,service.mainExecutor,
    object:AccessibilityService.TakeScreenshotCallback{
     override fun onSuccess(result:AccessibilityService.ScreenshotResult){
      finish(toSoftwareBitmap(result))
     }
     override fun onFailure(errorCode:Int){finish(null)}
    })
  }catch(_:Exception){finish(null)}
 }


 /** Scan overlay marks in RAM. No screenshots are persisted by this path. */
 fun probeOverlay(allowLocalX:Boolean,done:(List<OverlayIconDetector.Marker>?,VisualLearnedActions.Match?)->Unit){
  val root=service.rootInActiveWindow
  if(root?.packageName?.toString()!=TARGET || Build.VERSION.SDK_INT<30){done(null,null);return}
  val now=SystemClock.elapsedRealtime()
  if(cleanReserved() || !captureSchedule.allowProbe() || busy || now-lastProbeRequest<1_300L ||
   (lastRequest>0 && now-lastRequest<1_300L)){done(null,null);return}
  busy=true;lastProbeRequest=now
  val windowId=root.windowId
  val completion=CaptureSlotPolicy.Completion()
  fun deliver(markers:List<OverlayIconDetector.Marker>?,learned:VisualLearnedActions.Match?){
   if(!completion.claim())return
   busy=false
   done(markers,learned)
  }
  captureHandler.postDelayed({
   if(!completion.finished){
    recordCaptureTimeout("overlay_probe")
    deliver(null,null)
   }
  },CaptureSlotPolicy.PROBE_TIMEOUT_MS)
  fun finish(image:Bitmap?){
   if(completion.finished){image?.recycle();return}
   if(image==null){deliver(null,null);return}
   io.execute{
    val analysis=try{
     val width=540
     val height=(image.height.toLong()*width/image.width).toInt()
     val small=Bitmap.createScaledBitmap(image,width,height,true)
     val pixels=IntArray(width*height)
     small.getPixels(pixels,0,width,0,0,width,height)
     if(small!==image)small.recycle()
     val markers=overlayMarkers(pixels,width,height,image)
     val learned=service.matchVisualLearning(pixels,width,height,allowLocalX)?.let{
      it.copy(x=it.x*image.width/width,y=it.y*image.height/height)
     }
     Pair(markers,learned)
    }catch(_:Exception){null}
    finally{image.recycle()}
    service.mainExecutor.execute{
     deliver(analysis?.first,analysis?.second)
    }
   }
  }
  fun display(){
   if(completion.finished)return
   try{lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   service.takeScreenshot(Display.DEFAULT_DISPLAY,service.mainExecutor,
    object:AccessibilityService.TakeScreenshotCallback{
     override fun onSuccess(result:AccessibilityService.ScreenshotResult){
      finish(toSoftwareBitmap(result))
     }
     override fun onFailure(errorCode:Int){finish(null)}
    })}catch(_:Exception){finish(null)}
  }
  // Teaching source uses full-display screenshots. Keep the same coordinate
  // system when matching a taught visual rule, including system-bar offsets.
  if(VisualLearnedActions.count(service)>0)display()
  else if(Build.VERSION.SDK_INT>=34 && windowId>=0){
   try{lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   service.takeScreenshotOfWindow(windowId,service.mainExecutor,
    object:AccessibilityService.TakeScreenshotCallback{
     override fun onSuccess(result:AccessibilityService.ScreenshotResult){
      finish(toSoftwareBitmap(result))
     }
     override fun onFailure(errorCode:Int){
      if(service.rootInActiveWindow?.packageName?.toString()==TARGET)display()
      else finish(null)
     }
    })}catch(_:Exception){display()}
  }else display()
 }


 private data class CleanRequest(val at:Long,val done:(Bitmap?,String)->Unit,val windowOnly:Boolean=false)
 private val cleanQueue=java.util.ArrayDeque<CleanRequest>()
 private var cleanActive=false
 private var lastPlatformCaptureAt=0L
 private fun cleanReserved()=cleanActive || cleanQueue.isNotEmpty()
 /** Reserve the next free screenshot slot, rather than failing with busy. */
 internal fun captureWithoutControlBar(done:(Bitmap?,String)->Unit){
  if(cleanQueue.size>=3){done(null,"撮影予約が多いため今回の要求を終了");return}
  cleanQueue.add(CleanRequest(SystemClock.elapsedRealtime(),done));drainCleanQueue()
 }
 /** Window screenshots exclude our overlay without hiding its Stop button. */
 internal fun captureManualWindow(done:(Bitmap?,String)->Unit){
  if(Build.VERSION.SDK_INT<34){done(null,"操作を妨げないウィンドウ撮影はAndroid 14以上で対応。操作通知は記録します");return}
  if(cleanQueue.size>=3){done(null,"撮影予約が多いため今回の要求を終了");return}
  cleanQueue.add(CleanRequest(SystemClock.elapsedRealtime(),done,true));drainCleanQueue()
 }
 private fun drainCleanQueue(){
  if(cleanActive || cleanQueue.isEmpty())return
  val request=cleanQueue.first
  val now=SystemClock.elapsedRealtime()
  if(CaptureSlotPolicy.expired(request.at,now)){
   cleanQueue.removeFirst();request.done(null,"撮影予約が8秒で開始できず終了")
   drainCleanQueue();return
  }
  if(busy || badgeProbeBusy){captureHandler.postDelayed({drainCleanQueue()},150L);return}
  cleanActive=true;cleanQueue.removeFirst()
  val restore:()->Unit=if(request.windowOnly)({}) else service.hideControlBarForScreenshot()
  var finished=false
  fun finish(bitmap:Bitmap?,note:String){
   if(finished){bitmap?.recycle();return}
   finished=true;restore();cleanActive=false
   DiagnosticJournal.record(service,"screenshots","control_bar_excluded",JSONObject()
    .put("success",bitmap!=null).put("result",note))
   try{request.done(bitmap,note)}finally{drainCleanQueue()}
  }
  captureHandler.postDelayed({if(!finished)finish(null,"操作バーなし撮影が3秒で完了せず終了")},3000L)
  fun attempt(){
   if(finished)return
   if(!CaptureSlotPolicy.ready(busy || badgeProbeBusy,SystemClock.elapsedRealtime(),lastPlatformCaptureAt)){
    captureHandler.postDelayed({attempt()},150L);return
   }
   captureRawFrame(request.windowOnly){bitmap,note->finish(bitmap,note)}
  }
  captureHandler.postDelayed({attempt()},200L)
 }

 /** Read only the stock-control descriptor; callbacks use full-display coordinates. */
 fun probeMapStock(role:AppNavigationRules.Role,done:(MapStockIconDetector.Result?)->Unit){
  val now=SystemClock.elapsedRealtime()
  if(cleanReserved() || !captureSchedule.allowProbe() || now-lastProbeRequest<1300L){done(null);return}
  lastProbeRequest=now
  captureWithoutControlBar{bitmap,_->
   if(bitmap==null){done(null);return@captureWithoutControlBar}
   val originalWidth=bitmap.width
   io.execute{
    val result=try{
     val w=540;val h=(bitmap.height.toLong()*w/bitmap.width).toInt()
     val scaled=Bitmap.createScaledBitmap(bitmap,w,h,true)
     try{
      val pixels=IntArray(w*h);scaled.getPixels(pixels,0,w,0,0,w,h)
      val nodes=MainScreenReader.read(service.rootInActiveWindow)
      val onMap=nodes.screen==MainScreenPolicy.Screen.MAP ||
       (nodes.allowVisual && nodes.screen==MainScreenPolicy.Screen.UNKNOWN && (MapStockIconDetector.onMap(pixels,w,h) ||
        (nodes.navigationPresent && AppNavigationRules.recognize(service,MainScreenPolicy.Screen.MAP,pixels,w,h))))
      val sourceConfirmed=when(role){
       AppNavigationRules.Role.BOTTOM->MapStockPolicy.bottomOffer(AppNavigationRules.visibleLabels(service.rootInActiveWindow))
       AppNavigationRules.Role.MAP->nodes.screen==MainScreenPolicy.Screen.HOME
       else->onMap
      }
      val stock=if(sourceConfirmed)AppNavigationRules.match(service,role,pixels,w,h)?:
       (if(role==AppNavigationRules.Role.STOCK)MapStockIconDetector.detect(pixels,w,h) else null) else null
      MapStockIconDetector.Result(onMap,stock?.let{
       MapStockIconDetector.Point(it.x*originalWidth/w,it.y*originalWidth/w)
      },sourceConfirmed)
     }finally{if(scaled!==bitmap)scaled.recycle()}
    }catch(_:Exception){null}finally{bitmap.recycle()}
    service.mainExecutor.execute{done(result)}
   }
  }
 }

 /** Detect only a currently visible HOME tank reward button, in display coordinates. */
 fun probeHomeReward(done:(HomeRewardDetector.Box?)->Unit){
  val now=SystemClock.elapsedRealtime()
  if(cleanReserved() || !captureSchedule.allowProbe() || now-lastProbeRequest<1300L){done(null);return}
  lastProbeRequest=now
  captureWithoutControlBar{bitmap,_->
   if(bitmap==null){done(null);return@captureWithoutControlBar}
   val source=MainScreenReader.read(service.rootInActiveWindow).screen==MainScreenPolicy.Screen.HOME
   val result=try{
    if(!source)null else {
     val w=540;val h=(bitmap.height.toLong()*w/bitmap.width).toInt()
     val small=Bitmap.createScaledBitmap(bitmap,w,h,true)
     try{
      val pixels=IntArray(w*h);small.getPixels(pixels,0,w,0,0,w,h)
      HomeRewardDetector.detect(pixels,w,h)?.let{
       HomeRewardDetector.Box(it.left*bitmap.width/w,it.top*bitmap.height/h,
        it.right*bitmap.width/w,it.bottom*bitmap.height/h)
      }
     }finally{if(small!==bitmap)small.recycle()}
    }
   }catch(_:Exception){null}finally{bitmap.recycle()}
   done(result)
  }
 }

 private fun nativeJoinedSkip(bitmap:Bitmap,x:Int,y:Int):Boolean{
  // Preserve the original triangle/bar edges when a half-size probe loses them.
  val halfWidth=48
  val halfHeight=32
  if(x-halfWidth<0 || x+halfWidth>bitmap.width ||
   y-halfHeight<0 || y+halfHeight>bitmap.height)return false
  val w=halfWidth*2
  val h=halfHeight*2
  val pixels=IntArray(w*h)
  bitmap.getPixels(pixels,0,w,x-halfWidth,y-halfHeight,w,h)
  return SkipGlyphPresence.joinedVisible(pixels,w,h,halfWidth,halfHeight)
 }

 /** A local before-input glyph check. It never clicks, saves, or trusts scene identity. */
 private fun overlayMarkers(pixels:IntArray,width:Int,height:Int,image:Bitmap):List<OverlayIconDetector.Marker>{
  val components=OverlayIconDetector.detect(pixels,width,height)
  val pixelXs=PixelAdCloseDetector.detectCornerXs(pixels,width,height)
   .map{(hit,region)->OverlayIconDetector.Marker("X",hit.x,hit.y,hit.score,region)}
  return (components+pixelXs).groupBy{it.kind+":"+it.region}.values
   .mapNotNull{group->group.maxByOrNull{it.score}}
   .map{it.copy(x=it.x*image.width/width,y=it.y*image.height/height)}
 }

 fun probeLearnedX(x:Int,y:Int,allowLocalX:Boolean,allowSkip:Boolean,
  done:(Boolean?,VisualLearnedActions.Match?,List<OverlayIconDetector.Marker>?)->Unit){
  val now=SystemClock.elapsedRealtime()
  if(cleanReserved() || !captureSchedule.allowProbe() || now-lastProbeRequest<1_300L){done(null,null,null);return}
  lastProbeRequest=now
  captureWithoutControlBar{bitmap,_->
   if(bitmap==null){done(null,null,null);return@captureWithoutControlBar}
   val result=try{
    val w=540;val h=(bitmap.height.toLong()*w/bitmap.width).toInt()
    val small=Bitmap.createScaledBitmap(bitmap,w,h,true)
    try{
     val pixels=IntArray(w*h);small.getPixels(pixels,0,w,0,0,w,h)
     val visible=SkipGlyphPresence.dismissVisible(pixels,w,h,x*w/bitmap.width,y*h/bitmap.height,allowSkip)
     val joinedSkip=allowSkip && !visible && nativeJoinedSkip(bitmap,x,y)
     Triple(visible || joinedSkip,
      service.matchVisualLearning(pixels,w,h,allowLocalX)?.let{it.copy(x=it.x*bitmap.width/w,y=it.y*bitmap.height/h)},
      overlayMarkers(pixels,w,h,bitmap))
    }finally{if(small!==bitmap)small.recycle()}
   }catch(_:Exception){null}finally{bitmap.recycle()}
   done(result?.first,result?.second,result?.third)
  }
 }

 /**
  * Teaching uses the live source frame *before* its touch is injected.
  * This is independent of ordinary diagnostic screenshot rate limits.
  * The caller must hide its teaching overlay and collector panel first.
  */
 fun captureForVisualTeaching(done:(Bitmap?,String)->Unit)=captureWithoutControlBar(done)
 private fun captureRawFrame(windowOnly:Boolean=false,done:(Bitmap?,String)->Unit){
  val root=if(windowOnly)service.manualRecordingRoot() else service.rootInActiveWindow
  if(root?.packageName?.toString()!=TARGET){
   done(null,"学習元がトリマではないため画像を取得できません");return
  }
  if(Build.VERSION.SDK_INT<30){
   done(null,"端末のAndroidが画像取得APIに非対応");return
  }
  if(busy){
   done(null,"ほかの画像解析中。数秒後にもう一度学習してください");return
  }
  busy=true
  val completion=CaptureSlotPolicy.Completion()
  fun finish(image:Bitmap?,note:String){
   if(!completion.claim()){image?.recycle();return}
   busy=false
   done(image,note)
  }
  captureHandler.postDelayed({
   if(!completion.finished){
    recordCaptureTimeout("clean_frame")
    finish(null,"Androidの撮影応答がなく終了。もう一度登録できます")
   }
  },CaptureSlotPolicy.RAW_TIMEOUT_MS)
  try{
   lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   val callback=object:AccessibilityService.TakeScreenshotCallback{
     override fun onSuccess(screenshot:AccessibilityService.ScreenshotResult){
      if(completion.finished){screenshot.hardwareBuffer.close();return}
      val image=toSoftwareBitmap(screenshot)
      finish(image,if(image==null)"画像バッファ取得失敗" else "タップ前の画面画像を取得")
     }
     override fun onFailure(errorCode:Int){
      finish(null,"画面取得が拒否されました(code=$errorCode)")
     }
    }
   if(windowOnly && Build.VERSION.SDK_INT>=34)
    service.takeScreenshotOfWindow(root.windowId,service.mainExecutor,callback)
   else service.takeScreenshot(Display.DEFAULT_DISPLAY,service.mainExecutor,callback)
  }catch(e:Exception){
   finish(null,"画像取得例外：${e.javaClass.simpleName}")
  }
 }

 fun capture(stage:String,nodeCount:Int,manual:Boolean,done:(String)->Unit){
  if(!captureSchedule.request(SystemClock.elapsedRealtime())){
   done("診断撮影を予約済み。現在の画像処理が終わるまで待機")
   return
  }
  DiagnosticJournal.record(service,"screenshots","requested",JSONObject().put("screenStage",stage))
  fun attempt(){
   val now=SystemClock.elapsedRealtime()
   if(captureSchedule.timedOut(now)){
    captureSchedule.finish()
    DiagnosticJournal.record(service,"screenshots","queue_timeout",JSONObject().put("busy",busy).put("screenStage",stage))
    done("診断撮影を15秒待っても開始できませんでした。撮影診断に記録しました")
    return
   }
   if(cleanReserved() || !captureSchedule.canCapture(busy,now,maxOf(lastRequest,lastProbeRequest,badgeProbeAt,lastPlatformCaptureAt))){
    captureHandler.postDelayed({attempt()},250L)
    return
   }
   // Keep the reservation until completion so live probes cannot take the next slot.
   captureNow(stage,nodeCount,manual){message->
    captureSchedule.finish()
    DiagnosticJournal.record(service,"screenshots","completed",JSONObject().put("screenStage",stage).put("result",message))
    done(message)
   }
  }
  attempt()
 }
 private fun captureNow(stage:String,nodeCount:Int,manual:Boolean,done:(String)->Unit){
  val root=service.rootInActiveWindow
  if(root?.packageName?.toString()!=TARGET){
   done("トリマが前面にないため、画像は取得していません")
   return
  }
  if(Build.VERSION.SDK_INT<30){
   done("この端末は画像取得API（Android 11以上）に非対応")
   return
  }
  val now=SystemClock.elapsedRealtime()
  if(busy || (lastRequest>0 && now-lastRequest<2_000L)){
   done("画像取得中／連続撮影の間隔が短いため待機")
   return
  }
  busy=true
  lastRequest=now
  val windowId=root.windowId
  val restoreBar=service.hideControlBarForScreenshot()
  var delivered=false
  fun deliver(message:String){
   if(delivered)return
   delivered=true;busy=false;restoreBar()
   DiagnosticJournal.record(service,"screenshots","diagnostic_control_bar_excluded",JSONObject().put("result",message))
   done(message)
  }
  captureHandler.postDelayed({
   if(!delivered)deliver("診断撮影が15秒以内に完了せず終了。遅延した結果は次の撮影を上書きしません")
  },15_000L)
  fun onResult(error:String?=null,image:Bitmap?=null){
   if(delivered){image?.recycle();return}
   if(image==null){
    deliver(error?:"画像を取得できませんでした")
    return
   }
   io.execute{
    val result=try{store(image,stage,nodeCount,manual)}
     catch(e:Exception){"画像の解析・保存に失敗：${e.javaClass.simpleName}"}
    finally{image.recycle()}
    service.mainExecutor.execute{
     deliver(result)
    }
   }
  }
  fun requestDisplay(){
   try{
    lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   service.takeScreenshot(Display.DEFAULT_DISPLAY,service.mainExecutor,
     object:AccessibilityService.TakeScreenshotCallback{
      override fun onSuccess(screenshot:AccessibilityService.ScreenshotResult){
       onResult(image=toSoftwareBitmap(screenshot))
      }
      override fun onFailure(errorCode:Int){
       onResult(error="画面取得に失敗（code=$errorCode）。保護された画面の可能性あり")
      }
     })
   }catch(e:Exception){onResult(error="画面取得を開始できません：${e.javaClass.simpleName}")}
  }
  fun requestClean(){
  // On Android 14+ capture the app window, not the accessibility overlay.
  if(Build.VERSION.SDK_INT>=34 && windowId>=0){
   try{
    lastPlatformCaptureAt=SystemClock.elapsedRealtime()
   service.takeScreenshotOfWindow(windowId,service.mainExecutor,
     object:AccessibilityService.TakeScreenshotCallback{
      override fun onSuccess(screenshot:AccessibilityService.ScreenshotResult){
       onResult(image=toSoftwareBitmap(screenshot))
      }
      override fun onFailure(errorCode:Int){
       if(service.rootInActiveWindow?.packageName?.toString()==TARGET)requestDisplay()
       else onResult(error="トリマ以外の画面に移動したため撮影を中止")
      }
     })
   }catch(_:Exception){requestDisplay()}
  }else requestDisplay()
  }
  captureHandler.postDelayed({if(!delivered)requestClean()},200L)
 }

 private fun toSoftwareBitmap(screenshot:AccessibilityService.ScreenshotResult):Bitmap?{
  val buffer=screenshot.hardwareBuffer
  return try{
   Bitmap.wrapHardwareBuffer(buffer,screenshot.colorSpace)
    ?.copy(Bitmap.Config.ARGB_8888,false)
  }catch(_:Exception){null}
  finally{buffer.close()}
 }
 private fun store(image:Bitmap,stage:String,nodeCount:Int,manual:Boolean):String{
  // Sample one downscaled frame once. Analyze fixed corner/lower zones
  // without repeatedly calling Bitmap.getPixel on the full-resolution image.
  val scanWidth=360
  val scanHeight=(image.height.toLong()*scanWidth/image.width).toInt()
  val sampled=Bitmap.createScaledBitmap(image,scanWidth,scanHeight,true)
  val pixels=IntArray(scanWidth*scanHeight)
  sampled.getPixels(pixels,0,scanWidth,0,0,scanWidth,scanHeight)
  if(sampled!==image)sampled.recycle()
  val results=VisualCloseDetector.detect(pixels,scanWidth,scanHeight)
  // Store the same 540px pixel-X result that feeds automatic screen actions.
  val xWidth=540
  val xHeight=(image.height.toLong()*xWidth/image.width).toInt()
  val xImage=Bitmap.createScaledBitmap(image,xWidth,xHeight,true)
  val xPixels=IntArray(xWidth*xHeight)
  xImage.getPixels(xPixels,0,xWidth,0,0,xWidth,xHeight)
  if(xImage!==image)xImage.recycle()
  val pixelX=PixelAdCloseDetector.detectWhiteX(xPixels,xWidth,xHeight)
  val dir=folder(service)
  val now=System.currentTimeMillis()
  val filename="screen_${now}.jpg"
  val file=File(dir,filename)
  val output=if(image.width>1080)
   Bitmap.createScaledBitmap(image,1080,(image.height.toLong()*1080/image.width).toInt(),true)
  else image
  try{
   FileOutputStream(file).use{stream->
    if(!output.compress(Bitmap.CompressFormat.JPEG,86,stream))
     throw IllegalStateException("JPEG compress failed")
   }
  }finally{if(output!==image)output.recycle()}
  val old=entries(service)
  val newIndex=JSONArray()
  for(i in 0 until old.length())newIndex.put(old.get(i))
  newIndex.put(JSONObject().apply{
   put("file",filename);put("at",now)
   put("stage",stage.take(65));put("manual",manual)
   put("nodes",nodeCount);put("width",image.width);put("height",image.height)
   put("xCandidatesAreNotConfirmedButtons",true)
   put("livePixelX",if(pixelX!=null)JSONObject().apply{
    put("x",pixelX.x*image.width/xWidth)
    put("y",pixelX.y*image.height/xHeight)
    put("score",pixelX.score)
    put("requiresMultipleLiveFrames",true)
   } else JSONObject.NULL)
   put("candidates",JSONArray().also{arr->
    for(c in results)arr.put(JSONObject().apply{
     put("x",c.x*image.width/scanWidth)
     put("y",c.y*image.height/scanHeight)
     put("radius",c.radius*image.width/scanWidth)
     put("shapeScore",c.score)
     put("region",c.region)
    })
   })
  })
  while(newIndex.length()>MAX_IMAGES){
   val removed=newIndex.optJSONObject(0)?.optString("file")
   if(removed!=null && Regex("""screen_[0-9]+[.]jpg""").matches(removed))
    File(dir,removed).delete()
   newIndex.remove(0)
  }
  index(service).writeText(newIndex.toString(),Charsets.UTF_8)
  return "画像保存：$filename（nodes=$nodeCount／従来候補${results.size}件／画像から右上×=${pixelX!=null}）。複数フレームと現在の画面の照合後に自動操作にも使います。"
 }
}
