package app.bag.messenger.net

import app.bag.messenger.data.signalEndpoints
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * A single connection cycle may probe one alternate endpoint, sequentially.
 * A working endpoint stays preferred for reconnects in this transport session;
 * a new explicit session always starts with the standard BAG endpoint.
 */
internal class SignalEndpointPlan(serverUrl: String) {
    private val urls = signalEndpoints(serverUrl)
    private var selected = 0
    private var probedAlternate = false

    val current: String get() = urls.getOrNull(selected).orEmpty()
    val attemptTimeoutMs: Long get() = if (urls.size == 2) 10_000L else 15_000L

    /** Never replay a one-time greeting after it was put onto an open socket. */
    fun tryAlternateBeforeConfirmation(
        connecting: Boolean,
        greetingSent: Boolean,
        repeatableGreeting: Boolean,
        answered: Boolean,
        transportFailure: Boolean
    ): Boolean {
        if (urls.size != 2 || probedAlternate || !connecting || answered ||
            !transportFailure || (greetingSent && !repeatableGreeting)) return false
        selected = 1 - selected
        probedAlternate = true
        return true
    }

    /** New backoff cycle (or a successfully confirmed session) permits one more probe. */
    fun beginRetryCycle() {
        probedAlternate = false
    }
}

/** TLS identity errors and explicit authorization/rate-limit replies are not fallback signals. */
internal fun allowsSignalAlternate(error: Throwable?, httpCode: Int?): Boolean {
    var reason = error
    // A bounded cause walk also handles wrapped SSLHandshakeException/CertificateException.
    repeat(16) {
        when (reason) {
            is SSLException, is CertificateException -> return false
        }
        reason = reason?.cause
    }
    if (reason != null) return false // unusually deep/cyclic failure chain: fail closed
    if (httpCode != null) return httpCode in setOf(404, 408, 421, 426, 500, 502, 503, 504)
    // Null is our own connection/handshake timeout, not an authentication response.
    return error == null || error is IOException
}
