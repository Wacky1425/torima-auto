package com.neru.powlautotest

import org.junit.Assert.*
import org.junit.Test

class TorimaPromoClosePolicyTest {
 @Test fun findsOnlyTheCrossInThePromotionTile(){
  val w=540
  val h=1206
  val x=483
  val y=341
  val orange=0xfffe6100.toInt()
  val dark=0xff7f3000.toInt()
  val white=0xffffffff.toInt()
  val frame=IntArray(w*h){orange}
  for(row in y-33..y+33)for(col in x-33..x+33)frame[row*w+col]=dark
  assertNull(TorimaPromoClosePolicy.find(frame,w,h))
  for(d in -10..10){
   frame[(y+d)*w+x+d]=white
   frame[(y+d)*w+x-d]=white
  }
  val close=TorimaPromoClosePolicy.find(frame,w,h)
  assertNotNull(close)
  assertEquals(x,close?.x)
  assertEquals(y,close?.y)
  for(row in y-33..y+33)frame[row*w+x+17]=orange
  assertNull(TorimaPromoClosePolicy.find(frame,w,h))
 }
}
