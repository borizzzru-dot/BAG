package app.bag.messenger.ui.call

import android.content.Context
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
class TextureVideoView(context: Context) : TextureView(context), VideoSink, TextureView.SurfaceTextureListener {
    private val renderer = EglRenderer("bag-video-" + System.identityHashCode(this))
    private var started = false

    init {
        surfaceTextureListener = this
        isOpaque = false
    }

    fun start(egl: EglBase.Context, mirror: Boolean) {
        if (started) return
        started = true
        renderer.init(egl, EglBase.CONFIG_PLAIN, GlRectDrawer())
        renderer.setMirror(mirror)
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { renderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (started) renderer.onFrame(frame)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w > 0 && h > 0) renderer.setLayoutAspectRatio(w / h.toFloat())
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (started) renderer.createEglSurface(st)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}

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
