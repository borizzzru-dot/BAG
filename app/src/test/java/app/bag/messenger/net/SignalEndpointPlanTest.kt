package app.bag.messenger.net

import app.bag.messenger.data.BAG_LEGACY_SERVER_URL
import app.bag.messenger.data.BAG_PRIMARY_SERVER_URL
import app.bag.messenger.data.normalizeServerUrl
import app.bag.messenger.data.sameServer
import app.bag.messenger.data.signalEndpoints
import app.bag.messenger.data.signalLoginTimeoutMs
import java.io.IOException
import java.net.ConnectException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.*
import org.junit.Test

class SignalEndpointPlanTest {
    @Test fun managedPortsShareIdentityWithoutRewritingStoredUrl() {
        assertTrue(sameServer(BAG_PRIMARY_SERVER_URL, BAG_LEGACY_SERVER_URL))
        assertTrue(sameServer("HTTPS://BAG.AL29BAG.SITE:443/", BAG_LEGACY_SERVER_URL))
        assertEquals(BAG_LEGACY_SERVER_URL, normalizeServerUrl(BAG_LEGACY_SERVER_URL))
        assertEquals(listOf(BAG_PRIMARY_SERVER_URL, BAG_LEGACY_SERVER_URL), signalEndpoints(BAG_LEGACY_SERVER_URL))
        assertEquals(listOf(BAG_PRIMARY_SERVER_URL, BAG_LEGACY_SERVER_URL), signalEndpoints(BAG_PRIMARY_SERVER_URL))
    }

    @Test fun exactManagedRootOnlyAndCustomEndpointsAreIsolated() {
        for (url in listOf(
            "wss://other.example", "wss://other.example:8443", "wss://bag.al29bag.site:8444",
            "wss://bag.al29bag.site/Other", "wss://bag.al29bag.site:8443/Other",
            "wss://bag.al29bag.site?tenant=other", "wss://bag.al29bag.site.evil.test"
        )) {
            assertFalse(sameServer(BAG_PRIMARY_SERVER_URL, url))
            assertEquals(listOf(url), signalEndpoints(url))
            val plan = SignalEndpointPlan(url)
            assertFalse(plan.tryAlternateBeforeConfirmation(true, false, true, false, true))
            assertEquals(url, plan.current)
            assertEquals(15_000L, plan.attemptTimeoutMs)
        }
        assertFalse(sameServer("wss://other.example", "wss://other.example:8443"))
        assertFalse(sameServer("wss://other.example/A", "wss://other.example/a"))
        assertFalse(sameServer("ws://bag.al29bag.site", BAG_PRIMARY_SERVER_URL))
        assertTrue(signalEndpoints("ws://bag.al29bag.site").isEmpty())
        assertTrue(signalEndpoints("wss://user@bag.al29bag.site").isEmpty())
    }

    @Test fun sequentialProbeAtMostOncePerCycle() {
        val plan = SignalEndpointPlan(BAG_LEGACY_SERVER_URL)
        assertEquals(BAG_PRIMARY_SERVER_URL, plan.current)
        assertTrue(plan.tryAlternateBeforeConfirmation(true, false, true, false, true))
        assertEquals(BAG_LEGACY_SERVER_URL, plan.current)
        assertFalse(plan.tryAlternateBeforeConfirmation(true, false, true, false, true))
        assertEquals(BAG_LEGACY_SERVER_URL, plan.current)
        plan.beginRetryCycle()
        assertEquals(BAG_LEGACY_SERVER_URL, plan.current) // sticky working route
        assertTrue(plan.tryAlternateBeforeConfirmation(true, false, true, false, true))
        assertEquals(BAG_PRIMARY_SERVER_URL, plan.current)
        assertEquals(BAG_PRIMARY_SERVER_URL, SignalEndpointPlan(BAG_LEGACY_SERVER_URL).current)
    }

    @Test fun rawLinkCanProbeBeforeSendingButNeverAfterConsumingGreeting() {
        val plan = SignalEndpointPlan(BAG_PRIMARY_SERVER_URL)
        assertFalse(plan.tryAlternateBeforeConfirmation(true, true, false, false, true))
        assertEquals(BAG_PRIMARY_SERVER_URL, plan.current)
        assertTrue(plan.tryAlternateBeforeConfirmation(true, false, false, false, true))
        assertFalse(plan.tryAlternateBeforeConfirmation(true, true, false, false, true))
    }

    @Test fun repeatableHelloCanSwitchBeforeAcknowledgementOnly() {
        val plan = SignalEndpointPlan(BAG_PRIMARY_SERVER_URL)
        assertFalse(plan.tryAlternateBeforeConfirmation(true, true, true, true, true))
        assertFalse(plan.tryAlternateBeforeConfirmation(false, true, true, false, true))
        assertFalse(plan.tryAlternateBeforeConfirmation(true, true, true, false, false))
        assertTrue(plan.tryAlternateBeforeConfirmation(true, true, true, false, true))
    }

    @Test fun timeoutAllowsTwoBoundedAttemptsForFirstPartyOnly() {
        val managed = SignalEndpointPlan(BAG_PRIMARY_SERVER_URL)
        assertEquals(10_000L, managed.attemptTimeoutMs)
        assertTrue(signalLoginTimeoutMs(BAG_LEGACY_SERVER_URL) > managed.attemptTimeoutMs * 2)
        assertEquals(12_000L, signalLoginTimeoutMs("wss://other.example:8443"))
    }

    @Test fun tlsFailuresAreNotAlternateSignalsEvenWhenWrapped() {
        assertFalse(allowsSignalAlternate(SSLPeerUnverifiedException("hostname mismatch"), null))
        assertFalse(allowsSignalAlternate(SSLHandshakeException("certificate"), null))
        assertFalse(allowsSignalAlternate(IOException(CertificateException("invalid certificate")), null))
        assertFalse(allowsSignalAlternate(SSLHandshakeException("certificate"), 502))
        assertFalse(allowsSignalAlternate(IllegalArgumentException("configuration"), null))
    }

    @Test fun connectionAndUpgradeAvailabilityErrorsMayProbeButAuthAndRateLimitsDoNot() {
        assertTrue(allowsSignalAlternate(ConnectException("refused"), null))
        assertTrue(allowsSignalAlternate(null, null)) // explicit local timeout
        assertTrue(allowsSignalAlternate(IOException("HTTP upgrade"), 503))
        assertFalse(allowsSignalAlternate(IOException("HTTP unauthorized"), 401))
        assertFalse(allowsSignalAlternate(IOException("HTTP forbidden"), 403))
        assertFalse(allowsSignalAlternate(IOException("HTTP rate limit"), 429))
    }
}
