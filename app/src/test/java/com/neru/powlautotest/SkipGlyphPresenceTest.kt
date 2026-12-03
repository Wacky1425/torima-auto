package com.neru.powlautotest
import org.junit.Assert.*
import org.junit.Test

class SkipGlyphPresenceTest {
 @Test fun largeJoinedTriangleAndBarRequireBothSilhouettes(){
  val width=1080
  val height=480
  val background=0xff000000.toInt()
  val foreground=0xffffffff.toInt()
  fun frame(triangle:Boolean,bar:Boolean,rectangle:Boolean=false):IntArray{
   val pixels=IntArray(width*height){background}
   for(y in 175..208){
    val right=if(rectangle)984 else 984-kotlin.math.abs(y-192)*28/17
    if(triangle)for(x in 956..right)pixels[y*width+x]=foreground
    if(bar)for(x in 983..985)pixels[y*width+x]=foreground
   }
   return pixels
  }
  val joined=frame(true,true)
  assertTrue(SkipGlyphPresence.visible(frame(true,true),width,height,972,192))
  val nativeCrop=IntArray(96*64){index->
   val x=924+index%96
   val y=160+index/96
   joined[y*width+x]
  }
  assertTrue(SkipGlyphPresence.joinedVisible(nativeCrop,96,64,48,32))
  assertFalse(SkipGlyphPresence.visible(frame(true,true),width,height,1032,192))
  assertFalse(SkipGlyphPresence.visible(frame(true,false),width,height,972,192))
  assertFalse(SkipGlyphPresence.visible(frame(false,true),width,height,972,192))
  assertFalse(SkipGlyphPresence.visible(frame(true,true,rectangle=true),width,height,972,192))
 }
 private val w=540;private val h=1206
 private fun frame(dark:Boolean)=IntArray(w*h){if(dark)0xff111111.toInt() else -1}
 private fun draw(p:IntArray,dark:Boolean,square:Boolean=false,bar:Boolean=true){
  val ink=if(dark)-1 else 0xff333333.toInt()
  fun dot(x:Int,y:Int){for(d in 0..1)p[y*w+x+d]=ink}
  for(y in 83..97){dot(496,y);if(bar)dot(513,y)}
  if(square){
   for(x in 496..509){dot(x,83);dot(x,97)}
   for(y in 83..97)dot(509,y)
  }else{
   for(x in 496..509){dot(x,83+(x-496)/2);dot(x,97-(x-496)/2)}
  }
 }
 @Test fun filledTriangleInWideCaptionControlUsesTrailingGlyph(){
  val box=DismissProbePolicy.Box(388,126,516,174)
  val tap=DismissProbePolicy.Point(470,150)
  val probe=DismissProbePolicy.point(tap,box,skip=true)
  assertEquals(DismissProbePolicy.Point(492,150),probe)
  assertEquals(DismissProbePolicy.Point(452,150),DismissProbePolicy.point(tap,box))
  for(dark in listOf(false,true)){
   val p=frame(dark)
   val ink=if(dark)-1 else 0xff333333.toInt()
   for(y in 143..157){
    val end=496-(kotlin.math.abs(y-150)*2)
    for(x in 482..end)p[y*w+x]=ink
    for(x in 501..502)p[y*w+x]=ink
   }
   assertTrue(SkipGlyphPresence.visible(p,w,h,probe.x,probe.y))
   assertFalse(SkipGlyphPresence.visible(p,w,h,452,150))
   for(y in 143..157)for(x in 501..502)p[y*w+x]=if(dark)0xff111111.toInt() else -1
   assertFalse(SkipGlyphPresence.visible(p,w,h,probe.x,probe.y))
  }
 }
 @Test fun translucentSkipDoesNotRequireFlatBackground(){
  for(bright in listOf(true,false)){
   fun scene(shape:String):IntArray{
    val p=IntArray(w*h){i->
     val v=if(bright)55+(i%w)*3%100 else 110+(i%w)*3%100
     (0xff000000L or (v.toLong()*0x010101)).toInt()
    }
    val ink=if(bright)-1 else 0xff111111.toInt()
    for(y in 143..157){
     val end=if(shape=="rectangle")496 else 496-kotlin.math.abs(y-150)*2
     if(shape!="bar_only")for(x in 482..end)p[y*w+x]=ink
     if(shape!="play_only")for(x in 501..502)p[y*w+x]=ink
    }
    return p
   }
   assertTrue(SkipGlyphPresence.visible(scene("skip"),w,h,492,150))
   for(shape in listOf("rectangle","play_only","bar_only"))
    assertFalse("$shape bright=$bright",SkipGlyphPresence.visible(scene(shape),w,h,492,150))
  }
 }
 @Test fun filledRectangleBesideStopBarIsNotATriangle(){
  for(dark in listOf(false,true)){
   val p=frame(dark);val ink=if(dark)-1 else 0xff333333.toInt()
   for(y in 83..97){
    for(x in 496..509)p[y*w+x]=ink
    for(x in 513..514)p[y*w+x]=ink
   }
   assertFalse(SkipGlyphPresence.visible(p,w,h,504,90))
  }
 }
 @Test fun recognizesOutlinedTriangleBarInEitherPolarity(){
  for(dark in listOf(false,true)){
   val p=frame(dark);draw(p,dark)
   assertTrue(SkipGlyphPresence.visible(p,w,h,504,90))
   assertFalse(SkipGlyphPresence.dismissVisible(p,w,h,504,90,false))
   assertTrue(SkipGlyphPresence.dismissVisible(p,w,h,504,90,true))
  }
 }
 @Test fun verifiesGlyphAtCurrentButtonCenterWhilePreservingEdgeTap(){
  val p=frame(false);draw(p,false)
  val control=DismissProbePolicy.Box(486,72,522,108)
  val tap=DismissProbePolicy.Point(504,74)
  assertTrue(SkipGlyphPresence.visible(p,w,h,tap.x,tap.y))
  val probe=DismissProbePolicy.point(tap,control)
  assertEquals(DismissProbePolicy.Point(504,90),probe)
  assertTrue(SkipGlyphPresence.visible(p,w,h,probe.x,probe.y))
  assertEquals(DismissProbePolicy.Point(504,74),tap)
  assertEquals(tap,DismissProbePolicy.point(tap,null))
 }
 @Test fun controlCenterCanBeOffsetFromTheActualSkipIcon(){
  val p=frame(false);draw(p,false)
  for((x,y) in listOf(492 to 96,496 to 97,504 to 74,486 to 90,522 to 90))
   assertTrue("probe=$x,$y",SkipGlyphPresence.visible(p,w,h,x,y))
  assertFalse(SkipGlyphPresence.visible(p,w,h,504,145))
 }
 @Test fun rejectsAnEmptyCircularRimAtEveryNearbyProbePosition(){
  val p=frame(false)
  for(dy in -23..23)for(dx in -23..23)
   if(dx*dx+dy*dy in 400..529)p[(90+dy)*w+504+dx]=0xff333333.toInt()
  for(dy in -8..8 step 4)for(dx in -8..8 step 4)
   assertFalse("offset=$dx,$dy",SkipGlyphPresence.visible(p,w,h,504+dx,90+dy))
 }
 @Test fun rejectsEmptyRectangleAndPlayWithoutStopBar(){
  assertFalse(SkipGlyphPresence.visible(frame(false),w,h,504,90))
  val square=frame(false);draw(square,false,square=true)
  assertFalse(SkipGlyphPresence.visible(square,w,h,504,90))
  val play=frame(false);draw(play,false,bar=false)
  assertFalse(SkipGlyphPresence.visible(play,w,h,504,90))
 }
 @Test fun movingAdCanRevalidateTaughtSkipWithoutMatchingTheWholeCreative(){
  val x=504;val y=90
  fun creative(moved:Boolean,button:Boolean):IntArray{
   val p=frame(false)
   for(yy in 0 until h)for(xx in 0 until w){
    if(kotlin.math.abs(xx-x)<=33 && kotlin.math.abs(yy-y)<=33)continue
    if((xx<x)==moved)p[yy*w+xx]=0xff111111.toInt()
   }
   // A stable circular control rim supplies the taught local texture.
   for(dy in -23..23)for(dx in -23..23)
    if(dx*dx+dy*dy in 400..529)p[(y+dy)*w+x+dx]=0xff333333.toInt()
   if(button)draw(p,false)
   return p
  }
  val rule=checkNotNull(VisualTemplateModel.capture(creative(false,true),w,h,x,y))
  val current=creative(true,true)
  assertNull(VisualTemplateModel.search(rule,current,w,h))
  assertNull(VisualTemplateModel.searchLocalX(rule,current,w,h))
  assertNotNull(VisualTemplateModel.searchLocalX(rule,current,w,h,allowSkip=true))
  assertNull(VisualTemplateModel.searchLocalX(rule,creative(true,false),w,h,allowSkip=true))
 }
 @Test fun learnedSkipNeedsIndependentAdContextAndCannotEscapeGacha(){
  fun allowed(kind:String="LEARNED_VISUAL",registered:Boolean=true,ad:Boolean=true,blocked:Boolean=false,x:Int=1008,y:Int=180)=
   RewardAdPolicy.learnedSkipAllowed(kind,registered,ad,blocked,x,y,1080,2412)
  assertTrue(allowed())
  assertFalse(allowed(registered=false))
  assertFalse(allowed(ad=false))
  assertFalse(allowed(blocked=true))
  assertFalse(allowed(kind="HOME"))
  assertFalse(allowed(x=540,y=1200))
 }
}
