package app.bag.messenger.call

import android.graphics.Matrix
import org.junit.Assert.assertEquals
import org.junit.Test

class MirrorFixTest {
    private fun m(sx: Float, kx: Float, ky: Float, sy: Float) = FloatArray(9).also {
        it[Matrix.MSCALE_X] = sx; it[Matrix.MSKEW_X] = kx; it[Matrix.MSKEW_Y] = ky; it[Matrix.MSCALE_Y] = sy; it[8] = 1f
    }

    @Test fun plainAndRotatedAreNotMirrored() {
        assertEquals(false, isMirroredMatrix(m(1f, 0f, 0f, 1f)))
        assertEquals(false, isMirroredMatrix(m(0f, -1f, 1f, 0f)))   // поворот на 90°
        assertEquals(false, isMirroredMatrix(m(-1f, 0f, 0f, -1f)))  // поворот на 180°
    }

    @Test fun flipsAreMirrored() {
        assertEquals(true, isMirroredMatrix(m(-1f, 0f, 0f, 1f)))
        assertEquals(true, isMirroredMatrix(m(1f, 0f, 0f, -1f)))
        assertEquals(true, isMirroredMatrix(m(0f, 1f, 1f, 0f)))     // отражение с поворотом
    }

    @Test fun flipAxisFollowsRotation() {
        assertEquals(true, flipAlongX(0)); assertEquals(true, flipAlongX(180))
        assertEquals(false, flipAlongX(90)); assertEquals(false, flipAlongX(270))
    }
}
