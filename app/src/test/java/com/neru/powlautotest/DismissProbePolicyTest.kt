package com.neru.powlautotest
import org.junit.Assert.*
import org.junit.Test
class DismissProbePolicyTest {
 @Test fun edgeAlignedWideSkipProbesInsideTheDrawnControl(){
  val p=DismissProbePolicy.Point(914,172)
  val edge=DismissProbePolicy.Box(782,144,1080,240)
  assertEquals(DismissProbePolicy.Point(972,192),DismissProbePolicy.point(p,edge,true,1080))
  assertEquals(DismissProbePolicy.Point(931,192),DismissProbePolicy.point(p,edge,false,1080))
  val inset=DismissProbePolicy.Box(714,60,1053,159)
  assertEquals(DismissProbePolicy.Point(1004,109),DismissProbePolicy.point(p,inset,true,1080))
 }
 @Test fun aCombinedControlIdIsSpecificAndNotAnArbitraryCloseCaption(){
  assertTrue(RewardAdPolicy.combinedCloseOrSkipId("close-or-skip-button"))
  assertTrue(RewardAdPolicy.combinedCloseOrSkipId("ad:id/close-or-skip-button"))
  assertFalse(RewardAdPolicy.combinedCloseOrSkipId("Close button"))
  assertFalse(RewardAdPolicy.combinedCloseOrSkipId("install"))
  assertFalse(RewardAdPolicy.combinedCloseOrSkipId("close-or-skip-button-cta"))
 }
 @Test fun onlyCurrentRegisteredAdActionsCanUseTheCaptionEvidence(){
  assertTrue(DismissProbePolicy.registeredCaptionSkip("LEARNED",true))
  assertTrue(DismissProbePolicy.registeredCaptionSkip("LEARNED_TEXT",true))
  assertFalse(DismissProbePolicy.registeredCaptionSkip("LEARNED",false))
  assertFalse(DismissProbePolicy.registeredCaptionSkip("HOME",true))
  assertFalse(DismissProbePolicy.registeredCaptionSkip("LEARNED_VISUAL",true))
 }
 @Test fun exactRegisteredAdCanResumeWithoutRememberingHomeEntry(){
  for(kind in listOf("LEARNED","LEARNED_ICON","LEARNED_TEXT"))
   assertTrue(DismissProbePolicy.exactRegisteredAd(kind,true,true,false,false))
  assertFalse(DismissProbePolicy.exactRegisteredAd("LEARNED",true,false,false,false))
  assertFalse(DismissProbePolicy.exactRegisteredAd("LEARNED",false,true,false,false))
  assertFalse(DismissProbePolicy.exactRegisteredAd("LEARNED",true,true,true,false))
  assertFalse(DismissProbePolicy.exactRegisteredAd("LEARNED",true,true,false,true))
  assertFalse(DismissProbePolicy.exactRegisteredAd("HOME",true,true,false,false))
 }
}
