package app.bag.messenger.ui.call

/** A foreground call may be minimized to chat only outside OS PiP.
 * PiP always shows call video; it does not change the previous in-app route. */
internal fun fullCallVisible(present: Boolean, minimized: Boolean, inPip: Boolean): Boolean =
    present && (!minimized || inPip)

internal fun allowAttachmentOpen(selection: Boolean, recording: Boolean, ongoingCall: Boolean, companionVisible: Boolean, inPip: Boolean): Boolean =
    !selection && !recording && !inPip && (!ongoingCall || companionVisible)

internal enum class AttachmentSoundPolicy { NORMAL_FOCUS, MUTED_VIDEO, BLOCK_AUDIO }

internal fun attachmentSoundPolicy(callInProgress: Boolean, video: Boolean): AttachmentSoundPolicy =
    if (!callInProgress) AttachmentSoundPolicy.NORMAL_FOCUS
    else if (video) AttachmentSoundPolicy.MUTED_VIDEO else AttachmentSoundPolicy.BLOCK_AUDIO
