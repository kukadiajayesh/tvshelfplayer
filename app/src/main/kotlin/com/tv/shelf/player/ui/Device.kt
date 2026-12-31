package com.tv.shelf.player.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Whether this is a TV, and not a phone or tablet. */
val Context.isTv: Boolean
  get() = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
    getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

/** How to lay things out in the space there is right now, which on a phone changes with every turn. */
data class Layout(val isTv: Boolean, val width: Dp, val height: Dp) {
  /** Too narrow for two things side by side, like a phone held upright. */
  val isNarrow get() = !isTv && width < 600.dp
  /** Hardly room for more than one row, like a phone on its side. */
  val isLow get() = !isTv && height < 480.dp
  /** TVs may crop the outer edge of the picture, so nothing important goes there. */
  val edgeH get() = if (isTv) 48.dp else if (isNarrow) 16.dp else 24.dp
  val edgeV get() = if (isTv) 27.dp else 16.dp
  val gap get() = if (isNarrow) 12.dp else 20.dp
  val columns get() = if (isTv) 4 else (width / 210.dp).toInt().coerceIn(2, 8)
  val cardWidth get() = if (isNarrow) 168.dp else 196.dp
}

val LocalLayout = staticCompositionLocalOf { Layout(isTv = true, 960.dp, 540.dp) }

@Composable
fun currentLayout(isTv: Boolean): Layout = LocalConfiguration.current.let { Layout(isTv, it.screenWidthDp.dp, it.screenHeightDp.dp) }

val EdgeH: Dp @Composable get() = LocalLayout.current.edgeH
val EdgeV: Dp @Composable get() = LocalLayout.current.edgeV

/**
 * Tells whether something has to be selected, as for a remote or keyboard. Under a finger that would only look odd.
 * To be asked in an effect: before the first frame Android does not know yet what the viewer uses.
 */
@Composable
fun rememberNeedsFocus(): () -> Boolean {
  val isTv = LocalLayout.current.isTv
  val view = LocalView.current
  return { isTv || !view.isInTouchMode }
}

@Composable
fun FocusFirst(requester: FocusRequester) {
  val needsFocus = rememberNeedsFocus()
  LaunchedEffect(Unit) { if (needsFocus()) requester.requestFocus() }
}
