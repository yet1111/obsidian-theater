package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.designsystem.glass.DialogWindowPolicyLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogWindowPolicyLogicTest {

    @Test
    fun api30AndAboveLocksSoftInputToAdjustNothingWhilePreservingStateBits() {
        val stateHiddenWithPan = 0x03 or 0x20
        assertEquals(0x03 or 0x30, DialogWindowPolicyLogic.softInputMode(sdkInt = 30, currentSoftInputMode = stateHiddenWithPan))
        assertEquals(0x03 or 0x30, DialogWindowPolicyLogic.softInputMode(sdkInt = 35, currentSoftInputMode = stateHiddenWithPan))
        assertEquals(0x30, DialogWindowPolicyLogic.softInputMode(sdkInt = 35, currentSoftInputMode = 0))
    }

    @Test
    fun api29FallsBackToAdjustResizeWhilePreservingStateBits() {
        val stateVisibleWithUnspecified = 0x04
        assertEquals(0x04 or 0x10, DialogWindowPolicyLogic.softInputMode(sdkInt = 29, currentSoftInputMode = stateVisibleWithUnspecified))
    }

    @Test
    fun cutoutAndFitInsetsMatchApiLevel() {
        assertEquals(1, DialogWindowPolicyLogic.cutoutMode(29))
        assertEquals(3, DialogWindowPolicyLogic.cutoutMode(30))
        assertEquals(3, DialogWindowPolicyLogic.cutoutMode(35))
        assertFalse(DialogWindowPolicyLogic.shouldClearFitInsets(29))
        assertTrue(DialogWindowPolicyLogic.shouldClearFitInsets(30))
        assertTrue(DialogWindowPolicyLogic.shouldClearFitInsets(35))
    }
}
