package app.bag.messenger.ui.call

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private tailrec fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.hostActivity()
    else -> null
}

/** Own the immersive system bar state only while the focused video surface is active. */
@Composable
internal fun UseImmersiveCallBars(immersive: Boolean) {
    val view = LocalView.current
    val window = view.context.hostActivity()?.window
    DisposableEffect(window, view, immersive) {
        if (!immersive || window == null) return@DisposableEffect onDispose { }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        val bars = status or navigation
        val before = ViewCompat.getRootWindowInsets(window.decorView)
        val statusWasVisible = before?.isVisible(status) ?: true
        val navWasVisible = before?.isVisible(navigation) ?: true
        val oldBehavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(bars)
        val observer = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) controller.hide(bars)
        }
        val tree = view.viewTreeObserver
        if (tree.isAlive) tree.addOnWindowFocusChangeListener(observer)
        onDispose {
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(observer)
            else if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(observer)
            controller.systemBarsBehavior = oldBehavior
            if (statusWasVisible) controller.show(status) else controller.hide(status)
            if (navWasVisible) controller.show(navigation) else controller.hide(navigation)
        }
    }
}
