package app.bag.messenger.ui.call

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch

/**
 * Видео на TextureView: до первого кадра он прозрачный (виден аватар собеседника, а не чёрный
 * прямоугольник), корректно работает с анимациями, обрезкой и порядком слоёв Compose.
 */
class TextureVideoView(context: Context, private val fitFrame: Boolean = false) : TextureView(context), VideoSink, TextureView.SurfaceTextureListener {
    private val renderer = EglRenderer("bag-video-" + System.identityHashCode(this))
    @Volatile private var started = false
    private var frameW = 0
    private var frameH = 0
    private val transformMatrix = Matrix()
    private var wantMirror = false
    private var lastW = 0
    private var lastH = 0

    /** Вызывается в главном потоке, когда меняется размер кадра (для расчёта пропорций). */
    var onFrameSize: ((Int, Int) -> Unit)? = null

    init {
        surfaceTextureListener = this
        isOpaque = false
    }

    fun start(egl: EglBase.Context, mirror: Boolean) {
        if (started) return
        started = true
        renderer.init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer())
        wantMirror = mirror
        renderer.setMirror(mirror)
    }

    fun setMirror(m: Boolean) { wantMirror = m; if (started) renderer.setMirror(m) }

    fun stop() {
        if (!started) return
        started = false
        runCatching { renderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!started) return
        val w = frame.rotatedWidth
        val h = frame.rotatedHeight
        if (w != lastW || h != lastH) {
            lastW = w; lastH = h
            post {
                if (started) {
                    frameW = w
                    frameH = h
                    updateGeometry(width, height)
                    onFrameSize?.invoke(w, h)
                }
            }
        }
        renderer.onFrame(frame)
    }

    private fun updateGeometry(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (!fitFrame) {
            renderer.setLayoutAspectRatio(w / h.toFloat())
            return
        }
        // A nonzero layout aspect tells WebRTC to centre-crop before drawing.
        renderer.setLayoutAspectRatio(0f)
        val fit = fitVideo(frameW, frameH, w, h) ?: return
        transformMatrix.setScale(fit.scaleX, fit.scaleY, w * .5f, h * .5f)
        setTransform(transformMatrix)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (changed) updateGeometry(w, h)
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        updateGeometry(width, height)
        if (started) { renderer.createEglSurface(st); renderer.setMirror(wantMirror) }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) { updateGeometry(width, height) }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val latch = CountDownLatch(1)
        if (started) {
            renderer.releaseEglSurface { latch.countDown() }
            runCatching { latch.await() }
        }
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
