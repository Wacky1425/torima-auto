package com.neru.powlautotest
/** Left-corner automation is only for a high-confidence X, never arbitrary controls. */
internal object AdCornerPolicy {
 fun accepted(kind:String,region:String,score:Int)=
  (region=="top-right" && score>=85) || (region=="top-left" && kind=="X" && score>=445)

 fun pointAllowed(kind:String,region:String,score:Int,x:Int,y:Int,width:Int,height:Int):Boolean {
  if(x !in 0 until width || y !in 0 until height || !accepted(kind,region,score))return false
  return if(region=="top-left")x<=width/10 && y<=height/5
  else x>=width*72/100 && y<=height*18/100
 }
}
