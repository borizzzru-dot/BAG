package app.bag.messenger.call

import android.graphics.Matrix
import org.webrtc.VideoFrame
import org.webrtc.VideoProcessor
import org.webrtc.VideoSink

/** Отражена ли картинка относительно самого кадра камеры: определитель матрицы преобразования текстуры отрицательный. */
internal fun isMirroredMatrix(v: FloatArray): Boolean =
    v[Matrix.MSCALE_X] * v[Matrix.MSCALE_Y] - v[Matrix.MSKEW_X] * v[Matrix.MSKEW_Y] < 0f

/** Для поворота кадра на 0/180° зеркалим по горизонтали буфера, для 90/270° — по вертикали (после поворота это та же левая-правая сторона). */
internal fun flipAlongX(rotation: Int): Boolean = rotation % 180 == 0

/**
 * Передняя камера: WebRTC сам отражает её кадры («как в зеркале»), и на части телефонов это отражение
 * доходит до собеседника и в своё окно, даже когда в настройках зеркало выключено. Здесь каждый кадр камеры
 * проверяется по матрице текстуры, и отражённый возвращается в обычный вид. Зеркало «для себя» остаётся
 * отдельной настройкой (применяется только при показе своего окна). Если кадр уже обычный, он идёт дальше как есть.
 */
class MirrorFixProcessor : VideoProcessor {
    @Volatile private var sink: VideoSink? = null

    override fun setSink(s: VideoSink?) { sink = s }
    override fun onCapturerStarted(success: Boolean) {}
    override fun onCapturerStopped() {}

    override fun onFrameCaptured(frame: VideoFrame) {
        val out = unmirrored(frame)
        sink?.onFrame(out)
        if (out !== frame) out.release()
    }

    private fun unmirrored(frame: VideoFrame): VideoFrame {
        val buf = frame.buffer as? VideoFrame.TextureBuffer ?: return frame
        return runCatching {
            val v = FloatArray(9).also { buf.transformMatrix.getValues(it) }
            if (!isMirroredMatrix(v)) return frame
            val flip = Matrix().apply {
                preTranslate(0.5f, 0.5f)
                if (flipAlongX(frame.rotation)) preScale(-1f, 1f) else preScale(1f, -1f)
                preTranslate(-0.5f, -0.5f)
            }
            VideoFrame(buf.applyTransformMatrix(flip, buf.width, buf.height), frame.rotation, frame.timestampNs)
        }.getOrDefault(frame)
    }
}
