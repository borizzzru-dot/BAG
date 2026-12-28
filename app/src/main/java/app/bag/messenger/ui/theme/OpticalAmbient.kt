package app.bag.messenger.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Immutable, bounded optical texture; the wallpaper and lenses sample this exact raster. */
class GlassOpticalRaster internal constructor(val width: Int, val height: Int, internal val pixels: IntArray) {
    val image: ImageBitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}
data class GlassAmbientViewport(val origin: Offset, val size: Size, val raster: GlassOpticalRaster)

private fun color(rgb: Int) = rgb or (0xFF shl 24)
private fun blend(a: Int, b: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val r = (((a ushr 16) and 255) * (1f-f) + ((b ushr 16) and 255) * f).roundToInt()
    val g = (((a ushr 8) and 255) * (1f-f) + ((b ushr 8) and 255) * f).roundToInt()
    val v = ((a and 255) * (1f-f) + (b and 255) * f).roundToInt()
    return color((r shl 16) or (g shl 8) or v)
}
private fun smooth(t: Float): Float {
    val x=t.coerceIn(0f,1f); return x*x*(3f-2f*x)
}
private fun raster(size: Size, dark: Boolean, accent: Color, preview: Boolean): GlassOpticalRaster {
    // At most 320 px on the longer axis. This deliberately avoids large GPU
    // allocations and per-card RuntimeShader recompilation on virtual/OEM GPUs.
    val scale = 320f / max(size.width, size.height).coerceAtLeast(1f)
    val w = ceil(size.width * scale).toInt().coerceIn(2,320)
    val h = ceil(size.height * scale).toInt().coerceIn(2,320)
    val m = min(w,h).toFloat()
    val pixels = IntArray(w*h)
    fun radial(x: Float,y: Float,cx: Float,cy: Float,radius: Float): Float {
        val dx=(x-cx)*w; val dy=(y-cy)*h
        val d=sqrt(dx*dx+dy*dy)/(m*radius)
        return if(d<.45f) 1f-.54f*d/.45f else .46f*((1f-d)/.55f).coerceIn(0f,1f)
    }
    fun band(distance: Float, width: Float): Float =
        1f-smooth((distance-width*.5f+.65f)/1.3f)
    val blue=blend(accent.toArgb(),color(if(dark)0x448BD2 else 0x94BCF3),.74f)
    val shade=color(if(dark)0x102B44 else 0x4D85B8)
    val line=color(if(dark)0xC6E0FE else 0xFFFFFF)
    for (x in 0 until w) {
        val u=(x+.5f)/w
        val curveA=.24f+.12f*sin(u*4.8f-1.2f)
        val curveB=.77f-.13f*sin(u*5.1f+.3f)
        for (y in 0 until h) {
            val v=(y+.5f)/h
            val t=(u+v)*.5f
            var c: Int
            if (preview) {
                c=blend(color(0x26132E),color(0xB56844),t)
                c=blend(c,color(0xF0A36C),radial(u,v,.46f,.36f,1.3f)*.75f)
                c=blend(c,color(0xFFD7A0),radial(u,v,.28f,.28f,.75f)*.88f)
                c=blend(c,color(0xC1A2F7),radial(u,v,.89f,.77f,.72f)*.72f)
                val straight=.87f-.76f*(u-.04f)/.93f
                c=blend(c,color(0xFFE6AF),band(abs(v-straight)*h,w*.010f)*.95f)
                c=blend(c,color(0xFFF5D8),band(abs(v-straight-.05f)*h,w*.0038f)*.72f)
            } else {
                c=blend(color(if(dark)0x08111E else 0xE8F5FC),color(if(dark)0x0A1D28 else 0xE5F4F3),t)
                c=blend(c,blue,radial(u,v,.88f,.18f,1.03f)*(if(dark).50f else .52f))
                c=blend(c,color(if(dark)0x287C91 else 0xA3E0DB),radial(u,v,.14f,.43f,.95f)*(if(dark).48f else .70f))
                c=blend(c,color(if(dark)0x75619B else 0xC8BFF0),radial(u,v,.76f,.69f,.90f)*(if(dark).43f else .56f))
                c=blend(c,color(if(dark)0x206C75 else 0xAFE6E8),radial(u,v,.21f,1.01f,1.05f)*(if(dark).47f else .66f))
                c=blend(c,color(0xFFFFFF),(1f-abs(u-v)*2.7f).coerceIn(0f,1f)*(if(dark).05f else .33f))
                val a=abs(v-curveA)*h; val b=abs(v-curveB)*h
                c=blend(c,shade,.10f*band(a,m*.075f))
                c=blend(c,shade,.10f*band(b,m*.11f))
                c=blend(c,line,(if(dark).06f else .18f)*band(a,m*.0038f))
                c=blend(c,line,(if(dark).06f else .18f)*band(b,m*.0030f))
            }
            pixels[y*w+x]=c
        }
    }
    return GlassOpticalRaster(w,h,pixels)
}

/**
 * One immutable raster is prepared for the actual source bounds and palette.
 * Source geometry may change with rotation; the raster is not generated again
 * during chat scrolling or touch. Its position is the same window as the lens.
 */
@Composable
internal fun Modifier.opticalAmbientSource(
    field: MutableState<GlassAmbientViewport?>,
    dark: Boolean,
    accent: Color,
    preview: Boolean = false,
): Modifier {
    val geometry=remember { mutableStateOf<Pair<Offset,Size>?>(null) }
    val g=geometry.value
    val image=remember(g?.second,dark,accent,preview) {
        g?.second?.takeIf { it.width > 0f && it.height > 0f }?.let {
            runCatching { raster(it,dark,accent,preview) }.getOrNull()
        }
    }
    SideEffect {
        field.value=if (g != null && image != null) GlassAmbientViewport(g.first,g.second,image) else null
    }
    return onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            val pos=coordinates.localToWindow(Offset.Zero)
            if(pos!=Offset.Unspecified && pos.x.isFinite() && pos.y.isFinite())
                geometry.value=pos to Size(coordinates.size.width.toFloat(),coordinates.size.height.toFloat())
        }
    }.drawBehind {
        if(image!=null && size.width>0 && size.height>0)
            drawImage(image.image,dstOffset=IntOffset.Zero,dstSize=IntSize(size.width.roundToInt().coerceAtLeast(1),size.height.roundToInt().coerceAtLeast(1)),
                filterQuality=FilterQuality.Low)
    }
}

private fun GlassAmbientViewport.sample(x: Float, y: Float): Int {
    val r=raster
    val fx=(x/size.width*r.width-.5f).coerceIn(0f,(r.width-1).toFloat())
    val fy=(y/size.height*r.height-.5f).coerceIn(0f,(r.height-1).toFloat())
    val ix=fx.toInt(); val iy=fy.toInt()
    val nx=min(ix+1,r.width-1); val ny=min(iy+1,r.height-1)
    val top=blend(r.pixels[iy*r.width+ix],r.pixels[iy*r.width+nx],fx-ix)
    val bottom=blend(r.pixels[ny*r.width+ix],r.pixels[ny*r.width+nx],fx-ix)
    return blend(top,bottom,fy-iy)
}

/**
 * Sample the real shared texture with an inverse rounded-rectangle lens.
 * SDF distance and normal produce inward displacement at the bezel, exactly
 * zero at the center. This is geometric refraction, not a painted outline.
 * Standard bitmap draws are stable on software/virtual GPU backends; no
 * runtime shader, capture, extra RenderNode, or texture-feedback recursion.
 */
private fun warp(
    field: GlassAmbientViewport,
    origin: Offset,
    panel: Size,
    radii: FloatArray,
    height: Float,
    amount: Float,
    blur: Float,
): ImageBitmap {
    val ratio=min(field.raster.width/field.size.width,field.raster.height/field.size.height)
    val w=ceil(panel.width*ratio).toInt().coerceIn(2,320)
    val h=ceil(panel.height*ratio).toInt().coerceIn(2,320)
    val pixels=IntArray(w*h)
    val halfW=panel.width*.5f; val halfH=panel.height*.5f
    val offset=origin-field.origin
    for(y in 0 until h) {
        val ly=(y+.5f)*panel.height/h
        val py=ly-halfH
        for(x in 0 until w) {
            val lx=(x+.5f)*panel.width/w
            val px=lx-halfW
            var sx=lx+offset.x; var sy=ly+offset.y
            if(height>0f && amount>0f) {
                val radius=if(px<0) { if(py<0) radii[0] else radii[3] } else { if(py<0) radii[1] else radii[2] }
                val qx=abs(px)-(halfW-radius); val qy=abs(py)-(halfH-radius)
                val ox=max(qx,0f); val oy=max(qy,0f); val length=sqrt(ox*ox+oy*oy)
                val distance=length+min(max(qx,qy),0f)-radius
                val t=(1f+distance/height).coerceIn(0f,1f)
                if(t>0f) {
                    val dx=if(px<0) -1f else 1f; val dy=if(py<0) -1f else 1f
                    val nx=if(length>.001f) ox/length*dx else if(qx>qy) dx else 0f
                    val ny=if(length>.001f) oy/length*dy else if(qx>qy) 0f else dy
                    val shift=(1f-sqrt(max(0f,1f-t*t)))*amount
                    sx-=nx*shift; sy-=ny*shift
                }
            }
            var sample=field.sample(sx,sy)
            if(blur>0f) {
                val horizontal=blend(field.sample(sx-blur,sy),field.sample(sx+blur,sy),.5f)
                val vertical=blend(field.sample(sx,sy-blur),field.sample(sx,sy+blur),.5f)
                sample=blend(sample,blend(horizontal,vertical,.5f),.6f)
            }
            pixels[y*w+x]=sample
        }
    }
    return Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Low-resolution tile raster is rebuilt only when the field, bounds or scroll
 * position (rounded to its actual source texel size) changes. */
@Composable
internal fun Modifier.opticalAmbientLens(
    env: GlassEnv,
    shape: CornerBasedShape,
    chrome: Boolean,
): Modifier {
    val origin=remember { mutableStateOf<Offset?>(null) }
    return onGloballyPositioned { coordinates ->
        if(coordinates.isAttached) {
            val pos=coordinates.localToWindow(Offset.Zero)
            if(pos!=Offset.Unspecified && pos.x.isFinite() && pos.y.isFinite()) {
                // Quantization avoids rebuilding bitmaps for subpixel scrolls.
                val texel=env.ambientViewport?.value?.let { it.size.width/it.raster.width }?.coerceAtLeast(1f) ?: 1f
                origin.value=Offset((pos.x/texel).roundToInt()*texel,(pos.y/texel).roundToInt()*texel)
            }
        }
    }.drawWithCache {
        val field=env.ambientViewport?.value
        val pos=origin.value
        val profile=env.profile
        val image=if(field!=null && pos!=null && size.width>0f && size.height>0f) {
            val maximum=size.minDimension*.5f
            val ltr=layoutDirection==LayoutDirection.Ltr
            val radii=floatArrayOf(
                (if(ltr)shape.topStart else shape.topEnd).toPx(size,this).coerceIn(0f,maximum),
                (if(ltr)shape.topEnd else shape.topStart).toPx(size,this).coerceIn(0f,maximum),
                (if(ltr)shape.bottomEnd else shape.bottomStart).toPx(size,this).coerceIn(0f,maximum),
                (if(ltr)shape.bottomStart else shape.bottomEnd).toPx(size,this).coerceIn(0f,maximum),
            )
            val factor=if(chrome)1f else .72f
            val height=min(profile.lensHeightDp.dp.toPx()*factor,size.minDimension*.30f)
            val amount=min(profile.lensAmountDp.dp.toPx()*factor,size.minDimension*.46f)
            val blur=if(profile.mode==GlassRenderMode.BLUR)profile.blurDp.dp.toPx() else if(profile.quality==GlassQuality.REALISTIC)0f else 4.dp.toPx()
            runCatching { warp(field,pos,size,radii,height,amount,blur) }.getOrNull()
        } else null
        onDrawBehind {
            if(image!=null)
                drawImage(image,dstOffset=IntOffset.Zero,dstSize=IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                    filterQuality=FilterQuality.Low)
        }
    }
}
