package com.neru.powlautotest

/** Input point and current control's drawn glyph are deliberately separate. */
internal object DismissProbePolicy {
 data class Point(val x:Int,val y:Int)
 data class Box(val left:Int,val top:Int,val right:Int,val bottom:Int)
 fun point(tap:Point,box:Box?,skip:Boolean=false,screenWidth:Int=0):Point {
  if(box==null || box.right<=box.left || box.bottom<=box.top)return tap
  val height=box.bottom-box.top
  // Captioned wide Skip controls put the glyph at the trailing edge.
  // Only a currently verified Skip may move the probe; input stays unchanged.
  val x=if(skip && box.right-box.left>height*2){
   // An edge-to-edge hitbox includes the inset to the drawn caption and icon.
   val inset=if(box.right==screenWidth)height*9/8 else height/2
   box.right-inset
  }else (box.left+box.right)/2
  return Point(x,(box.top+box.bottom)/2)
 }
 fun registeredCaptionSkip(kind:String,registered:Boolean)=
  registered && kind in setOf("LEARNED","LEARNED_ICON","LEARNED_TEXT")
 fun exactRegisteredAd(kind:String,registered:Boolean,exact:Boolean,onMain:Boolean,blocked:Boolean)=
  registered && exact && !onMain && !blocked &&
   kind in setOf("LEARNED","LEARNED_ICON","LEARNED_TEXT")
}
