package com.tv.shelf.player.edit

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Takes the grain out of a picture. Each point becomes the average of those around it that look alike, so edges stay sharp,
 * and where nothing moves also of the pictures before. [strength] from 0 to 1.
 */
@OptIn(UnstableApi::class)
class PictureNoise(private val strength: Float) : GlEffect {
  override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(strength, useHdr)

  private class Program(private val strength: Float, useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
    private val program = try {
      GlProgram(VERTEX, FRAGMENT).apply {
        setBufferAttribute("position", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
      }
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e)
    }
    /** The picture that came out before this one. */
    private var history = 0
    private var hasHistory = false
    private var width = 0
    private var height = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
      if (inputWidth != width || inputHeight != height) forget()
      width = inputWidth
      height = inputHeight
      return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) = try {
      if (history == 0) history = GlUtil.createTexture(width, height, /* useHighPrecisionColorComponents = */ false)
      program.use()
      program.setSamplerTexIdUniform("now", inputTexId, 0)
      program.setSamplerTexIdUniform("before", history, 1)
      program.setFloatsUniform("texel", floatArrayOf(1f / width, 1f / height))
      program.setFloatUniform("strength", strength)
      program.setFloatUniform("hasBefore", if (hasHistory) 1f else 0f)
      program.bindAttributesAndUniforms()
      GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
      // The picture is still where it was drawn, so it can be kept from there.
      GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, history)
      GLES20.glCopyTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height)
      GlUtil.checkGlError()
      hasHistory = true
    } catch (e: GlUtil.GlException) {
      throw VideoFrameProcessingException(e, presentationTimeUs)
    }

    private fun forget() {
      if (history != 0) GlUtil.deleteTexture(history)
      history = 0
      hasHistory = false
    }

    override fun flush() {
      super.flush()
      hasHistory = false
    }

    override fun release() {
      super.release()
      try {
        forget()
        program.delete()
      } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
      }
    }
  }

  companion object {
    const val VERTEX = """
attribute vec4 position;
varying vec2 at;
void main() {
  gl_Position = position;
  at = position.xy * 0.5 + 0.5;
}
"""

    /** How alike two points look is judged by the average around each. A single point is mostly noise itself. */
    const val FRAGMENT = """
precision highp float;
uniform sampler2D now;
uniform sampler2D before;
uniform vec2 texel;
uniform float strength;
uniform float hasBefore;
varying vec2 at;

float light(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

vec3 around(sampler2D picture, vec2 p) {
  vec3 sum = texture2D(picture, p).rgb * 4.0;
  sum += (texture2D(picture, p + vec2(texel.x, 0.0)).rgb + texture2D(picture, p - vec2(texel.x, 0.0)).rgb + texture2D(picture, p + vec2(0.0, texel.y)).rgb + texture2D(picture, p - vec2(0.0, texel.y)).rgb) * 2.0;
  sum += texture2D(picture, p + texel).rgb + texture2D(picture, p - texel).rgb + texture2D(picture, p + vec2(texel.x, -texel.y)).rgb + texture2D(picture, p + vec2(-texel.x, texel.y)).rgb;
  return sum / 16.0;
}

void main() {
  vec3 middle = around(now, at);
  // In shadows noise is seen first, and there is the most of it.
  float range = mix(0.03, 0.13, strength) * mix(1.25, 0.8, light(middle));
  vec3 sum = vec3(0.0);
  float total = 0.0;
  for (int y = -2; y <= 2; y++) {
    for (int x = -2; x <= 2; x++) {
      vec2 off = vec2(float(x), float(y));
      vec3 c = texture2D(now, at + off * texel).rgb;
      vec3 d = c - middle;
      float w = exp(-dot(off, off) / 5.0 - dot(d, d) / (2.0 * range * range));
      sum += c * w;
      total += w;
    }
  }
  // Nothing around it looks like it: then it is a detail, and stays as it is.
  vec3 still = total > 0.02 ? sum / total : texture2D(now, at).rgb;

  if (hasBefore > 0.5) {
    vec3 moved = middle - around(before, at);
    float same = 1.0 - smoothstep(range * 0.35, range * 1.1, length(moved));
    still = mix(still, texture2D(before, at).rgb, same * mix(0.45, 0.8, strength));
  }
  gl_FragColor = vec4(still, texture2D(now, at).a);
}
"""
  }
}
