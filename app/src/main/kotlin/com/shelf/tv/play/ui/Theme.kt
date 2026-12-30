package com.shelf.tv.play.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

private val Ink = Color(0xFF14181B)
private val Panel = Color(0xFF22292E)
private val Paper = Color(0xFFEDEFF0)
private val Muted = Color(0xFFA9B4BB)
private val Amber = Color(0xFFF2B84B)

/** TVs may crop the outer edge of the picture, so nothing important goes there. */
val EdgeH = 48.dp
val EdgeV = 27.dp

@Composable
fun ShelfTvPlayTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = darkColorScheme(
      primary = Amber,
      onPrimary = Ink,
      background = Ink,
      onBackground = Paper,
      surface = Ink,
      onSurface = Paper,
      surfaceVariant = Panel,
      onSurfaceVariant = Muted,
      border = Amber,
      error = Color(0xFFFF9D8A),
    ),
    content = content,
  )
}
