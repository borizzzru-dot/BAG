package app.bag.messenger.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpSender

internal data class CallNetworkBudget(val constrained: Boolean, val upstreamBps: Long? = null)

/** Use default-network observations, never bind/force a radio or request an
 * alternative network. An unknown transport is treated conservatively. */
internal fun readCallNetworkBudget(ctx: Context): CallNetworkBudget = runCatching {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = cm?.activeNetwork?.let { cm?.getNetworkCapabilities(it) } ?: return@runCatching CallNetworkBudget(true)
    val constrained = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    CallNetworkBudget(constrained, caps.linkUpstreamBandwidthKbps.takeIf { it > 0 }?.toLong()?.times(1000))
}.getOrDefault(CallNetworkBudget(true))

internal fun availableRtpBudget(report: RTCStatsReport): Long? =
    report.statsMap.values.firstOrNull {
        it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true
    }?.members?.get("availableOutgoingBitrate").let { (it as? Number)?.toLong()?.takeIf { b -> b > 0 } }

/** WebRTC estimate is per candidate pair, includes all outgoing RTP, not
 * transport overhead. Preserve headroom for voice, protocol and other apps.
 * On a mesh, additionally divide the default link budget among legs.
 * The user's configured ceiling always wins; explicit adaptive-off is honored. */
internal fun callVideoTarget(
    topBps: Int, adaptive: Boolean, network: CallNetworkBudget, estimatedBps: Long?, legs: Int = 1,
): Int {
    val top = topBps.coerceAtLeast(1)
    if (!adaptive) return top
    val count = legs.coerceAtLeast(1)
    val estimate = estimatedBps?.takeIf { it > 0 }
    val headroom = if (network.constrained) .68 else .85
    // No congestion estimate is not evidence of a fast path. Start
    // conservatively, with a higher initial ceiling on validated Wi-Fi.
    val fallback = if (network.constrained) 650_000L / count else 1_800_000L / count
    val candidateBudget = if (estimate == null) fallback
        else (estimate.coerceAtMost(100_000_000L) * headroom).toLong() / (if (network.constrained) count else 1) - 100_000L
    val linkBudget = if (network.constrained) network.upstreamBps?.takeIf { it > 0 }?.let {
        (it.coerceAtMost(100_000_000L) * .68).toLong() / count - 100_000L
    } else null
    // A tiny cap is preferable to a hard minimum that could flood the link.
    return minOf(top.toLong(), candidateBudget, linkBudget ?: Long.MAX_VALUE)
        .coerceAtLeast(minOf(top, 40_000).toLong()).toInt()
}

internal fun configureVoicePriority(sender: RtpSender?) {
    if (sender == null) return
    runCatching {
        val p = sender.parameters
        var changed = false
        p.encodings.forEach { if (it.networkPriority != 3 || it.bitratePriority != 4.0) { it.networkPriority = 3; it.bitratePriority = 4.0; changed = true } }
        if (changed) sender.parameters = p
    }
}

/** Settings store what to sacrifice first. WebRTC names what to preserve.
 * Screen content needs readable text regardless of camera preference. */
internal fun videoDegradation(sacrifice: String, sharing: Boolean): RtpParameters.DegradationPreference =
    when {
        sharing || sacrifice == "fps" -> RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
        sacrifice == "res" -> RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
        else -> RtpParameters.DegradationPreference.BALANCED
    }
