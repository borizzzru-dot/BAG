package app.bag.messenger.ui

/** Chat chrome/composer is a single foreground surface, never crossfaded with a tab. */
internal fun isComposerDestination(route: String?): Boolean = route == "chat/{id}"

internal fun requiresAtomicComposerTransition(from: String?, to: String?): Boolean =
    isComposerDestination(from) || isComposerDestination(to)
