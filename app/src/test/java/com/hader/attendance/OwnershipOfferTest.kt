package com.hader.attendance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnershipOfferTest {
 private val issued=1_000_000_000L
 private val offer=listOf("HADER-TRANSFER-v1","group","deputy","device","transfer",issued.toString(),"signature")

 @Test fun retainsExactActiveAssignmentThroughExpirationBoundary(){
  assertTrue(OwnershipOffer.matches(offer,"group","deputy","device","transfer",issued))
  assertTrue(OwnershipOffer.matches(offer,"group","deputy","device","transfer",issued+86_400_000L))
  assertFalse(OwnershipOffer.matches(offer,"group","deputy","device","transfer",issued+86_400_001L))
 }

 @Test fun offersAreSpecificToTheActiveGroupDeputyDeviceAndTransfer(){
  assertFalse(OwnershipOffer.matches(offer,"new-group","deputy","device","transfer",issued))
  assertFalse(OwnershipOffer.matches(offer,"group","other-person","device","transfer",issued))
  assertFalse(OwnershipOffer.matches(offer,"group","deputy","replacement-device","transfer",issued))
  assertFalse(OwnershipOffer.matches(offer,"group","deputy","device","other-transfer",issued))
 }

 @Test fun rejectsFutureMalformedOrIncompleteOffers(){
  assertFalse(OwnershipOffer.matches(offer,"group","deputy","device","transfer",issued-1))
  assertFalse(OwnershipOffer.matches(offer.dropLast(1),"group","deputy","device","transfer",issued))
  assertFalse(OwnershipOffer.matches(offer.toMutableList().apply{set(5,"invalid")},"group","deputy","device","transfer",issued))
 }
}
