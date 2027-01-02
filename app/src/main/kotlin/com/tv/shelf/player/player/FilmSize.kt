package com.tv.shelf.player.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** How large the film is. 1 shows all of it, as large as fits. */
class FilmSize {
  private enum class Kind { Fit, Crop, Custom }
  private var kind by mutableStateOf(Kind.Fit)
  private var custom by mutableFloatStateOf(1f)
  /** From how much on there are no black bars left. Differs from film to film. */
  var full by mutableFloatStateOf(1f)

  val isFit get() = kind == Kind.Fit
  val isCrop get() = kind == Kind.Crop
  val isCustom get() = kind == Kind.Custom
  val zoom get() = when (kind) { Kind.Fit -> 1f; Kind.Crop -> full; Kind.Custom -> custom }
  val name get() = when (kind) { Kind.Fit -> "Fit"; Kind.Crop -> "Crop"; Kind.Custom -> "${(custom * 100).roundToInt()}%" }
  val canZoomIn get() = zoom < MAX
  val canZoomOut get() = zoom > 1f

  fun fit() { kind = Kind.Fit }
  fun crop() { kind = Kind.Crop }
  /** The other one of the two that need no steps. */
  fun next() = if (isFit) crop() else fit()
  /** To the next multiple of [STEP], from wherever it is. */
  fun zoomIn() = zoomTo((floor(zoom / STEP + 0.01f) + 1) * STEP)
  fun zoomOut() = zoomTo((ceil(zoom / STEP - 0.01f) - 1) * STEP)

  fun zoomTo(zoom: Float) {
    custom = zoom.coerceIn(1f, MAX)
    kind = if (custom < 1.005f) Kind.Fit else Kind.Custom
  }

  /** After pinching: close to one of the two it was probably meant to be that. */
  fun snap() {
    if (kind != Kind.Custom) return
    if (custom < 1.04f) fit() else if (full > 1.04f && abs(custom - full) < 0.04f) crop()
  }

  private companion object {
    const val STEP = 0.05f
    const val MAX = 3f
  }
}
