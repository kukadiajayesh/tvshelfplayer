package com.tv.shelf.player.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp

/**
 * Text that turns into the next one: letters that both have move to their new place, the others shrink away or grow.
 * It takes the whole width there is, and its last line stays where it is.
 */
@Composable
fun MorphText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Ink, textAlign: TextAlign = TextAlign.Start, maxLines: Int = 1) {
  val measurer = rememberTextMeasurer(cacheSize = 0)
  BoxWithConstraints(modifier.semantics { this.text = AnnotatedString(text) }) {
    val width = constraints.maxWidth
    val whole = style.copy(textAlign = textAlign)
    val now = remember(text, whole, width, measurer) { measurer.measure(text, whole, TextOverflow.Ellipsis, maxLines = maxLines, constraints = Constraints.fixedWidth(width)) }
    val before = remember { arrayOfNulls<TextLayoutResult>(1) }
    val morph = remember(now) {
      // Another width, as after turning a phone, is no change of text.
      val old = before[0]?.takeIf { it.layoutInput.text != now.layoutInput.text && it.size.width == now.size.width }
      before[0] = now
      Morph(old, now, measurer)
    }
    val progress = remember(morph) { Animatable(if (morph.old == null) 1f else 0f) }
    LaunchedEffect(morph) { progress.animateTo(1f, tween(MORPH_MS, easing = FastOutSlowInEasing)) }
    Spacer(
      Modifier.layout { measurable, _ ->
        val height = lerp((morph.old ?: now).size.height, now.size.height, progress.value)
        val place = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { place.place(0, 0) }
      }.drawBehind { with(morph) { draw(progress.value, color) } }
    )
  }
}

private const val MORPH_MS = 460

/** One letter, and where it is in the text: from the left, and from the bottom. */
private class Letter(val glyph: TextLayoutResult, val at: Offset)

private class Morph(val old: TextLayoutResult?, val now: TextLayoutResult, private val measurer: TextMeasurer) {
  private val oldLetters = old?.let(::lettersOf)
  private val newLetters = old?.let { lettersOf(now) }
  private val pairs = if (old != null && oldLetters != null && newLetters != null) commonLetters(old.layoutInput.text.text, now.layoutInput.text.text).filter { (a, b) -> oldLetters[a] != null && newLetters[b] != null } else emptyList()
  private val moving = pairs.map { it.first }.toSet() to pairs.map { it.second }.toSet()

  /** By their place in the text, without spaces. Null if the text cannot be taken apart, or not all of it fits. */
  private fun lettersOf(layout: TextLayoutResult): List<Letter?>? {
    val text = layout.layoutInput.text.text
    if (!canBeTakenApart(text) || layout.hasVisualOverflow || (0 until layout.lineCount).any(layout::isLineEllipsized)) return null
    val style = layout.layoutInput.style.copy(textAlign = TextAlign.Start)
    val glyphs = mutableMapOf<Char, TextLayoutResult>()
    return text.mapIndexed { index, char ->
      if (char.isWhitespace()) null
      else {
        val glyph = glyphs.getOrPut(char) { measurer.measure(char.toString(), style) }
        // By the baseline: a sign from another font, such as the star, is not as high as the letters.
        Letter(glyph, Offset(layout.getHorizontalPosition(index, true), layout.getLineBaseline(layout.getLineForOffset(index)) - glyph.firstBaseline - layout.size.height))
      }
    }
  }

  fun DrawScope.draw(progress: Float, color: Color) {
    if (old == null || progress >= 1f) return drawText(now, color)
    // What goes is gone before what comes is quite there.
    val leaving = (1f - progress / 0.45f).coerceIn(0f, 1f)
    val coming = ((progress - 0.35f) / 0.65f).coerceIn(0f, 1f)
    if (oldLetters == null || newLetters == null) {
      drawText(old, color, Offset(0f, size.height - old.size.height), alpha = leaving)
      return drawText(now, color, Offset(0f, size.height - now.size.height + (1 - coming) * now.size.height / 8f), alpha = coming)
    }
    pairs.forEach { (a, b) ->
      val from = oldLetters[a]!!
      val to = newLetters[b]!!
      // The two texts may differ in size.
      val scale = lerp(from.glyph.size.height / to.glyph.size.height.toFloat(), 1f, progress)
      drawLetter(to.glyph, Offset(lerp(from.at.x, to.at.x, progress), lerp(from.at.y, to.at.y, progress)), scale, Offset.Zero, color, 1f)
    }
    oldLetters.forEachIndexed { index, letter -> if (letter != null && index !in moving.first) drawLetter(letter.glyph, letter.at, 0.7f + 0.3f * leaving, letter.middle, color, leaving) }
    newLetters.forEachIndexed { index, letter -> if (letter != null && index !in moving.second) drawLetter(letter.glyph, letter.at, 0.7f + 0.3f * coming, letter.middle, color, coming) }
  }

  private val Letter.middle get() = Offset(glyph.size.width / 2f, glyph.size.height / 2f)

  private fun DrawScope.drawLetter(glyph: TextLayoutResult, at: Offset, scale: Float, pivot: Offset, color: Color, alpha: Float) {
    if (alpha <= 0f) return
    withTransform({
      translate(at.x, size.height + at.y)
      scale(scale, scale, pivot)
    }) { drawText(glyph, color, alpha = alpha) }
  }
}

/** In other scripts letters join or change with their neighbours, and may be more than one character. */
internal fun canBeTakenApart(text: String) = text.all { it.code < 0x250 || it in "★–—‘’“”…" }

/** The most letters that [a] and [b] have in the same order, as pairs of their places. */
internal fun commonLetters(a: String, b: String): List<Pair<Int, Int>> {
  val best = Array(a.length + 1) { IntArray(b.length + 1) }
  for (i in a.indices.reversed()) for (j in b.indices.reversed())
    best[i][j] = if (a[i] == b[j]) best[i + 1][j + 1] + 1 else maxOf(best[i + 1][j], best[i][j + 1])
  val found = mutableListOf<Pair<Int, Int>>()
  var i = 0
  var j = 0
  while (i < a.length && j < b.length) when {
    a[i] == b[j] -> found += i++ to j++
    best[i + 1][j] >= best[i][j + 1] -> i++
    else -> j++
  }
  return found.filterNot { (at, _) -> a[at].isWhitespace() }
}
