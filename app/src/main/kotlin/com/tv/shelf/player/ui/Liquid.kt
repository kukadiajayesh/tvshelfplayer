package com.tv.shelf.player.ui

import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The glass of Liquid Glass UI (https://liquidglass.onemorethink.dev, MIT), which draws it with WebGL on web pages.
 * The bends, the light and all numbers are taken over from there as they stand, for a dark page. Do not tune them casually.
 * The licenses are in licenses/liquid-glass.txt.
 */

/** Two of its kinds of glass. Both have the tone of the second, which keeps dark enough for white text. */
private enum class Mix(val blur: Dp, val isClear: Boolean) {
  /** For controls: what is behind stays clear, and is bent deep into the rim. It calls this one liquid. */
  Clear(3.dp, true),
  /** For what holds text. It calls this one hybrid. */
  Soft(10.dp, false),
}

/** Everything in the design is measured in parts of the height of a control. */
private const val DESIGN_HEIGHT = 120f
/** Something larger than a control has a rim like one of this height. */
private val TALLEST_CONTROL = 88.dp

/** The shape of a piece of glass, in pixels. */
internal class Drop(
  /** Top left, top right, bottom right and bottom left. */
  val corners: List<Float>,
  /** One unit of the design. */
  val unit: Float,
)

/** Null for a shape that is not a rectangle with round corners. The lens cannot follow the edge of any other. */
internal fun dropOf(outline: Outline, size: Size, tallest: Float): Drop? {
  val corners = when (outline) {
    is Outline.Rectangle -> List(4) { 0f }
    is Outline.Rounded -> outline.roundRect.run { listOf(topLeftCornerRadius.x, topRightCornerRadius.x, bottomRightCornerRadius.x, bottomLeftCornerRadius.x) }
    is Outline.Generic -> return null
  }
  // While something is still growing it may have no size at all.
  return Drop(corners, minOf(size.minDimension, tallest).coerceAtLeast(1f) / DESIGN_HEIGHT)
}

/**
 * The tone of the glass without the lens, for Android 12: what is behind stays clear, dark things are lifted and bright ones held
 * back, about as far as the lens does it. Even on pure white or green, white text can be read.
 */
internal val CLEAR_TONE: FloatArray = run {
  val (light, color) = 0.3f to 0.8f
  val weight = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
  FloatArray(20) { i ->
    val (row, column) = i / 5 to i % 5
    when {
      row == 3 -> if (column == 3) 1f else 0f
      column == 4 -> 0.1f * 255
      column == 3 -> 0f
      else -> weight[column] * (light - color) + if (row == column) color else 0f
    }
  }
}

/** Liquid glass for devices that can blur, but have no lens. It bends nothing. [isSoft] says that the picture is out of focus already. */
@RequiresApi(31)
internal fun Density.clear(panel: Panel, isSoft: Boolean): androidx.compose.ui.graphics.RenderEffect {
  val tone = ColorMatrixColorFilter(CLEAR_TONE)
  if (isSoft) return RenderEffect.createColorFilterEffect(tone).asComposeRenderEffect()
  val blur = mixOf(panel).blur.toPx()
  return RenderEffect.createColorFilterEffect(tone, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)).asComposeRenderEffect()
}

private fun mixOf(panel: Panel) = if (panel == Panel.Bar || panel == Panel.Button) Mix.Clear else Mix.Soft

/**
 * Turns the picture behind a panel into the one seen through liquid glass. Null if the lens cannot follow its [outline].
 * [isSoft] says that the picture is out of focus already.
 */
@RequiresApi(33)
internal fun Density.liquid(panel: Panel, outline: Outline, size: Size, isSoft: Boolean): androidx.compose.ui.graphics.RenderEffect? {
  val drop = dropOf(outline, size, TALLEST_CONTROL.toPx()) ?: return null
  val mix = mixOf(panel)
  // An effect keeps what it was made with, so all panels can share the one shader. It takes a while to compile.
  val lens = Lens.shader.apply {
    setFloatUniform("size", size.width, size.height)
    setFloatUniform("corners", drop.corners.toFloatArray())
    setFloatUniform("unit", drop.unit)
    setFloatUniform("dp", density)
    setFloatUniform("isClear", if (mix.isClear) 1f else 0f)
  }
  val bent = RenderEffect.createRuntimeShaderEffect(lens, "behind")
  if (isSoft) return bent.asComposeRenderEffect()
  val blur = mix.blur.toPx()
  return RenderEffect.createChainEffect(bent, RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)).asComposeRenderEffect()
}

@RequiresApi(33)
private object Lens {
  val shader by lazy(LazyThreadSafetyMode.NONE) { RuntimeShader(LENS) }
}

/** Lengths are in units of the design, unless they say otherwise. */
internal const val LENS = """
uniform shader behind;
uniform float2 size;
uniform float4 corners;
uniform float unit;
uniform float dp;
uniform float isClear;

const float3 WEIGHT = float3(0.2126, 0.7152, 0.0722);
const float BEVEL = 50.4;

// How far outside a rectangle with round corners something is, and the way out from there.
float3 edgeOf(float2 p, float2 middle, float corner) {
  float2 q = abs(p) - middle + corner;
  float far = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
  float2 way = q.x > 0.0 && q.y > 0.0 ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
  return float3(p.x < 0.0 ? -way.x : way.x, p.y < 0.0 ? -way.y : way.y, far);
}

// The surface of the glass, from 0 at its edge to 1 where it is flat.
float heightAt(float depth, float bevel) {
  float t = pow(clamp(depth / bevel, 0.0, 1.0), 1.0 / 1.4);
  return sqrt(1.0 - (1.0 - t) * (1.0 - t));
}

// Darkens as light would, and not as the numbers of a color.
float dim(float k) { return pow(clamp(k, 0.0, 1.0), 1.0 / 2.2); }

float3 see(float2 p) {
  // Where nothing is behind it, there is the dark of the page.
  half4 c = behind.eval(p * unit + size * 0.5);
  return float3(c.rgb) + (1.0 - float(c.a)) * float3(0.04, 0.043, 0.055);
}

half4 main(float2 at) {
  float2 p = (at - size * 0.5) / unit;
  float2 middle = size * 0.5 / unit;
  float least = min(middle.x, middle.y);
  float corner = (p.x < 0.0 ? (p.y < 0.0 ? corners.x : corners.w) : (p.y < 0.0 ? corners.y : corners.z)) / unit;
  float3 e = edgeOf(p, middle, corner);
  float2 dir = e.xy;
  float depth = max(-e.z, 0.0);

  float3 glass;
  if (isClear > 0.5) {
    // Bent inwards at the rim, the colors a little apart. The bend follows a shape with corners as round as it is wide:
    // in the real one it would break along the diagonals.
    float band = BEVEL * 0.35;
    float3 f = edgeOf(p, middle, min(max(corner, band), least));
    float2 bend = -f.xy * 44.0 * pow(1.0 - smoothstep(0.0, band, -f.z), 1.6);
    glass = float3(see(p + bend * 1.042).r, see(p + bend).g, see(p + bend * 0.958).b);
  } else {
    // The rim shows what is further in, along a quarter of a circle.
    float shorter = 2.0 * least * unit / dp;
    float bezel = min(20.0, shorter * 0.25) * dp / unit;
    float3 f = edgeOf(p, middle, min(max(corner, bezel), least));
    float t = clamp(-f.z / bezel, 0.0, 1.0);
    glass = see(p - f.xy * least * min(1.0, 120.0 / shorter) * (1.0 - sqrt(t * (2.0 - t))));
  }

  // The tone: dark things are lifted, bright ones held back.
  float luma = dot(glass, WEIGHT);
  float chroma = max(max(glass.r, glass.g), glass.b) - min(min(glass.r, glass.g), glass.b);
  glass = clamp(float3(30.0 / 255.0 + luma * (0.62 - 0.34 * luma)) + (glass - luma) * 1.3 * (1.0 - 0.38 * smoothstep(0.12, 0.72, chroma)), 0.0, 1.0);
  // Not from there: a pure and bright color would still be too bright for white text.
  glass *= min(1.0, 0.45 / max(sqrt(dot(glass * glass, WEIGHT)), 0.01));

  // What the top reflects.
  float2 n = p / middle;
  float top = (1.0 - smoothstep(-0.05, 0.75, n.y)) * (1.0 - n.x * 0.12) * 0.18 + 0.02;
  glass *= float3(dim(1.0 - top), dim(1.0 - top), dim(1.0 - 0.72 * top));

  // Shade just inside the rim, a wide band on the left, and a ring deeper in.
  float up = max(-dir.y, 0.0);
  float down = max(dir.y, 0.0);
  float right = max(dir.x, 0.0);
  float left = max(-dir.x, 0.0);
  float bevel = min(BEVEL, max(corner * 1.2, 2.0));
  glass *= dim(1.0 - smoothstep(-0.19 * bevel, -0.024 * bevel, -depth) * (up + left * 0.6 + right * 0.3 + down * 0.15) * 0.22);
  glass *= dim(1.0 - smoothstep(-0.73 * bevel, -0.13 * bevel, -depth) * left * 0.2);
  float ring = (0.45 * bevel - depth) / (0.26 * bevel);
  glass *= dim(1.0 - exp(-ring * ring) * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * 0.15);

  // The light on the rim, mostly from the sides.
  float h = heightAt(depth, bevel);
  float slope = (heightAt(depth + 1.25, bevel) - h) / 1.25 * 42.0;
  float fresnel = pow(1.0 - 1.0 / sqrt(1.0 + slope * slope), 6.0);
  float rim = max(1.1 / unit, 1.0);
  float line = 1.0 - smoothstep(0.0, rim * 1.6, abs(rim * 1.8 - depth));
  float studio = right * right * exp(-4.0 * n.y * n.y) * 0.9 + down * down * 0.2 + left * left * 0.55;
  glass += line * studio * 0.55 + fresnel * right * 0.02;

  // Warm light that gathers inside the lower edge.
  glass += float3(1.0, 0.92, 0.86) * smoothstep(0.72, 0.98, 1.0 - h) * down * 0.08;
  return half4(half3(clamp(glass, 0.0, 1.0)), 1.0);
}
"""
