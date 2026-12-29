package app.bag.messenger.call

internal enum class HardwareCallState { NONE, INCOMING_RINGING, ONGOING }
internal enum class CallHardwareEvent { VOLUME_DOWN, SCREEN_NONINTERACTIVE }
internal enum class CallHardwareAction { NONE, SILENCE, END }

/** Screen-off is not necessarily a lock: proximity and dimming must not end a call. */
internal fun callHardwareAction(
    state: HardwareCallState,
    event: CallHardwareEvent,
    interactive: Boolean = true,
    locked: Boolean = false,
): CallHardwareAction = when (event) {
    CallHardwareEvent.VOLUME_DOWN ->
        if (state == HardwareCallState.INCOMING_RINGING) CallHardwareAction.SILENCE else CallHardwareAction.NONE
    CallHardwareEvent.SCREEN_NONINTERACTIVE -> when {
        interactive -> CallHardwareAction.NONE
        state == HardwareCallState.INCOMING_RINGING -> CallHardwareAction.SILENCE
        state == HardwareCallState.ONGOING && locked -> CallHardwareAction.END
        else -> CallHardwareAction.NONE
    }
}
