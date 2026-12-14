package com.neru.powlautotest

/** Source-screen evidence; it never authorizes a saved coordinate by itself. */
internal object RewardAdPolicy {
 val retryLabels=setOf("動画を見て再チャレンジ","ガチャに再チャレンジ")
 fun retryLabel(labels:Collection<String>):String?{
  val exact=labels.map{it.trim()}.toSet()
  return retryLabels.singleOrNull{it in exact}
 }
 fun playableFrame(ids:Collection<String>):Boolean{
  val parts=ids.map{it.substringAfterLast('/').lowercase()}.toSet()
  return "app-interstitial-slot" in parts && "mys-creative" in parts &&
   "mys-wrapper" in parts && "application-canvas" in parts &&
   ("playable-container" in parts || "playable-with-exit-no-banner" in parts)
 }
 fun ticketDeclineButton(description:String,left:Int,top:Int,right:Int,bottom:Int):Boolean{
  if(left !in 70..160 || right !in 940..1010)return false
  return when(description.trim()){
   "使わない" -> top in 1500..1650
   "使わない（動画を見る）" -> top in 1480..1650 && bottom-top in 90..180
   else -> false
  }
 }
 fun isSkipLabel(value:String)=value.trim().lowercase() in setOf("skip","スキップ",">>","≫")
 fun allowsLearnedAction(queueMapOnly:Boolean,title:String)=!queueMapOnly || !isSkipLabel(title)
 fun combinedCloseOrSkipId(value:String)=
  value.substringAfterLast('/').substringAfterLast(':').lowercase()=="close-or-skip-button"
 fun skipBounds(left:Int,top:Int,right:Int,bottom:Int,w:Int,h:Int):Boolean =
  w>0 && h>0 && left>=0 && top>=0 && right<=w && bottom<=h*20/100 &&
   right-left in 20..(w*30/100) && bottom-top in 20..(h*12/100) &&
   (right<=w*25/100 || left>=w*70/100)

 fun learnedSkipAllowed(kind:String,registered:Boolean,adProven:Boolean,
  blocked:Boolean,x:Int,y:Int,w:Int,h:Int):Boolean =
  registered && adProven && !blocked &&
   kind in setOf("LEARNED_VISUAL","LEARNED_ICON","LEARNED","LEARNED_TEXT") &&
   w>0 && h>0 && y in 0..h*20/100 &&
   (x in 0..w*25/100 || x in w*70/100 until w)

 class AdAfterResult {
  private var since=0L
  private var samples=0
  fun observe(phase:GachaSafety.Phase,provenFrame:Boolean,appControls:Boolean,
   elapsedMs:Long,now:Long):Boolean{
   if(phase!=GachaSafety.Phase.AWAIT_REWARD || !provenFrame || appControls){
    reset();return false
   }
   if(samples==0)since=now
   samples++
   return elapsedMs>=3000L && samples>=2 && now-since>=850L
  }
  fun reset(){since=0L;samples=0}
 }
}
