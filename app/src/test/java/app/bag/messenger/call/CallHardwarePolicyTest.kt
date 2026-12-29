package app.bag.messenger.call

import org.junit.Assert.assertEquals
import org.junit.Test

class CallHardwarePolicyTest {
    @Test fun volumeDownOnlySilencesAnIncomingCall() {
        assertEquals(CallHardwareAction.SILENCE,
            callHardwareAction(HardwareCallState.INCOMING_RINGING, CallHardwareEvent.VOLUME_DOWN))
        assertEquals(CallHardwareAction.NONE,
            callHardwareAction(HardwareCallState.ONGOING, CallHardwareEvent.VOLUME_DOWN))
        assertEquals(CallHardwareAction.NONE,
            callHardwareAction(HardwareCallState.NONE, CallHardwareEvent.VOLUME_DOWN))
    }

    @Test fun screenOffSilencesRatherThanRejectsIncomingCall() {
        assertEquals(CallHardwareAction.SILENCE,
            callHardwareAction(HardwareCallState.INCOMING_RINGING, CallHardwareEvent.SCREEN_NONINTERACTIVE,
                interactive = false, locked = true))
    }

    @Test fun actualLockEndsOngoingCallButProximityAndDimDoNot() {
        fun action(interactive: Boolean, locked: Boolean) =
            callHardwareAction(HardwareCallState.ONGOING, CallHardwareEvent.SCREEN_NONINTERACTIVE, interactive, locked)
        assertEquals(CallHardwareAction.NONE, action(true, false))
        assertEquals(CallHardwareAction.NONE, action(true, true))
        assertEquals(CallHardwareAction.NONE, action(false, false))
        assertEquals(CallHardwareAction.END, action(false, true))
    }

    @Test fun lockingWithoutCallDoesNothing() {
        assertEquals(CallHardwareAction.NONE,
            callHardwareAction(HardwareCallState.NONE, CallHardwareEvent.SCREEN_NONINTERACTIVE,
                interactive = false, locked = true))
    }
}
