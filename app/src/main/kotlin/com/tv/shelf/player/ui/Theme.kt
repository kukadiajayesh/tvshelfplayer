package com.tv.shelf.player.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/** Behind everything. */
val Night get() = if (Look.isMaterial) Color(0xFF17130B) else Color(0xFF0A0B0E)
/** Text and icons. */
val Ink get() = if (Look.isMaterial) Color(0xFFECE1D4) else Color.White
/** For what is said beside the main thing. */
val Quiet get() = if (Look.isMaterial) Color(0xFFD2C5B4) else Color.White.copy(alpha = 0.76f)
/** What the selection fills a button with, and what is on it then. */
val Lit get() = if (Look.isMaterial) Color(0xFFF5BD4F) else Color.White
val OnLit get() = if (Look.isMaterial) Color(0xFF412D00) else Color(0xFF0A0B0E)
val Alarm get() = if (Look.isMaterial) Color(0xFFFFB4A8) else Color(0xFFFFC2B8)
val Gold = Color(0xFFF2B84B)

/** Large text is set tighter and closer together than small text. */
object Type {
  val Giant get() = styles.Giant
  val Hero get() = styles.Hero
  val Page get() = styles.Page
  val Title get() = styles.Title
  val Section get() = styles.Section
  val Row get() = styles.Row
  val Lead get() = styles.Lead
  val Body get() = styles.Body
  val Button get() = styles.Button
  val Card get() = styles.Card
  val Meta get() = styles.Meta
  val Note get() = styles.Note
  val Tab get() = styles.Tab

  private val styles get() = if (Look.isMaterial) material else glass
  private val glass = Styles(headline = FontWeight.Bold, tightness = 1.0)
  // Heavier, and not as tight.
  private val material = Styles(headline = FontWeight.ExtraBold, tightness = 0.4)

  private class Styles(headline: FontWeight, tightness: Double) {
    val Giant = style(64, 64, headline, -0.034 * tightness)
    val Hero = style(50, 52, headline, -0.028 * tightness)
    val Page = style(44, 52, headline, -0.028 * tightness)
    val Title = style(32, 38, headline, -0.024 * tightness)
    val Section = style(19, 26, FontWeight.SemiBold, -0.012 * tightness)
    val Row = style(18, 24, FontWeight.SemiBold, -0.012 * tightness)
    val Lead = style(17, 25, FontWeight.Normal, 0.0)
    val Body = style(16, 23, FontWeight.Normal, 0.0)
    val Button = style(16, 20, FontWeight.SemiBold, -0.008 * tightness)
    val Card = style(15, 20, FontWeight.SemiBold, -0.005 * tightness)
    val Meta = style(15, 20, FontWeight.SemiBold, 0.0)
    val Note = style(13, 18, FontWeight.Normal, 0.0)
    val Tab = style(11, 14, FontWeight.SemiBold, 0.0)

    private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double) =
      TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em)
  }

  /** For text in the middle of the screen: lines of about the same length, and no single word on the last. */
  fun balanced(style: TextStyle) = style.copy(lineBreak = LineBreak.Heading)

  /** Long names in a smaller size, so that they need two lines at most. */
  fun fitting(text: String, largest: TextStyle): TextStyle = when {
    text.length <= 16 -> largest
    text.length <= 30 || largest.fontSize <= Page.fontSize -> if (largest.fontSize > Page.fontSize) Page else Title
    else -> Title
  }
}

/**
 * How everything moves: straight to its place, without swinging past it. A new target takes over in mid-flight,
 * at the speed of that moment. With animations switched off on the device everything is there at once.
 * In Material it swings past just a little.
 */
fun <T> settling(): SpringSpec<T> = if (Look.isMaterial) spring(dampingRatio = 0.85f, stiffness = 330f) else spring(dampingRatio = 1f, stiffness = 247f)

/** How shapes change in Material: quickly, and with a bounce. */
fun <T> bouncing(): SpringSpec<T> = spring(dampingRatio = 0.6f, stiffness = 700f)

/** For words that change where they are: the old ones go at once, the new ones rise a little as they appear. */
fun changing() = ContentTransform(
  fadeIn(tween(240, delayMillis = 70)) + slideInVertically(tween(280, delayMillis = 70)) { it / 8 }, fadeOut(tween(110)), sizeTransform = SizeTransform(clip = false),
)

/** For what a finger has thrown. It may overshoot a little. */
fun <T> thrown(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 439f)

@Composable
fun TvShelfPlayerTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = Lit,
      onPrimary = OnLit,
      background = Night,
      onBackground = Ink,
      surface = Night,
      onSurface = Ink,
      onSurfaceVariant = Quiet,
      error = Alarm,
    ),
  ) {
    CompositionLocalProvider(LocalContentColor provides Ink, LocalCanFrost provides (rememberCanFrost() && !Look.isMaterial), content = content)
  }
}

const val APP_NAME = "TvShelfPlayer"
