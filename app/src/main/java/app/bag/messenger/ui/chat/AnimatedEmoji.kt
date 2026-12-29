package app.bag.messenger.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Animated emoji are presentation only. No custom payload, remote asset, or new
 * protocol is needed: older clients and Windows display the same Unicode text.
 */
internal val LiveEmojis = listOf(
    "❤️", "😂", "😍", "🥳", "👍", "🔥", "🎉", "✨", "🤣", "👋", "👏", "🙏",
    "💖", "💓", "🚀", "🫶", "😎", "🤩", "😉", "😊", "😢", "🐱", "🌟", "🎈",
)

private fun isSkin(cp: Int) = cp in 0x1F3FB..0x1F3FF
private fun isRegional(cp: Int) = cp in 0x1F1E6..0x1F1FF
private fun isKeyBase(cp: Int) = cp in 0x30..0x39 || cp == 0x23 || cp == 0x2A

private fun isEmojiBase(cp: Int, variant: Boolean): Boolean {
    if (isSkin(cp) || isRegional(cp)) return false
    if (cp in 0x1F300..0x1F6FF || cp in 0x1F7E0..0x1F7EB ||
        cp in 0x1F900..0x1F9FF || cp in 0x1FA70..0x1FAFF ||
        cp in 0x1F170..0x1F251 || cp == 0x1F004 || cp == 0x1F0CF || cp == 0x1F201) return true
    // Most BMP symbols are ordinary text unless VS16 explicitly asks for emoji.
    if (variant && (cp in 0x2600..0x27BF || cp in 0x2194..0x21AA ||
                cp in 0x2300..0x23FF || cp in 0x25A0..0x25FF ||
                cp in 0x2B00..0x2BFF || cp in setOf(0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139, 0x3030, 0x303D, 0x3297, 0x3299))) return true
    return cp in 0x231A..0x231B || cp in 0x23E9..0x23EC ||
        cp in 0x25FD..0x25FE || cp in 0x2648..0x2653 ||
        cp in 0x26AA..0x26AB || cp in 0x26BD..0x26BE ||
        cp in 0x26C4..0x26C5 || cp in 0x26F2..0x26F3 ||
        cp in 0x270A..0x270B || cp in 0x2753..0x2755 ||
        cp in 0x2795..0x2797 || cp in 0x2B1B..0x2B1C ||
        cp in setOf(0x23F0, 0x23F3, 0x2614, 0x2615, 0x267F, 0x2693, 0x26A1,
            0x26CE, 0x26D4, 0x26EA, 0x26F5, 0x26FA, 0x26FD, 0x2705,
            0x2728, 0x274C, 0x274E, 0x2757, 0x27B0, 0x27BF, 0x2B50, 0x2B55)
}

/** Recognize at most three complete emoji clusters, not just UTF-16 surrogates. */
internal fun animatedEmojiCount(value: String): Int {
    if (value.length > 96) return 0
    val points = value.codePoints().toArray()
    var offset = 0
    var count = 0
    fun nextIs(cp: Int) = offset < points.size && points[offset] == cp
    fun readComponent(): Boolean {
        if (offset >= points.size) return false
        val cp = points[offset++]
        if (isRegional(cp)) {
            if (offset >= points.size || !isRegional(points[offset])) return false
            offset++
            return true
        }
        if (isKeyBase(cp)) {
            if (nextIs(0xFE0F)) offset++
            if (!nextIs(0x20E3)) return false
            offset++
            return true
        }
        val variant = nextIs(0xFE0F)
        if (!isEmojiBase(cp, variant)) return false
        if (variant) offset++
        if (nextIs(0xFE0E)) return false
        if (offset < points.size && isSkin(points[offset])) offset++
        // Regional subdivision flags have one or more tag characters + cancel tag.
        if (cp == 0x1F3F4 && offset < points.size && points[offset] in 0xE0020..0xE007E) {
            while (offset < points.size && points[offset] in 0xE0020..0xE007E) offset++
            if (!nextIs(0xE007F)) return false
            offset++
        }
        return true
    }
    while (offset < points.size) {
        while (nextIs(0x20)) offset++
        if (offset == points.size) break
        if (!readComponent()) return 0
        while (nextIs(0x200D)) {
            offset++
            if (!readComponent()) return 0
        }
        count++
        if (count > 3) return 0
    }
    return count
}

/**
 * At most three messages and one picker glyph animate simultaneously.
 * A bounded history stops old rows replaying every time LazyColumn reuses them.
 */
internal class EmojiMotionBudget(private val historyLimit: Int = 256, private val chatLimit: Int = 3) {
    private val seen = LinkedHashSet<String>()
    private var activeChats = 0
    private var pickerActive = false

    @Synchronized fun begin(messageKey: String?): Boolean {
        if (messageKey == null) {
            if (pickerActive) return false
            pickerActive = true
            return true
        }
        if (!seen.add(messageKey)) return false
        while (seen.size > historyLimit) seen.remove(seen.first())
        if (activeChats >= chatLimit) return false
        activeChats++
        return true
    }

    @Synchronized fun end(messageKey: String?) {
        if (messageKey == null) pickerActive = false
        else activeChats = (activeChats - 1).coerceAtLeast(0)
    }
}

private val budget = EmojiMotionBudget()

private fun motionAllowed(context: Context, lifecycle: Lifecycle): Boolean =
    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
        ValueAnimator.areAnimatorsEnabled() &&
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true

/**
 * One short expressive animation with no frame timer while idle. The actual
 * glyph remains text (including screen-reader semantics); layer exists only
 * for the active effect. Parent tap/long-press gestures stay untouched.
 */
@Composable
internal fun AnimatedEmojiGlyph(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 29.sp, lineHeight = 36.sp),
    messageKey: String? = null,
    playToken: Any? = Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val jump = with(LocalDensity.current) { 3.dp.toPx() }
    var active by remember(value, playToken) { mutableStateOf(false) }
    val progress = remember(value, playToken) { Animatable(0f) }
    LaunchedEffect(value, messageKey, playToken, lifecycle) {
        if (playToken == null || !motionAllowed(context, lifecycle) || !budget.begin(messageKey)) return@LaunchedEffect
        try {
            active = true
            progress.animateTo(1f, animationSpec = tween(1050, easing = LinearEasing))
        } finally {
            active = false
            budget.end(messageKey)
        }
    }
    val layer = if (!active) Modifier else Modifier.graphicsLayer {
        val t = progress.value.coerceIn(0f, 1f)
        // Envelope reaches zero at both endpoints; no lingering transform.
        val envelope = sin(PI * t).toFloat()
        val bounce = abs(sin(4 * PI * t).toFloat()) * envelope
        val heart = value.startsWith("❤") || value.startsWith("💓") || value.startsWith("💖")
        val party = value.startsWith("🎉") || value.startsWith("🥳") || value.startsWith("🚀") || value.startsWith("✨")
        val scale = 1f + (if (heart) .14f else .09f) * bounce
        scaleX = scale
        scaleY = scale
        rotationZ = (if (heart) 0f else if (party) 9f else 6f) * sin(4 * PI * t).toFloat() * envelope
        translationY = -(if (party) 1.3f else .75f) * jump * bounce
    }
    Text(value, modifier = modifier.then(layer), style = style)
}
