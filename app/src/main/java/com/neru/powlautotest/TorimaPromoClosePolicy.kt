package com.neru.powlautotest

/** Only used in a Torima Braze HTML message. The close tile must be drawn now. */
internal object TorimaPromoClosePolicy {
 data class Point(val x:Int,val y:Int)

 fun find(pixels:IntArray,w:Int,h:Int):Point?{
  if(w<300 || h<450 || pixels.size!=w*h)return null
  fun pixel(x:Int,y:Int)=pixels[y*w+x]
  fun amber(c:Int,bright:Boolean):Boolean{
   val r=c ushr 16 and 255
   val g=c ushr 8 and 255
   val b=c and 255
   return r in (if(bright)220..255 else 95..155) &&
    g in (if(bright)65..125 else 25..70) && b<35
  }
  // Coordinates refer to the 540px screenshot used by the QA image pipeline.
  val x=w*895/1000
  for(y in h*24/100..h*33/100){
   if(!amber(pixel(x-17,y),false) || !amber(pixel(x+17,y),false) ||
    !amber(pixel(x,y-17),false) || !amber(pixel(x,y+17),false) ||
    !amber(pixel(x-39,y),true) || !amber(pixel(x,y+37),true))continue
   if(LearnedXPresence.visible(pixels,w,h,x,y,0))return Point(x,y)
  }
  return null
 }
}
