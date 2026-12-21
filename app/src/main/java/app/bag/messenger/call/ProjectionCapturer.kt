package app.bag.messenger.call

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

/** Размеры кадра показа экрана: [res] — «720», «1080» (по короткой стороне) или «native». */
fun screenSize(ctx: Context, res: String): Triple<Int, Int, Int> {
    val dm = DisplayMetrics()
    val d = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
    @Suppress("DEPRECATION") d.getRealMetrics(dm)
    val shortSide = minOf(dm.widthPixels, dm.heightPixels).toFloat()
    val limit = when (res) { "720" -> 720f; "1080" -> 1080f; else -> 1440f }
    val k = minOf(1f, limit / shortSide)
    val w = ((dm.widthPixels * k).toInt() and 1.inv()).coerceAtLeast(2)
    val h = ((dm.heightPixels * k).toInt() and 1.inv()).coerceAtLeast(2)
    return Triple(w, h, dm.densityDpi)
}

/**
 * Захват экрана поверх готового MediaProjection (тот же проекшен нужен и для звука устройства).
 * Следит за поворотом экрана и подстраивает размер кадра.
 */
class ProjectionCapturer(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val res: String,
) : VideoCapturer {
    private var helper: SurfaceTextureHelper? = null
    private var observer: CapturerObserver? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) refreshSize() }
    }

    override fun initialize(h: SurfaceTextureHelper, c: Context, o: CapturerObserver) { helper = h; observer = o }

    override fun startCapture(w: Int, hgt: Int, fps: Int) {
        val h = helper ?: return
        val (cw, ch, dpi) = screenSize(ctx, res)
        width = cw; height = ch
        h.setTextureSize(cw, ch)
        val s = Surface(h.surfaceTexture)
        surface = s
        display = projection.createVirtualDisplay(
            "bag-screen", cw, ch, dpi, android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, s, null, null,
        )
        observer?.onCapturerStarted(true)
        h.startListening { frame -> observer?.onFrameCaptured(frame) }
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun refreshSize() {
        val h = helper ?: return
        val (w, hg, dpi) = screenSize(ctx, res)
        if (w == width && hg == height) return
        width = w; height = hg
        h.handler.post {
            runCatching {
                h.setTextureSize(w, hg)
                display?.resize(w, hg, dpi)
            }
        }
    }

    override fun stopCapture() {
        runCatching { dm.unregisterDisplayListener(listener) }
        runCatching { helper?.stopListening() }
        runCatching { display?.release() }
        display = null
        runCatching { surface?.release() }
        surface = null
        observer?.onCapturerStopped()
    }

    override fun changeCaptureFormat(w: Int, h: Int, fps: Int) {}
    override fun dispose() { stopCapture() }
    override fun isScreencast(): Boolean = true
}
