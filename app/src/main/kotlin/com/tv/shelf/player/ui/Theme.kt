package com.tv.shelf.player.ui

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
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

val Night = Color(0xFF0A0B0E)
/** For what is said beside the main thing. */
val Quiet = Color.White.copy(alpha = 0.76f)
val Alarm = Color(0xFFFFC2B8)
val Gold = Color(0xFFF2B84B)

/** Large text is set tighter and closer together than small text. */
object Type {
  val Giant = style(64, 64, FontWeight.Bold, -0.034)
  val Hero = style(50, 52, FontWeight.Bold, -0.028)
  val Page = style(44, 52, FontWeight.Bold, -0.028)
  val Title = style(32, 38, FontWeight.Bold, -0.024)
  val Section = style(19, 26, FontWeight.SemiBold, -0.012)
  val Row = style(18, 24, FontWeight.SemiBold, -0.012)
  val Lead = style(17, 25, FontWeight.Normal, 0.0)
  val Body = style(16, 23, FontWeight.Normal, 0.0)
  val Button = style(16, 20, FontWeight.SemiBold, -0.008)
  val Card = style(15, 20, FontWeight.SemiBold, -0.005)
  val Meta = style(15, 20, FontWeight.SemiBold, 0.0)
  val Note = style(13, 18, FontWeight.Normal, 0.0)
  val Tab = style(11, 14, FontWeight.SemiBold, 0.0)

  private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em)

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
 */
fun <T> settling(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 247f)

/** For what a finger has thrown. It may overshoot a little. */
fun <T> thrown(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 439f)

@Composable
fun TvShelfPlayerTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = Color.White,
      onPrimary = Night,
      background = Night,
      onBackground = Color.White,
      surface = Night,
      onSurface = Color.White,
      onSurfaceVariant = Quiet,
      error = Alarm,
    ),
  ) {
    CompositionLocalProvider(LocalContentColor provides Color.White, LocalCanFrost provides rememberCanFrost(), content = content)
  }
}

const val APP_NAME = "TvShelfPlayer"
