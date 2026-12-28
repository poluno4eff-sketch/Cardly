package ru.cardly.wear

import org.junit.Assert.*
import org.junit.Test

class WatchTest {
    @Test fun paymentOpensOnPaymentPageWhenEnabled() {
        assertEquals(1, launchPage(OPEN_PAYMENT, preferred = 0, payEnabled = true))
        assertEquals(0, launchPage(null, preferred = 0, payEnabled = true))
        assertEquals(1, launchPage(null, preferred = 1, payEnabled = true))
        assertEquals(0, launchPage(OPEN_PAYMENT, preferred = 1, payEnabled = false))
    }

    @Test fun openCardsAlwaysOpensCardsPageEvenWhenDefaultIsPayment() {
        assertEquals(0, launchPage(OPEN_CARDS, preferred = 1, payEnabled = true))
        assertEquals(0, launchPage(OPEN_CARDS, preferred = 0, payEnabled = true))
        assertEquals(0, launchPage(OPEN_CARDS, preferred = 1, payEnabled = false))
    }

    @Test fun wearPagesHidePayWhenDisabled() {
        assertEquals(listOf(WearPage.CARDS, WearPage.PAY, WearPage.SETTINGS), wearPages(true))
        assertEquals(listOf(WearPage.CARDS, WearPage.SETTINGS), wearPages(false))
    }

    @Test fun vibrationFollowsStartEndAndPerSecondSettings() {
        fun pulses(edges: Boolean, every: Boolean) = (3 downTo 0).filter { shouldPulse(it, 3, edges, every) }
        assertEquals(emptyList<Int>(), pulses(false, false))
        assertEquals(listOf(3, 0), pulses(true, false))
        assertEquals(listOf(2, 1, 0), pulses(false, true))
        assertEquals(listOf(3, 2, 1, 0), pulses(true, true))
    }

    @Test fun timerRunsOnlyWhenResumedAndRespectsDisabledBarcodeTimer() {
        assertTrue(shouldRunTimer(resumed = true, currentPage = WearPage.PAY, cardOpen = false, barcodeTimerSeconds = 0))
        assertTrue(shouldRunTimer(resumed = true, currentPage = WearPage.CARDS, cardOpen = true, barcodeTimerSeconds = 15))
        assertFalse(shouldRunTimer(resumed = true, currentPage = WearPage.CARDS, cardOpen = true, barcodeTimerSeconds = 0))
        assertFalse(shouldRunTimer(resumed = true, currentPage = WearPage.CARDS, cardOpen = false, barcodeTimerSeconds = 15))
        assertFalse(shouldRunTimer(resumed = true, currentPage = WearPage.SETTINGS, cardOpen = false, barcodeTimerSeconds = 15))
        assertFalse(shouldRunTimer(resumed = false, currentPage = WearPage.PAY, cardOpen = false, barcodeTimerSeconds = 15))
        assertFalse(shouldRunTimer(resumed = false, currentPage = WearPage.CARDS, cardOpen = true, barcodeTimerSeconds = 15))
    }

    @Test fun rotaryFallsBackToHorizontalDelta() {
        assertEquals(42f, rotaryDelta(42f, 0f), 0.001f)
        assertEquals(-18f, rotaryDelta(-18f, 99f), 0.001f)
        assertEquals(12f, rotaryDelta(0f, 12f), 0.001f)
        assertEquals(0f, rotaryDelta(0f, 0f), 0.001f)
    }

    @Test fun walletInterceptRespectsPackageSamsungFlagAndCooldown() {
        assertTrue(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 1000L, lastLaunchMs = 0L))
        assertFalse(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 2000L, lastLaunchMs = 1000L, cooldownMs = 1500L))
        assertTrue(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 2500L, lastLaunchMs = 1000L, cooldownMs = 1500L))
        assertFalse(shouldInterceptWallet(SAMSUNG_WALLET_PACKAGE, nowMs = 5000L, lastLaunchMs = 0L, interceptSamsung = false))
        assertTrue(shouldInterceptWallet(SAMSUNG_WALLET_PACKAGE, nowMs = 5000L, lastLaunchMs = 0L, interceptSamsung = true))
        assertFalse(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 5000L, lastLaunchMs = 0L, payScreenEnabled = false))
        assertFalse(shouldInterceptWallet(SAMSUNG_WALLET_PACKAGE, nowMs = 5000L, lastLaunchMs = 0L, interceptSamsung = true, payScreenEnabled = false))
        assertFalse(shouldInterceptWallet("com.example.other", nowMs = 5000L, lastLaunchMs = 0L, interceptSamsung = true))
        assertFalse(shouldInterceptWallet(null, nowMs = 5000L, lastLaunchMs = 0L))
        assertFalse(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 5000L, lastLaunchMs = 0L, suppressedUntilMs = 8000L))
        assertTrue(shouldInterceptWallet(WALLET_PACKAGE, nowMs = 8000L, lastLaunchMs = 0L, suppressedUntilMs = 8000L))
    }

    @Test fun deadlineRemainingSecondsDoesNotResetAcrossPause() {
        val deadline = 15_000L
        assertEquals(15, remainingSeconds(deadline, 0L))
        assertEquals(10, remainingSeconds(deadline, 5_000L))
        assertEquals(10, remainingSeconds(deadline, 5_001L))
        assertEquals(1, remainingSeconds(deadline, 14_999L))
        assertEquals(0, remainingSeconds(deadline, 15_000L))
        assertEquals(0, remainingSeconds(deadline, 25_000L))
    }

    @Test fun barcodeTimerAutoCloseRespectsSettingAndTileLaunch() {
        assertFalse(shouldCloseAppAfterBarcodeTimer(closeAppSetting = false, openedFromTile = false))
        assertTrue(shouldCloseAppAfterBarcodeTimer(closeAppSetting = true, openedFromTile = false))
        assertTrue(shouldCloseAppAfterBarcodeTimer(closeAppSetting = false, openedFromTile = true))
        assertTrue(shouldCloseAppAfterBarcodeTimer(closeAppSetting = true, openedFromTile = true))
    }

    @Test fun rotaryPageStepAppliesDirectionAndThreshold() {
        assertEquals(0, rotaryPageStep(0f))
        assertEquals(0, rotaryPageStep(19.9f))
        assertEquals(0, rotaryPageStep(-19.9f))
        assertEquals(-1, rotaryPageStep(-20f))
        assertEquals(1, rotaryPageStep(20f))
    }

    @Test fun horizontalSwipeDismissAcceptsBothDirectionsAndRejectsTapsOrVerticalDrags() {
        val minPx = 96f
        assertTrue(shouldDismissByHorizontalSwipe(dx = 96f, dy = 12f, minDragPx = minPx))
        assertTrue(shouldDismissByHorizontalSwipe(dx = -96f, dy = -12f, minDragPx = minPx))
        assertTrue(shouldDismissByHorizontalSwipe(dx = 110f, dy = 80f, minDragPx = minPx))
        assertTrue(shouldDismissByHorizontalSwipe(dx = -110f, dy = -80f, minDragPx = minPx))
        assertFalse(shouldDismissByHorizontalSwipe(dx = 2f, dy = 1f, minDragPx = minPx))
        assertFalse(shouldDismissByHorizontalSwipe(dx = 95f, dy = 0f, minDragPx = minPx))
        assertFalse(shouldDismissByHorizontalSwipe(dx = -95f, dy = 0f, minDragPx = minPx))
        assertFalse(shouldDismissByHorizontalSwipe(dx = 100f, dy = 80f, minDragPx = minPx))
        assertFalse(shouldDismissByHorizontalSwipe(dx = -100f, dy = 80f, minDragPx = minPx))
    }
}
