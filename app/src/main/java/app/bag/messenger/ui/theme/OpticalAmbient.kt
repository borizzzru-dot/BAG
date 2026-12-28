package app.bag.messenger.ui.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** The exact shared wallpaper coordinate system, including system inset offsets. */
data class GlassAmbientViewport(val origin: Offset, val size: Size)

/**
 * A deterministic optical field shared by the wallpaper and every refracting tile.
 * Render with a plain canvas shader, not a backdrop RenderEffect per LazyColumn row.
 * No screenshots, intermediate GPU buffers, recursive graphics layers or text capture.
 *
 * The background is evaluated at a displaced pixel coordinate. A rounded-rectangle
 * signed distance gives both distance to the bezel and its outward normal. The
 * circle profile is strongest at the rim and zero in the center. Natural mode
 * smooths the narrow background details analytically rather than creating a new
 * blur buffer. Main-layout chrome and cards share this exact field.
 */
private const val AMBIENT_SHADER = """
uniform float2 viewport;
uniform float2 origin;
uniform float2 panel;
uniform float4 corners;
uniform float3 accent;
uniform float darkMode;
uniform float lensHeight;
uniform float lensAmount;
uniform float softness;

float3 rgb(float r, float g, float b) {
    return float3(r,g,b)/255.0;
}
float3 tone(float3 light, float3 dark) {
    return mix(light,dark,darkMode);
}
float radial(float2 uv, float2 center, float radius) {
    float d = length((uv-center)*viewport)/(max(1.0,min(viewport.x,viewport.y))*radius);
    return d < 0.45 ? mix(1.0,0.46,d/0.45) : 0.46*clamp((1.0-d)/0.55,0.0,1.0);
}
float band(float distancePx, float widthPx) {
    float halfWidth = widthPx*0.5;
    return 1.0-smoothstep(max(0.0,halfWidth-softness),halfWidth+max(0.8,softness),distancePx);
}
float3 wallpaper(float2 coord) {
    float2 uv = clamp(coord/viewport,0.0,1.0);
    float t = clamp((uv.x+uv.y)*0.5,0.0,1.0);
    float3 c = mix(tone(rgb(232,245,252),rgb(8,17,30)),tone(rgb(229,244,243),rgb(10,29,40)),t);
    float3 blue = mix(accent,tone(rgb(148,188,243),rgb(68,139,210)),0.74);
    c = mix(c,blue,radial(uv,float2(0.88,0.18),1.03)*mix(0.52,0.50,darkMode));
    c = mix(c,tone(rgb(163,224,219),rgb(40,124,145)),radial(uv,float2(0.14,0.43),0.95)*mix(0.70,0.48,darkMode));
    c = mix(c,tone(rgb(200,191,240),rgb(117,97,155)),radial(uv,float2(0.76,0.69),0.90)*mix(0.56,0.43,darkMode));
    c = mix(c,tone(rgb(175,230,232),rgb(32,108,117)),radial(uv,float2(0.21,1.01),1.05)*mix(0.66,0.47,darkMode));
    float diagonal = clamp(1.0-abs(uv.x-uv.y)*2.7,0.0,1.0);
    c = mix(c,float3(1.0),diagonal*mix(0.33,0.05,darkMode));

    // Two quiet curved optical bands. The alpha bounds match GlassProfileTest.
    float fieldMin = min(viewport.x,viewport.y);
    float a = abs(uv.y-(0.24+0.12*sin(uv.x*4.8-1.2)))*viewport.y;
    float b = abs(uv.y-(0.77-0.13*sin(uv.x*5.1+0.3)))*viewport.y;
    float3 shade = tone(rgb(77,133,184),rgb(16,43,68));
    float3 line = tone(float3(1.0),rgb(198,224,254));
    c = mix(c,shade,0.10*band(a,fieldMin*0.075));
    c = mix(c,shade,0.10*band(b,fieldMin*0.11));
    c = mix(c,line,mix(0.18,0.06,darkMode)*band(a,fieldMin*0.0038));
    c = mix(c,line,mix(0.18,0.06,darkMode)*band(b,fieldMin*0.0030));
    return c;
}
float radiusAt(float2 p) {
    if (p.x < 0.0) return p.y < 0.0 ? corners.x : corners.w;
    return p.y < 0.0 ? corners.y : corners.z;
}
half4 main(float2 coord) {
    float2 source = coord + origin;
    if (lensHeight > 0.0 && lensAmount > 0.0) {
        float2 p = coord-panel*0.5;
        float radius = radiusAt(p);
        float2 q = abs(p)-(panel*0.5-float2(radius));
        float2 outside = max(q,0.0);
        float dist = length(outside)+min(max(q.x,q.y),0.0)-radius;
        float t = clamp(1.0+dist/lensHeight,0.0,1.0);
        if (t > 0.0) {
            float2 normal;
            if (length(outside) > 0.0001) {
                normal = outside/length(outside)*sign(p);
            } else {
                normal = q.x > q.y ? float2(sign(p.x),0.0) : float2(0.0,sign(p.y));
            }
            float amount = (1.0-sqrt(max(0.0,1.0-t*t)))*lensAmount;
            source -= normal*amount;
        }
    }
    return half4(half3(wallpaper(source)),1.0);
}
"""

@RequiresApi(33)
private fun configure(
    shader: RuntimeShader,
    dark: Boolean,
    accentColor: Color,
    viewport: Size,
    origin: Offset,
    panel: Size,
    corners: FloatArray,
    height: Float,
    amount: Float,
    softness: Float,
): ShaderBrush {
    shader.setFloatUniform("viewport", viewport.width.coerceAtLeast(1f), viewport.height.coerceAtLeast(1f))
    shader.setFloatUniform("origin", origin.x, origin.y)
    shader.setFloatUniform("panel", panel.width, panel.height)
    shader.setFloatUniform("corners", corners)
    shader.setFloatUniform("accent", accentColor.red, accentColor.green, accentColor.blue)
    shader.setFloatUniform("darkMode", if (dark) 1f else 0f)
    shader.setFloatUniform("lensHeight", height)
    shader.setFloatUniform("lensAmount", amount)
    shader.setFloatUniform("softness", softness)
    return ShaderBrush(shader)
}

/** Source itself is undistorted. Built only when the renderer can run AGSL. */
@RequiresApi(33)
internal fun opticalAmbientBrush(size: Size, dark: Boolean, accent: Color): ShaderBrush? =
    runCatching {
        configure(RuntimeShader(AMBIENT_SHADER), dark, accent, size, Offset.Zero, size,
            FloatArray(4), 0f, 0f, .8f)
    }.getOrNull()

/**
 * The per-tile shader is compiled once for that composed tile, not each scroll
 * or sensor event. Positions invalidate only uniform values and the direct
 * draw, never allocate a RenderNode/LayerBackdrop. Nested controls opt out.
 */
@RequiresApi(33)
@Composable
internal fun Modifier.opticalAmbientLens(
    env: GlassEnv,
    shape: CornerBasedShape,
    chrome: Boolean,
): Modifier {
    val origin = remember { mutableStateOf<Offset?>(null) }
    val shader = remember { runCatching { RuntimeShader(AMBIENT_SHADER) }.getOrNull() }
    if (shader == null) return this
    return onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            val pos = coordinates.localToWindow(Offset.Zero)
            if (pos != Offset.Unspecified && pos.x.isFinite() && pos.y.isFinite()) origin.value = pos
        }
    }.drawWithCache {
        val field = env.ambientViewport?.value
        val pos = origin.value
        val profile = env.profile
        val brush = if (field != null && pos != null && size.width > 0f && size.height > 0f &&
            field.size.width > 0f && field.size.height > 0f) {
            val maximum = size.minDimension * .5f
            val ltr = layoutDirection == LayoutDirection.Ltr
            val radii = floatArrayOf(
                (if (ltr) shape.topStart else shape.topEnd).toPx(size, this).coerceIn(0f, maximum),
                (if (ltr) shape.topEnd else shape.topStart).toPx(size, this).coerceIn(0f, maximum),
                (if (ltr) shape.bottomEnd else shape.bottomStart).toPx(size, this).coerceIn(0f, maximum),
                (if (ltr) shape.bottomStart else shape.bottomEnd).toPx(size, this).coerceIn(0f, maximum),
            )
            val factor = if (chrome) 1f else .72f
            val height = minOf(profile.lensHeightDp.dp.toPx()*factor, size.minDimension*.30f)
            val amount = minOf(profile.lensAmountDp.dp.toPx()*factor, size.minDimension*.46f)
            val softness = if (profile.quality == GlassQuality.REALISTIC) 1.2.dp.toPx() else 4.dp.toPx()
            runCatching {
                configure(shader, env.dark, env.accent, field.size, pos-field.origin,
                    size, radii, height, amount, softness)
            }.getOrNull()
        } else null
        onDrawBehind { if (brush != null) drawRect(brush) }
    }
}
