package com.neru.powlautotest

/** Outlined or filled triangle + vertical stop bar. Only near a verified control. */
internal object SkipGlyphPresence {
 fun visible(p:IntArray,w:Int,h:Int,cx:Int,cy:Int):Boolean{
  if(w<300 || h<450 || p.size!=w*h || cx !in 0 until w || cy !in 0 until h)return false
  fun gray(x:Int,y:Int):Int{
   val c=p[y*w+x]
   return ((c ushr 16 and 255)*30+(c ushr 8 and 255)*59+(c and 255)*11)/100
  }
  for(y in maxOf(20,cy-22)..minOf(h-21,cy+22))
   for(x in maxOf(6,cx-34)..minOf(w-40,cx+22))
    for(r in 5..9)for(gap in 3..6)for(inverse in listOf(false,true)){
     val tip=x+2*r-1;val bar=tip+gap
     val bg=gray(x-4,y)
     val outer=gray(bar+4,y)
     if(kotlin.math.abs(bg-outer)>30)continue
     // A circular rim can mimic an inverted triangle/bar around its edge.
     // The four OUTSIDE corners must share the local background too.
     if(kotlin.math.abs(gray(x-4,y-r-3)-bg)>35 ||
       kotlin.math.abs(gray(x-4,y+r+3)-bg)>35 ||
       kotlin.math.abs(gray(bar+4,y-r-3)-bg)>35 ||
       kotlin.math.abs(gray(bar+4,y+r+3)-bg)>35)continue
     fun ink(xx:Int,yy:Int):Boolean{
      var strongest=0
      for(dy in -1..1)for(dx in -1..1){
       val v=gray(xx+dx,yy+dy)
       val contrast=if(inverse)v-bg else bg-v
       strongest=maxOf(strongest,contrast)
      }
      return strongest>=70
     }
     if(!ink(bar,y-r+1) || !ink(bar,y) || !ink(bar,y+r-1))continue
     val hollow=kotlin.math.abs(gray(x+r/2,y)-bg)<=35
     // A filled triangle must have ink across its interior AND a sloping
     // silhouette. This rejects solid rectangles, play-only marks and rims.
     val filled=ink(x+r/2,y) && ink(x+r,y) &&
      ink(x+2,y-r/2) && ink(x+2,y+r/2) &&
      kotlin.math.abs(gray(x+r,y-r-2)-bg)<=35 &&
      kotlin.math.abs(gray(x+r,y+r+2)-bg)<=35 &&
      kotlin.math.abs(gray(tip,y-r/2-2)-bg)<=35 &&
      kotlin.math.abs(gray(tip,y+r/2+2)-bg)<=35
     if(!hollow && !filled)continue
     // Check immediately outside the diagonal edges, not just beyond the
     // whole bounding box: a filled rectangle otherwise fits a smaller r.
     if(kotlin.math.abs(gray(x+r,y-r/2-3)-bg)>35 ||
       kotlin.math.abs(gray(x+r,y+r/2+3)-bg)>35)continue
     if(kotlin.math.abs(gray(bar+3,y)-bg)>35)continue
     val triangle=listOf(
      x to y-r+1,x to y,x to y+r-1,
      x+r to y-r/2,x+r to y+r/2,tip to y)
     if(triangle.all{(xx,yy)->ink(xx,yy)})return true
    }
  return filledVisible(p,w,h,cx,cy) || joinedVisible(p,w,h,cx,cy)
 }
 /** Some large filled Skip icons join the triangle tip to the stop bar. */
 internal fun joinedVisible(p:IntArray,w:Int,h:Int,cx:Int,cy:Int):Boolean{
  fun gray(x:Int,y:Int):Int{
   val c=p[y*w+x]
   return ((c ushr 16 and 255)*30+(c ushr 8 and 255)*59+(c and 255)*11)/100
  }
  for(y in maxOf(23,cy-12)..minOf(h-24,cy+12))
   for(x in maxOf(6,cx-27)..minOf(w-44,cx+8))
    for(r in 13..19)for(bright in listOf(true,false)){
     fun ink(xx:Int,yy:Int)=if(bright)gray(xx,yy)>=200 else gray(xx,yy)<=55
     fun blank(xx:Int,yy:Int)=if(bright)gray(xx,yy)<=155 else gray(xx,yy)>=100
     val stem=x+2*r-2
     val end=r-3
     if(!ink(x+2,y-end) || !ink(x+2,y+end) || !ink(x+r,y) ||
      !ink(stem-2,y) || !ink(stem,y-end) || !ink(stem,y+end))continue
     if(!blank(x-3,y) || !blank(stem+5,y) ||
      !blank(x+r,y-end) || !blank(x+r,y+end) ||
      !blank(stem-4,y-end) || !blank(stem-4,y+end))continue
     return true
    }
  return false
 }
 /** A translucent control can have a nonuniform background. Require the
  * filled silhouette and detached bar, rather than equal corner luminance. */
 private fun filledVisible(p:IntArray,w:Int,h:Int,cx:Int,cy:Int):Boolean{
  fun gray(x:Int,y:Int):Int{
   val c=p[y*w+x]
   return ((c ushr 16 and 255)*30+(c ushr 8 and 255)*59+(c and 255)*11)/100
  }
  for(y in maxOf(20,cy-22)..minOf(h-21,cy+22))
   for(x in maxOf(6,cx-34)..minOf(w-40,cx+22))
    for(r in 5..9)for(gap in 3..6)for(bright in listOf(true,false)){
     fun foreground(xx:Int,yy:Int):Boolean = if(bright)gray(xx,yy)>=200 else gray(xx,yy)<=55
     fun background(xx:Int,yy:Int):Boolean = if(bright)gray(xx,yy)<=155 else gray(xx,yy)>=100
     val tip=x+2*r-1;val bar=tip+gap
     val inside=listOf(x+2 to y,x+2 to y-r/2,x+2 to y+r/2,
      x+r to y,tip-2 to y,x+1 to y-r+2,x+1 to y+r-2,
      bar to y,bar to y-r+2,bar to y+r-2)
     if(!inside.all{(xx,yy)->foreground(xx,yy)})continue
     val outside=listOf(x-3 to y,x+r to y-r/2-3,x+r to y+r/2+3,
      tip to y-r/2-2,tip to y+r/2+2,bar-2 to y-r+1,
      bar-2 to y+r-1,bar+4 to y)
     if(outside.all{(xx,yy)->background(xx,yy)})return true
    }
  return false
 }
 fun dismissVisible(p:IntArray,w:Int,h:Int,x:Int,y:Int,allowSkip:Boolean):Boolean =
  LearnedXPresence.visible(p,w,h,x,y) || (allowSkip &&
   (OverlayIconDetector.skipVisibleAt(p,w,h,x,y) || visible(p,w,h,x,y)))
}
