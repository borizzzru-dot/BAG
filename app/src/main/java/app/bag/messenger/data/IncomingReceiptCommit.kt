package app.bag.messenger.data

/** The incoming message and its transport id must be persisted before any
 * recipient receipt or transport ACK can leave the device. One durable write
 * is enough. A failed receipt leaves its committed id available for replay. */
internal suspend fun commitIncomingReceipt(
    mark: () -> Unit,
    persist: suspend () -> Boolean,
    rollback: () -> Unit,
    receipt: () -> Boolean,
): Boolean {
    mark()
    if (!persist()) {
        rollback()
        return false
    }
    return receipt()
}
