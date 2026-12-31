package com.tv.shelf.player.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** The shape of a drop of glass, in pixels. */
internal class Drop(
  /** Top left, top right, bottom right and bottom left. */
  val corners: List<Float>,
  /** How far in from its edge the glass is curved. The rest of it is flat. */
  val rim: Float,
)

/** Null for a shape that is not a rectangle with round corners. The lens cannot follow the edge of any other. */
internal fun dropOf(outline: Outline, size: Size, widestRim: Float): Drop? {
  val corners = when (outline) {
    is Outline.Rectangle -> List(4) { 0f }
    is Outline.Rounded -> outline.roundRect.run { listOf(topLeftCornerRadius.x, topRightCornerRadius.x, bottomRightCornerRadius.x, bottomLeftCornerRadius.x) }
    is Outline.Generic -> return null
  }
  // Curved further in than its corners are round, the glass would have a crease running into each corner.
  return Drop(corners, minOf(widestRim, corners.max(), size.minDimension / 2).coerceAtLeast(1f))
}

/**
 * Turns the picture behind a panel into the one seen through liquid glass: clear in the middle, bent along the edge.
 * [isSoft] says that the picture is out of focus already.
 */
@RequiresApi(33)
internal fun Density.liquid(panel: Panel, drop: Drop, size: Size, isSoft: Boolean): androidx.compose.ui.graphics.RenderEffect {
  // An effect keeps what it was made with, so all panels can share the one shader. It takes a while to compile.
  val lens = Lens.shader.apply {
    setFloatUniform("size", size.width, size.height)
    setFloatUniform("corners", drop.corners.toFloatArray())
    setFloatUniform("rim", drop.rim)
    setColorUniform("tint", panel.clear.toArgb())
  }
  val bent = RenderEffect.createRuntimeShaderEffect(lens, "behind")
  if (isSoft) return bent.asComposeRenderEffect()
  val blur = panel.haze.toPx()
  return RenderEffect.createChainEffect(bent, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)).asComposeRenderEffect()
}

internal val WIDEST_RIM = 18.dp

@RequiresApi(33)
private object Lens {
  val shader by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(LENS) }
}

/**
 * The glass is flat, and its edge curves down like a quarter of a circle. The steeper it gets, the further inwards
 * the light comes from, for each color a little differently.
 */
internal const val LENS = """
uniform shader behind;
uniform float2 size;
uniform float4 corners;
uniform float rim;
layout(color) uniform half4 tint;

// Where the light comes from: above, and a little from the left.
const float2 LIGHT = float2(-0.45, -0.89);

half4 main(float2 at) {
  float2 p = at - size * 0.5;
  float corner = p.x < 0.0 ? (p.y < 0.0 ? corners.x : corners.w) : (p.y < 0.0 ? corners.y : corners.z);
  float2 q = abs(p) - size * 0.5 + corner;
  float depth = corner - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0);

  half4 seen = behind.eval(at);
  half3 color = seen.rgb;
  float shine = 0.0;
  if (depth < rim) {
    float2 out_ = q.x > 0.0 && q.y > 0.0 ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    out_ *= sign(p);
    float steep = 1.0 - clamp(depth / rim, 0.0, 1.0);
    float2 shift = out_ * rim * (1.0 - sqrt(1.0 - steep * steep));
    color = half3(behind.eval(at - shift * 0.9).r, behind.eval(at - shift).g, behind.eval(at - shift * 1.1).b);
    // Bright towards the light. On the other side some of it comes out again.
    float facing = dot(out_, LIGHT);
    shine = steep * steep * steep * (facing > 0.0 ? 0.2 * facing : -0.1 * facing);
  }

  const half3 WEIGHT = half3(0.2126, 0.7152, 0.0722);
  // Cut off at the top only after it has been held back. Before, orange would turn into olive.
  color = max(mix(half3(dot(color, WEIGHT)), color, 1.35), 0.0);
  // Bright things are held back and dark ones hardly, so that white text can be read on anything.
  color *= 1.3 / (1.3 + sqrt(dot(color * color, WEIGHT)));
  color = mix(color, tint.rgb, tint.a) + half(shine);
  half alpha = mix(seen.a, 1.0, tint.a);
  return half4(min(color, half3(alpha)), alpha);
}
"""
